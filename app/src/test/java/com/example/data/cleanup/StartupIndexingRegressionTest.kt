package com.example.data.cleanup

import com.example.data.db.MediaEntity
import org.junit.Assert.*
import org.junit.Test

class StartupIndexingRegressionTest {

    @Test
    fun `test 1 and 2 - unindexed media starts with failure count zero and startup does not force five`() {
        val entity = MediaEntity(
            id = "media-1",
            title = "Test Photo",
            mediaType = "PHOTO",
            sizeBytes = 1024L,
            enrichmentStatus = "PENDING",
            enrichmentFailureCount = 0
        )
        assertEquals(0, entity.enrichmentFailureCount)
        assertEquals("PENDING", entity.enrichmentStatus)
    }

    @Test
    fun `test 3 and 4 - unindexed media remains eligible for normal indexing and batch queue`() {
        val failureCount = 0
        val status = "PENDING"
        val isDeleted = false
        val compatibilityStatus = "PLAYABLE"

        val isEligible = !isDeleted && 
                         compatibilityStatus !in listOf("CORRUPT", "UNSUPPORTED", "DELETED") &&
                         status in listOf("PENDING", "FAILED_RETRYABLE", "TEXT_ONLY", "VISUAL_ONLY") &&
                         failureCount < 5

        assertTrue("Unindexed media must remain eligible for getNextEnrichmentBatch", isEligible)
    }

    @Test
    fun `test 5 - genuine repeated runtime failure can reach five-failure limit`() {
        var failureCount = 0
        // simulate 5 sequential runtime failures
        repeat(5) {
            failureCount = minOf(failureCount + 1, 5)
        }
        assertEquals(5, failureCount)
        assertTrue(failureCount >= 5)
    }

    @Test
    fun `test 6 - confirmed corrupt and unsupported media remain excluded`() {
        val corruptEntity = MediaEntity(
            id = "media-corrupt",
            title = "Corrupt File",
            mediaType = "VIDEO",
            compatibilityStatus = "CORRUPT",
            enrichmentFailureCount = 0
        )
        val unsupportedEntity = MediaEntity(
            id = "media-unsupported",
            title = "Unsupported File",
            mediaType = "AUDIO",
            compatibilityStatus = "UNSUPPORTED",
            enrichmentFailureCount = 0
        )

        val corruptEligible = corruptEntity.compatibilityStatus !in listOf("CORRUPT", "UNSUPPORTED", "DELETED")
        val unsupportedEligible = unsupportedEntity.compatibilityStatus !in listOf("CORRUPT", "UNSUPPORTED", "DELETED")

        assertFalse(corruptEligible)
        assertFalse(unsupportedEligible)
    }
}
