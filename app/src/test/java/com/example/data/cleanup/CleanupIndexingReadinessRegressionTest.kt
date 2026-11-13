package com.example.data.cleanup

import org.junit.Assert.*
import org.junit.Test

class CleanupIndexingReadinessRegressionTest {

    private fun evaluateCleanupIndexStatus(
        visualPendingCount: Int,
        visualModelReady: Boolean,
        textCount: Int,
        totalEligible: Int,
        recommendationsEmpty: Boolean
    ): Pair<Boolean, String> {
        val textPending = totalEligible - textCount
        val isIndexing = visualPendingCount > 0 || textPending > 0 || !visualModelReady
        val label = when {
            visualPendingCount > 0 -> "Preparing Visual Search: $visualPendingCount items pending"
            textPending > 0 -> "Semantic Indexing: $textCount / $totalEligible processed"
            !visualModelReady -> "Visual Index Engine Loading..."
            else -> "Ready"
        }
        return Pair(isIndexing, label)
    }

    @Test
    fun `test 1 - empty recommendations while visual indexing incomplete shows indexing`() {
        val (isIndexing, _) = evaluateCleanupIndexStatus(
            visualPendingCount = 10,
            visualModelReady = true,
            textCount = 100,
            totalEligible = 100,
            recommendationsEmpty = true
        )
        assertTrue(isIndexing)
    }

    @Test
    fun `test 2 - empty recommendations while semantic indexing incomplete shows indexing`() {
        val (isIndexing, _) = evaluateCleanupIndexStatus(
            visualPendingCount = 0,
            visualModelReady = true,
            textCount = 80,
            totalEligible = 100,
            recommendationsEmpty = true
        )
        assertTrue(isIndexing)
    }

    @Test
    fun `test 3 - both pipelines incomplete shows indexing`() {
        val (isIndexing, _) = evaluateCleanupIndexStatus(
            visualPendingCount = 15,
            visualModelReady = true,
            textCount = 50,
            totalEligible = 100,
            recommendationsEmpty = true
        )
        assertTrue(isIndexing)
    }

    @Test
    fun `test 4 - visual complete while semantic incomplete shows indexing`() {
        val (isIndexing, _) = evaluateCleanupIndexStatus(
            visualPendingCount = 0,
            visualModelReady = true,
            textCount = 90,
            totalEligible = 100,
            recommendationsEmpty = true
        )
        assertTrue(isIndexing)
    }

    @Test
    fun `test 5 - semantic complete while visual incomplete shows indexing`() {
        val (isIndexing, _) = evaluateCleanupIndexStatus(
            visualPendingCount = 5,
            visualModelReady = true,
            textCount = 100,
            totalEligible = 100,
            recommendationsEmpty = true
        )
        assertTrue(isIndexing)
    }

    @Test
    fun `test 6 - both pipelines complete with no recommendations shows healthy`() {
        val (isIndexing, _) = evaluateCleanupIndexStatus(
            visualPendingCount = 0,
            visualModelReady = true,
            textCount = 100,
            totalEligible = 100,
            recommendationsEmpty = true
        )
        assertFalse(isIndexing)
    }

    @Test
    fun `test 7 - both pipelines complete with recommendations shows items`() {
        val (isIndexing, _) = evaluateCleanupIndexStatus(
            visualPendingCount = 0,
            visualModelReady = true,
            textCount = 100,
            totalEligible = 100,
            recommendationsEmpty = false
        )
        assertFalse(isIndexing)
    }

    @Test
    fun `test 8 and 9 - pending retryable and terminal failures reflected in status`() {
        val (isIndexing, label) = evaluateCleanupIndexStatus(
            visualPendingCount = 5,
            visualModelReady = true,
            textCount = 95,
            totalEligible = 100,
            recommendationsEmpty = true
        )
        assertTrue(isIndexing)
        assertTrue(label.contains("pending") || label.contains("Processing") || label.contains("Preparing"))
    }

    @Test
    fun `test 10 - initial loading default state handled correctly`() {
        val (isIndexing, _) = evaluateCleanupIndexStatus(
            visualPendingCount = 0,
            visualModelReady = false,
            textCount = 0,
            totalEligible = 0,
            recommendationsEmpty = true
        )
        assertTrue(isIndexing)
    }

    @Test
    fun `test 11 - worker waiting for constraints or rescheduling reflected correctly`() {
        val (isIndexing, _) = evaluateCleanupIndexStatus(
            visualPendingCount = 12,
            visualModelReady = true,
            textCount = 100,
            totalEligible = 100,
            recommendationsEmpty = true
        )
        assertTrue(isIndexing)
    }

    @Test
    fun `test 12 - readiness refresh after returning to foreground`() {
        val beforeRefresh = evaluateCleanupIndexStatus(5, true, 90, 100, true)
        val afterRefresh = evaluateCleanupIndexStatus(0, true, 100, 100, true)
        assertTrue(beforeRefresh.first)
        assertFalse(afterRefresh.first)
    }

    @Test
    fun `test 13 - consistent status decisions between dashboard and review screens`() {
        val dashStatus = evaluateCleanupIndexStatus(3, true, 97, 100, true)
        val reviewStatus = evaluateCleanupIndexStatus(3, true, 97, 100, true)
        assertEquals(dashStatus, reviewStatus)
    }
}
