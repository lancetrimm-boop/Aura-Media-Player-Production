package com.example.data.entitlement

import com.example.data.billing.BillingManager
import com.example.data.billing.BillingProvider
import com.example.data.db.UserPreferenceDao
import com.example.data.db.UserPreferenceEntity
import com.android.billingclient.api.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.*

@OptIn(ExperimentalCoroutinesApi::class)
class EntitlementReconciliationTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private val testScope = TestScope(testDispatcher)

    private lateinit var mockPreferenceDao: UserPreferenceDao
    private lateinit var entitlementRepository: EntitlementRepository

    @Before
    fun setUp() {
        mockPreferenceDao = mock()
        runTest(testDispatcher) {
            whenever(mockPreferenceDao.getPreference("aura_pro_status_v1")).thenReturn(null)
        }
        entitlementRepository = EntitlementRepository(mockPreferenceDao, testScope)
    }

    @Test
    fun `test 1 - fresh installation defaults to Free`() = runTest(testDispatcher) {
        val state = entitlementRepository.proState.value
        assertEquals(ProState.Free, state)
        assertFalse(state.isPro)
    }

    @Test
    fun `test 2 - valid monthly subscription grants Pro`() = runTest(testDispatcher) {
        entitlementRepository.updateEntitlement(
            isPro = true,
            purchaseToken = "token_monthly",
            subscriptionType = SubscriptionType.MONTHLY
        )
        val state = entitlementRepository.proState.value
        assertTrue(state.isPro)
        assertTrue(state is ProState.Pro)
        assertEquals(SubscriptionType.MONTHLY, (state as ProState.Pro).subscriptionType)
        assertTrue((state as ProState.Pro).isVerified)
    }

    @Test
    fun `test 3 - valid annual subscription grants Pro`() = runTest(testDispatcher) {
        entitlementRepository.updateEntitlement(
            isPro = true,
            purchaseToken = "token_annual",
            subscriptionType = SubscriptionType.ANNUAL
        )
        val state = entitlementRepository.proState.value
        assertTrue(state.isPro)
        assertTrue(state is ProState.Pro)
        assertEquals(SubscriptionType.ANNUAL, (state as ProState.Pro).subscriptionType)
        assertTrue((state as ProState.Pro).isVerified)
    }

    @Test
    fun `test 4 - previously persisted Pro plus successful empty purchase query becomes Free`() = runTest(testDispatcher) {
        entitlementRepository.updateEntitlement(isPro = true)
        assertTrue(entitlementRepository.proState.value.isPro)

        val mockProvider: BillingProvider = mock()
        whenever(mockProvider.isReady()).thenReturn(true)
        whenever(mockProvider.queryPurchasesAsync(any(), any())).thenAnswer { invocation ->
            val listener = invocation.getArgument<PurchasesResponseListener>(1)
            val billingResult = BillingResult.newBuilder()
                .setResponseCode(BillingClient.BillingResponseCode.OK)
                .build()
            listener.onQueryPurchasesResponse(billingResult, emptyList())
        }

        val billingManager = BillingManager(
            context = mock(),
            entitlementRepository = entitlementRepository,
            scope = testScope,
            provider = mockProvider,
            ioDispatcher = testDispatcher
        )

        billingManager.queryActivePurchases()

        assertFalse(entitlementRepository.proState.value.isPro)
        assertEquals(ProState.Free, entitlementRepository.proState.value)
    }

    @Test
    fun `test 5 - previously persisted Pro plus billing connection failure preserves state safely without unverified grant`() = runTest(testDispatcher) {
        val mockProvider: BillingProvider = mock()
        whenever(mockProvider.isReady()).thenReturn(false)

        val billingManager = BillingManager(
            context = mock(),
            entitlementRepository = entitlementRepository,
            scope = testScope,
            provider = mockProvider,
            ioDispatcher = testDispatcher
        )

        billingManager.queryActivePurchases()

        assertFalse(entitlementRepository.proState.value.isPro)
    }

    @Test
    fun `test 6 - previously persisted Pro plus unsuccessful purchase query is handled safely`() = runTest(testDispatcher) {
        entitlementRepository.updateEntitlement(isPro = true, isVerified = false)

        val mockProvider: BillingProvider = mock()
        whenever(mockProvider.isReady()).thenReturn(true)
        whenever(mockProvider.queryPurchasesAsync(any(), any())).thenAnswer { invocation ->
            val listener = invocation.getArgument<PurchasesResponseListener>(1)
            val billingResult = BillingResult.newBuilder()
                .setResponseCode(BillingClient.BillingResponseCode.SERVICE_UNAVAILABLE)
                .build()
            listener.onQueryPurchasesResponse(billingResult, emptyList())
        }

        val billingManager = BillingManager(
            context = mock(),
            entitlementRepository = entitlementRepository,
            scope = testScope,
            provider = mockProvider,
            ioDispatcher = testDispatcher
        )

        billingManager.queryActivePurchases()

        // Unsuccessful query does not grant verified Pro
        assertFalse(entitlementRepository.proState.value.isPro)
        assertTrue(entitlementRepository.proState.value is ProState.Pro)
        assertFalse((entitlementRepository.proState.value as ProState.Pro).isVerified)
    }

    @Test
    fun `test 7 - restore purchases with valid subscription restores Pro`() = runTest(testDispatcher) {
        val mockProvider: BillingProvider = mock()
        whenever(mockProvider.isReady()).thenReturn(true)

        val mockPurchase: Purchase = mock()
        whenever(mockPurchase.purchaseState).thenReturn(Purchase.PurchaseState.PURCHASED)
        whenever(mockPurchase.products).thenReturn(listOf("aura_pro_monthly"))
        whenever(mockPurchase.isAcknowledged).thenReturn(true)
        whenever(mockPurchase.purchaseToken).thenReturn("token_restored")

        whenever(mockProvider.queryPurchasesAsync(any(), any())).thenAnswer { invocation ->
            val listener = invocation.getArgument<PurchasesResponseListener>(1)
            val billingResult = BillingResult.newBuilder()
                .setResponseCode(BillingClient.BillingResponseCode.OK)
                .build()
            listener.onQueryPurchasesResponse(billingResult, listOf(mockPurchase))
        }

        val billingManager = BillingManager(
            context = mock(),
            entitlementRepository = entitlementRepository,
            scope = testScope,
            provider = mockProvider,
            ioDispatcher = testDispatcher
        )

        billingManager.restorePurchases()

        assertTrue(entitlementRepository.proState.value.isPro)
    }

    @Test
    fun `test 8 - restore purchases with successful empty query results in Free`() = runTest(testDispatcher) {
        entitlementRepository.updateEntitlement(isPro = true)

        val mockProvider: BillingProvider = mock()
        whenever(mockProvider.isReady()).thenReturn(true)
        whenever(mockProvider.queryPurchasesAsync(any(), any())).thenAnswer { invocation ->
            val listener = invocation.getArgument<PurchasesResponseListener>(1)
            val billingResult = BillingResult.newBuilder()
                .setResponseCode(BillingClient.BillingResponseCode.OK)
                .build()
            listener.onQueryPurchasesResponse(billingResult, emptyList())
        }

        val billingManager = BillingManager(
            context = mock(),
            entitlementRepository = entitlementRepository,
            scope = testScope,
            provider = mockProvider,
            ioDispatcher = testDispatcher
        )

        billingManager.restorePurchases()

        assertFalse(entitlementRepository.proState.value.isPro)
        assertEquals(ProState.Free, entitlementRepository.proState.value)
    }

    @Test
    fun `test 9 - pro feature access is denied when entitlement is Free`() = runTest(testDispatcher) {
        var eventEmitted = false
        val job = entitlementRepository.accessDeniedEvents.onEach {
            eventEmitted = true
        }.launchIn(testScope)

        val available = entitlementRepository.isFeatureAvailable(ProFeature.ADVANCED_HYBRID_SEARCH)

        assertFalse(available)
        assertTrue(eventEmitted)
        job.cancel()
    }

    @Test
    fun `test 10 - existing entitlement persistence remains functional`() = runTest(testDispatcher) {
        entitlementRepository.updateEntitlement(isPro = true)

        verify(mockPreferenceDao).insertPreference(
            argThat { key == "aura_pro_status_v1" && value == "PRO" }
        )

        entitlementRepository.updateEntitlement(isPro = false)

        verify(mockPreferenceDao).insertPreference(
            argThat { key == "aura_pro_status_v1" && value == "FREE" }
        )
    }

    @Test
    fun `test 11 - startup cached Pro is unverified and denies feature access before verification`() = runTest(testDispatcher) {
        val mockDao: UserPreferenceDao = mock()
        whenever(mockDao.getPreference("aura_pro_status_v1")).thenReturn(
            UserPreferenceEntity("aura_pro_status_v1", "PRO")
        )

        val repo = EntitlementRepository(mockDao, testScope)
        val state = repo.proState.value

        assertTrue(state is ProState.Pro)
        assertFalse((state as ProState.Pro).isVerified)
        assertFalse(state.isPro)

        var eventEmitted = false
        val job = repo.accessDeniedEvents.onEach { eventEmitted = true }.launchIn(testScope)

        val featureAvailable = repo.isFeatureAvailable(ProFeature.CLEANUP_AUTOMATION)

        assertFalse(featureAvailable)
        assertTrue(eventEmitted)
        job.cancel()
    }

    @Test
    fun `test 12 - billing query completion transitions unverified Pro to verified Pro`() = runTest(testDispatcher) {
        val mockDao: UserPreferenceDao = mock()
        whenever(mockDao.getPreference("aura_pro_status_v1")).thenReturn(
            UserPreferenceEntity("aura_pro_status_v1", "PRO")
        )

        val repo = EntitlementRepository(mockDao, testScope)
        assertFalse(repo.proState.value.isPro)

        val mockProvider: BillingProvider = mock()
        whenever(mockProvider.isReady()).thenReturn(true)

        val mockPurchase: Purchase = mock()
        whenever(mockPurchase.purchaseState).thenReturn(Purchase.PurchaseState.PURCHASED)
        whenever(mockPurchase.products).thenReturn(listOf("aura_pro_monthly"))
        whenever(mockPurchase.isAcknowledged).thenReturn(true)
        whenever(mockPurchase.purchaseToken).thenReturn("token_valid_subscription")

        whenever(mockProvider.queryPurchasesAsync(any(), any())).thenAnswer { invocation ->
            val listener = invocation.getArgument<PurchasesResponseListener>(1)
            val billingResult = BillingResult.newBuilder()
                .setResponseCode(BillingClient.BillingResponseCode.OK)
                .build()
            listener.onQueryPurchasesResponse(billingResult, listOf(mockPurchase))
        }

        val billingManager = BillingManager(
            context = mock(),
            entitlementRepository = repo,
            scope = testScope,
            provider = mockProvider,
            ioDispatcher = testDispatcher
        )

        billingManager.queryActivePurchases()

        assertTrue(repo.proState.value.isPro)
        assertTrue((repo.proState.value as ProState.Pro).isVerified)
        assertTrue(repo.isFeatureAvailable(ProFeature.CLEANUP_AUTOMATION))
    }
}
