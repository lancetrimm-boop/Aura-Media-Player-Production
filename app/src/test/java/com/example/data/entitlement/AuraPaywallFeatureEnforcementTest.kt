package com.example.data.entitlement

import com.example.data.db.UserPreferenceDao
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.*

@OptIn(ExperimentalCoroutinesApi::class)
class AuraPaywallFeatureEnforcementTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private val testScope = TestScope(testDispatcher)
    private val mockDao: UserPreferenceDao = mock()
    private lateinit var entitlementRepository: EntitlementRepository

    @Before
    fun setup() = runBlocking {
        whenever(mockDao.getPreference(any())).thenReturn(null)
        entitlementRepository = EntitlementRepository(mockDao, testScope)
    }

    @Test
    fun `Free user See Similar attempt emits ITERATIVE_VISUAL_SEARCH denial and blocks execution`() = runTest(testDispatcher) {
        val deniedEvents = mutableListOf<ProFeature>()
        val job = launch {
            entitlementRepository.accessDeniedEvents.collect { deniedEvents.add(it) }
        }

        // Verify initial Free state
        assertFalse(entitlementRepository.proState.value.isPro)

        // Simulate feature availability check as performed in MediaRepository#getSimilarMedia
        val isEntitled = entitlementRepository.isFeatureAvailable(ProFeature.ITERATIVE_VISUAL_SEARCH)
        assertFalse("Free user must not be entitled to See Similar", isEntitled)
        assertEquals(1, deniedEvents.size)
        assertEquals(ProFeature.ITERATIVE_VISUAL_SEARCH, deniedEvents[0])

        // Update to Pro and verify entitlement
        entitlementRepository.updateEntitlement(true)
        assertTrue(entitlementRepository.isFeatureAvailable(ProFeature.ITERATIVE_VISUAL_SEARCH))

        job.cancel()
    }

    @Test
    fun `Free user Advanced Hybrid Search attempt emits ADVANCED_HYBRID_SEARCH denial`() = runTest(testDispatcher) {
        val deniedEvents = mutableListOf<ProFeature>()
        val job = launch {
            entitlementRepository.accessDeniedEvents.collect { deniedEvents.add(it) }
        }

        val isEntitled = entitlementRepository.isFeatureAvailable(ProFeature.ADVANCED_HYBRID_SEARCH)
        assertFalse("Free user must not be entitled to Advanced Hybrid Search", isEntitled)
        assertEquals(1, deniedEvents.size)
        assertEquals(ProFeature.ADVANCED_HYBRID_SEARCH, deniedEvents[0])

        job.cancel()
    }

    @Test
    fun `Free user Safe Delete attempt emits CLEANUP_AUTOMATION denial`() = runTest(testDispatcher) {
        val deniedEvents = mutableListOf<ProFeature>()
        val job = launch {
            entitlementRepository.accessDeniedEvents.collect { deniedEvents.add(it) }
        }

        val isEntitled = entitlementRepository.isFeatureAvailable(ProFeature.CLEANUP_AUTOMATION)
        assertFalse("Free user must not be entitled to Cleanup Automation", isEntitled)
        assertEquals(1, deniedEvents.size)
        assertEquals(ProFeature.CLEANUP_AUTOMATION, deniedEvents[0])

        job.cancel()
    }

    @Test
    fun `Free user Moments Export attempt emits MOMENTS_EXPORT denial`() = runTest(testDispatcher) {
        val deniedEvents = mutableListOf<ProFeature>()
        val job = launch {
            entitlementRepository.accessDeniedEvents.collect { deniedEvents.add(it) }
        }

        val isEntitled = entitlementRepository.isFeatureAvailable(ProFeature.MOMENTS_EXPORT)
        assertFalse("Free user must not be entitled to Moments Export", isEntitled)
        assertEquals(1, deniedEvents.size)
        assertEquals(ProFeature.MOMENTS_EXPORT, deniedEvents[0])

        job.cancel()
    }

    @Test
    fun `Pro user retains access to all entitled features without denial`() = runTest(testDispatcher) {
        entitlementRepository.updateEntitlement(true)

        assertTrue(entitlementRepository.isFeatureAvailable(ProFeature.ITERATIVE_VISUAL_SEARCH))
        assertTrue(entitlementRepository.isFeatureAvailable(ProFeature.ADVANCED_HYBRID_SEARCH))
        assertTrue(entitlementRepository.isFeatureAvailable(ProFeature.CLEANUP_AUTOMATION))
        assertTrue(entitlementRepository.isFeatureAvailable(ProFeature.MOMENTS_EXPORT))
    }
}
