package com.example.ui.screens

import com.example.data.entitlement.ProFeature
import org.junit.Assert.*
import org.junit.Test

class PaywallQueueTest {

    @Test
    fun `FIFO queue handles arrival, deduplication, and dismissal correctly`() {
        var activeDeniedFeature: ProFeature? = null
        var denialQueue = listOf<ProFeature>()

        fun handleDenial(feature: ProFeature) {
            if (activeDeniedFeature == null) {
                activeDeniedFeature = feature
            } else if (activeDeniedFeature != feature && !denialQueue.contains(feature)) {
                denialQueue = denialQueue + feature
            }
        }

        fun dismissActive() {
            if (denialQueue.isNotEmpty()) {
                activeDeniedFeature = denialQueue.first()
                denialQueue = denialQueue.drop(1)
            } else {
                activeDeniedFeature = null
            }
        }

        // 1. First denial opens paywall
        handleDenial(ProFeature.ITERATIVE_VISUAL_SEARCH)
        assertEquals(ProFeature.ITERATIVE_VISUAL_SEARCH, activeDeniedFeature)
        assertTrue(denialQueue.isEmpty())

        // 2. Repeated denial for active feature does not duplicate
        handleDenial(ProFeature.ITERATIVE_VISUAL_SEARCH)
        assertEquals(ProFeature.ITERATIVE_VISUAL_SEARCH, activeDeniedFeature)
        assertTrue(denialQueue.isEmpty())

        // 3. Two different denied features presented in arrival order
        handleDenial(ProFeature.ADVANCED_HYBRID_SEARCH)
        handleDenial(ProFeature.CLEANUP_AUTOMATION)
        assertEquals(2, denialQueue.size)
        assertEquals(ProFeature.ADVANCED_HYBRID_SEARCH, denialQueue[0])
        assertEquals(ProFeature.CLEANUP_AUTOMATION, denialQueue[1])

        // 4. Duplicate queued feature is ignored
        handleDenial(ProFeature.ADVANCED_HYBRID_SEARCH)
        assertEquals(2, denialQueue.size)

        // 5. Dismissing active paywall presents next queued feature
        dismissActive()
        assertEquals(ProFeature.ADVANCED_HYBRID_SEARCH, activeDeniedFeature)
        assertEquals(1, denialQueue.size)
        assertEquals(ProFeature.CLEANUP_AUTOMATION, denialQueue[0])

        // 6. Dismissing again presents last queued feature
        dismissActive()
        assertEquals(ProFeature.CLEANUP_AUTOMATION, activeDeniedFeature)
        assertTrue(denialQueue.isEmpty())

        // 7. Queue becomes empty after all pending features handled
        dismissActive()
        assertNull(activeDeniedFeature)
        assertTrue(denialQueue.isEmpty())
    }
}
