package com.example.data.billing

import com.android.billingclient.api.*
import com.example.data.entitlement.EntitlementRepository
import com.example.data.entitlement.SubscriptionType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.*

@OptIn(ExperimentalCoroutinesApi::class)
class BillingManagerTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private val testScope = TestScope(testDispatcher)
    private val mockEntitlementRepo: EntitlementRepository = mock()
    private val mockProvider: BillingProvider = mock()
    
    private lateinit var billingManager: BillingManager

    @Before
    fun setup() {
        billingManager = BillingManager(mock(), mockEntitlementRepo, testScope, mockProvider, testDispatcher)
    }

    @Test
    fun `Active monthly subscription purchase updates repository to PRO`() = runTest(testDispatcher) {
        val purchase: Purchase = mock()
        whenever(purchase.products).thenReturn(listOf("aura_pro_monthly"))
        whenever(purchase.purchaseState).thenReturn(Purchase.PurchaseState.PURCHASED)
        whenever(purchase.isAcknowledged).thenReturn(true)
        whenever(purchase.purchaseToken).thenReturn("monthly_token")

        whenever(mockProvider.isReady()).thenReturn(true)
        
        doAnswer {
            val listener = it.getArgument<PurchasesResponseListener>(1)
            listener.onQueryPurchasesResponse(
                BillingResult.newBuilder().setResponseCode(BillingClient.BillingResponseCode.OK).build(),
                listOf(purchase)
            )
        }.whenever(mockProvider).queryPurchasesAsync(any(), any())

        billingManager.queryActivePurchases()

        verify(mockEntitlementRepo).updateEntitlement(
            eq(true),
            eq("monthly_token"),
            eq(SubscriptionType.MONTHLY),
            eq(0L),
            eq(true)
        )
    }

    @Test
    fun `Active annual subscription purchase updates repository to PRO`() = runTest(testDispatcher) {
        val purchase: Purchase = mock()
        whenever(purchase.products).thenReturn(listOf("aura_pro_annual"))
        whenever(purchase.purchaseState).thenReturn(Purchase.PurchaseState.PURCHASED)
        whenever(purchase.isAcknowledged).thenReturn(true)
        whenever(purchase.purchaseToken).thenReturn("annual_token")

        whenever(mockProvider.isReady()).thenReturn(true)
        
        doAnswer {
            val listener = it.getArgument<PurchasesResponseListener>(1)
            listener.onQueryPurchasesResponse(
                BillingResult.newBuilder().setResponseCode(BillingClient.BillingResponseCode.OK).build(),
                listOf(purchase)
            )
        }.whenever(mockProvider).queryPurchasesAsync(any(), any())

        billingManager.queryActivePurchases()

        verify(mockEntitlementRepo).updateEntitlement(
            eq(true),
            eq("annual_token"),
            eq(SubscriptionType.ANNUAL),
            eq(0L),
            eq(true)
        )
    }

    @Test
    fun `No active subscription purchase updates repository to FREE`() = runTest(testDispatcher) {
        whenever(mockProvider.isReady()).thenReturn(true)
        
        doAnswer {
            val listener = it.getArgument<PurchasesResponseListener>(1)
            listener.onQueryPurchasesResponse(
                BillingResult.newBuilder().setResponseCode(BillingClient.BillingResponseCode.OK).build(),
                emptyList()
            )
        }.whenever(mockProvider).queryPurchasesAsync(any(), any())

        billingManager.queryActivePurchases()

        verify(mockEntitlementRepo).updateEntitlement(
            eq(false),
            eq(null),
            any(),
            eq(0L),
            any()
        )
    }

    @Test
    fun `Unacknowledged subscription purchase triggers acknowledgement`() = runTest(testDispatcher) {
        val purchase: Purchase = mock()
        whenever(purchase.products).thenReturn(listOf("aura_pro_monthly"))
        whenever(purchase.purchaseState).thenReturn(Purchase.PurchaseState.PURCHASED)
        whenever(purchase.isAcknowledged).thenReturn(false)
        whenever(purchase.purchaseToken).thenReturn("unack_sub_token")

        whenever(mockProvider.isReady()).thenReturn(true)
        
        doAnswer {
            val listener = it.getArgument<PurchasesResponseListener>(1)
            listener.onQueryPurchasesResponse(
                BillingResult.newBuilder().setResponseCode(BillingClient.BillingResponseCode.OK).build(),
                listOf(purchase)
            )
        }.whenever(mockProvider).queryPurchasesAsync(any(), any())

        billingManager.queryActivePurchases()

        verify(mockProvider).acknowledgePurchase(any(), any())
    }

    @Test
    fun `Restore purchases invokes active subscription query`() = runTest(testDispatcher) {
        whenever(mockProvider.isReady()).thenReturn(true)
        
        doAnswer {
            val listener = it.getArgument<PurchasesResponseListener>(1)
            listener.onQueryPurchasesResponse(
                BillingResult.newBuilder().setResponseCode(BillingClient.BillingResponseCode.OK).build(),
                emptyList()
            )
        }.whenever(mockProvider).queryPurchasesAsync(any(), any())

        billingManager.restorePurchases()

        verify(mockProvider).queryPurchasesAsync(any(), any())
    }

    @Test
    fun `hasEligibleSevenDayTrial returns false for null ProductDetails`() = runTest(testDispatcher) {
        org.junit.Assert.assertFalse(billingManager.hasEligibleSevenDayTrial(null))
    }

    @Test
    fun `findBestOfferDetails returns null for null ProductDetails`() = runTest(testDispatcher) {
        org.junit.Assert.assertNull(billingManager.findBestOfferDetails(null))
    }

    @Test
    fun `launchSubscriptionPurchaseFlowForType returns BillingNotReady when provider is not ready`() = runTest(testDispatcher) {
        whenever(mockProvider.isReady()).thenReturn(false)
        val result = billingManager.launchSubscriptionPurchaseFlowForType(mock(), SubscriptionType.MONTHLY)
        org.junit.Assert.assertTrue(result is BillingLaunchResult.BillingNotReady)
    }

    @Test
    fun `launchSubscriptionPurchaseFlowForType returns ProductDetailsLoading when details are null`() = runTest(testDispatcher) {
        whenever(mockProvider.isReady()).thenReturn(true)
        val result = billingManager.launchSubscriptionPurchaseFlowForType(mock(), SubscriptionType.MONTHLY)
        org.junit.Assert.assertTrue(result is BillingLaunchResult.ProductDetailsLoading)
    }

    @Test
    fun `launchSubscriptionPurchaseFlowForType returns OfferTokenUnavailable when offer token is null`() = runTest(testDispatcher) {
        whenever(mockProvider.isReady()).thenReturn(true)

        val details: ProductDetails = mock()
        whenever(details.productId).thenReturn("aura_pro_monthly")
        whenever(details.subscriptionOfferDetails).thenReturn(emptyList())

        val queryResult: QueryProductDetailsResult = mock()
        whenever(queryResult.productDetailsList).thenReturn(listOf(details))

        doAnswer {
            val callback = it.getArgument<ProductDetailsResponseListener>(1)
            callback.onProductDetailsResponse(
                BillingResult.newBuilder().setResponseCode(BillingClient.BillingResponseCode.OK).build(),
                queryResult
            )
        }.whenever(mockProvider).queryProductDetailsAsync(any(), any())

        billingManager.queryProductDetails()

        val result = billingManager.launchSubscriptionPurchaseFlowForType(mock(), SubscriptionType.MONTHLY)
        org.junit.Assert.assertTrue(result is BillingLaunchResult.OfferTokenUnavailable)
    }

    @Test
    fun `launchSubscriptionPurchaseFlowForType returns LaunchFailed when billing flow returns non-OK`() = runTest(testDispatcher) {
        whenever(mockProvider.isReady()).thenReturn(true)

        val pricingPhases: ProductDetails.PricingPhases = mock()
        whenever(pricingPhases.pricingPhaseList).thenReturn(emptyList())

        val offerDetails: ProductDetails.SubscriptionOfferDetails = mock()
        whenever(offerDetails.offerToken).thenReturn("test_offer_token")
        whenever(offerDetails.pricingPhases).thenReturn(pricingPhases)

        val details: ProductDetails = mock()
        whenever(details.productId).thenReturn("aura_pro_monthly")
        whenever(details.subscriptionOfferDetails).thenReturn(listOf(offerDetails))

        val queryResult: QueryProductDetailsResult = mock()
        whenever(queryResult.productDetailsList).thenReturn(listOf(details))

        doAnswer {
            val callback = it.getArgument<ProductDetailsResponseListener>(1)
            callback.onProductDetailsResponse(
                BillingResult.newBuilder().setResponseCode(BillingClient.BillingResponseCode.OK).build(),
                queryResult
            )
        }.whenever(mockProvider).queryProductDetailsAsync(any(), any())

        val spyManager = spy(billingManager)
        doReturn(BillingResult.newBuilder().setResponseCode(BillingClient.BillingResponseCode.ITEM_UNAVAILABLE).build())
            .whenever(spyManager).launchSubscriptionPurchaseFlow(any(), any(), any())

        spyManager.queryProductDetails()

        val result = spyManager.launchSubscriptionPurchaseFlowForType(mock(), SubscriptionType.MONTHLY)
        org.junit.Assert.assertTrue(result is BillingLaunchResult.LaunchFailed)
        org.junit.Assert.assertEquals(BillingClient.BillingResponseCode.ITEM_UNAVAILABLE, (result as BillingLaunchResult.LaunchFailed).billingResult.responseCode)
    }
}
