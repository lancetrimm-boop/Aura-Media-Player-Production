package com.example.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE)
class ReactiveReadinessIntegrationTest {

    @Test
    fun testVisualIndexReadinessStateModelWithDeferredRetries() {
        val readiness = VisualIndexReadiness(
            state = VisualIndexState.GREEN_READY,
            totalEligible = 2121,
            verifiedVisualCount = 2121,
            pendingCount = 0,
            processingCount = 0,
            failedCount = 148,
            label = "Visual Search Ready · 2121 indexed · 148 awaiting retry",
            isModelReady = true,
            isInitialScanComplete = true
        )
        assertEquals(VisualIndexState.GREEN_READY, readiness.state)
        assertEquals(2121, readiness.totalEligible)
        assertEquals(0, readiness.pendingCount)
        assertEquals(148, readiness.failedCount)
        assertTrue(readiness.isInitialScanComplete)
    }

    @Test
    fun testVisualIndexReadinessStateModelActiveIndexingYellow() {
        val readiness = VisualIndexReadiness(
            state = VisualIndexState.YELLOW_INDEXING,
            totalEligible = 2269,
            verifiedVisualCount = 2121,
            pendingCount = 148,
            processingCount = 0,
            failedCount = 148,
            label = "Preparing Visual Search: 2121 / 2269 (93%)",
            isModelReady = true,
            isInitialScanComplete = false
        )
        assertEquals(VisualIndexState.YELLOW_INDEXING, readiness.state)
        assertEquals(2269, readiness.totalEligible)
        assertEquals(148, readiness.pendingCount)
        assertFalse(readiness.isInitialScanComplete)
    }
}
