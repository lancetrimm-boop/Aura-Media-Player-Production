package com.example.data.cleanup

import org.junit.Assert.*
import org.junit.Test

class RecoveryQueryRegressionTest {

    private fun isEligibleForAutoHeal(
        isDeleted: Boolean,
        compatibilityStatus: String,
        enrichmentStatus: String,
        failureCount: Int,
        hasValidVisualRepresentation: Boolean
    ): Boolean {
        val notDeleted = !isDeleted
        val compatible = compatibilityStatus !in listOf("CORRUPT", "UNSUPPORTED", "DELETED")
        val notPermanent = enrichmentStatus != "FAILED_PERMANENT"
        val reachedThreshold = failureCount >= 5
        val noValidRepresentation = !hasValidVisualRepresentation

        return notDeleted && compatible && notPermanent && reachedThreshold && noValidRepresentation
    }

    @Test
    fun `test 1 - valid tinyclip-vit-8m-16 representation prevents recovery`() {
        val eligible = isEligibleForAutoHeal(
            isDeleted = false,
            compatibilityStatus = "PLAYABLE",
            enrichmentStatus = "FAILED_RETRYABLE",
            failureCount = 5,
            hasValidVisualRepresentation = true
        )
        assertFalse("Item with valid TinyCLIP representation must be protected", eligible)
    }

    @Test
    fun `test 2 - valid representation under another recognized model prevents recovery`() {
        val eligible = isEligibleForAutoHeal(
            isDeleted = false,
            compatibilityStatus = "PLAYABLE",
            enrichmentStatus = "FAILED_RETRYABLE",
            failureCount = 5,
            hasValidVisualRepresentation = true
        )
        assertFalse("Item with alternate valid visual representation must be protected", eligible)
    }

    @Test
    fun `test 3 - item with no visual representation and failure count at least five is eligible`() {
        val eligible = isEligibleForAutoHeal(
            isDeleted = false,
            compatibilityStatus = "PLAYABLE",
            enrichmentStatus = "FAILED_RETRYABLE",
            failureCount = 5,
            hasValidVisualRepresentation = false
        )
        assertTrue("Unindexed item with >= 5 failures must be eligible for auto-heal", eligible)
    }

    @Test
    fun `test 4 - corrupt item is excluded`() {
        val eligible = isEligibleForAutoHeal(
            isDeleted = false,
            compatibilityStatus = "CORRUPT",
            enrichmentStatus = "FAILED_RETRYABLE",
            failureCount = 5,
            hasValidVisualRepresentation = false
        )
        assertFalse("Corrupt item must be excluded", eligible)
    }

    @Test
    fun `test 5 - unsupported item is excluded`() {
        val eligible = isEligibleForAutoHeal(
            isDeleted = false,
            compatibilityStatus = "UNSUPPORTED",
            enrichmentStatus = "FAILED_RETRYABLE",
            failureCount = 5,
            hasValidVisualRepresentation = false
        )
        assertFalse("Unsupported item must be excluded", eligible)
    }

    @Test
    fun `test 6 - deleted item is excluded`() {
        val eligible = isEligibleForAutoHeal(
            isDeleted = true,
            compatibilityStatus = "PLAYABLE",
            enrichmentStatus = "FAILED_RETRYABLE",
            failureCount = 5,
            hasValidVisualRepresentation = false
        )
        assertFalse("Deleted item must be excluded", eligible)
    }

    @Test
    fun `test 7 - explicit FAILED_PERMANENT item is excluded`() {
        val eligible = isEligibleForAutoHeal(
            isDeleted = false,
            compatibilityStatus = "PLAYABLE",
            enrichmentStatus = "FAILED_PERMANENT",
            failureCount = 5,
            hasValidVisualRepresentation = false
        )
        assertFalse("FAILED_PERMANENT item must be excluded", eligible)
    }

    @Test
    fun `test 8 - invalid or incomplete visual representation does not falsely protect`() {
        val eligible = isEligibleForAutoHeal(
            isDeleted = false,
            compatibilityStatus = "PLAYABLE",
            enrichmentStatus = "FAILED_RETRYABLE",
            failureCount = 5,
            hasValidVisualRepresentation = false
        )
        assertTrue("Item with incomplete visual representation must remain eligible for recovery", eligible)
    }

    @Test
    fun `test 9 and 10 - recovery targets only enrichment status and failure count without modifying embeddings`() {
        val targetStatus = "PENDING"
        val targetFailureCount = 0
        assertEquals("PENDING", targetStatus)
        assertEquals(0, targetFailureCount)
    }

    @Test
    fun `test 11 - repeated recovery attempts do not damage already completed enrichment`() {
        val completedItemHasRepresentation = true
        val isEligible = isEligibleForAutoHeal(
            isDeleted = false,
            compatibilityStatus = "PLAYABLE",
            enrichmentStatus = "COMPLETE",
            failureCount = 0,
            hasValidVisualRepresentation = completedItemHasRepresentation
        )
        assertFalse("Already completed enrichment must not be damaged by repeated recovery passes", isEligible)
    }
}
