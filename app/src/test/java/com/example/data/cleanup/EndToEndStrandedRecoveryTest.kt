package com.example.data.cleanup

import com.example.data.db.MediaEntity
import org.junit.Assert.*
import org.junit.Test

class EndToEndStrandedRecoveryTest {

    private data class SimulatedSemanticRepresentation(
        val mediaId: String,
        val representationType: String,
        val modelId: String,
        val dimensionality: Int,
        val vectorLength: Int
    )

    private class SimulatedRecoveryDatabase {
        val mediaItems = mutableMapOf<String, MediaEntity>()
        val semanticRepresentations = mutableListOf<SimulatedSemanticRepresentation>()

        fun autoHealStrandedEnrichment(): Int {
            var updatedCount = 0
            mediaItems.values.toList().forEach { item ->
                val isDeleted = item.isDeleted
                val compatible = item.compatibilityStatus !in listOf("CORRUPT", "UNSUPPORTED", "DELETED")
                val notPermanent = item.enrichmentStatus != "FAILED_PERMANENT"
                val reachedThreshold = item.enrichmentFailureCount >= 5

                val hasValidRepresentation = semanticRepresentations.any { s ->
                    s.mediaId == item.id &&
                    s.representationType == "VISUAL" &&
                    s.dimensionality >= 512 &&
                    s.vectorLength >= 512
                }

                if (!isDeleted && compatible && notPermanent && reachedThreshold && !hasValidRepresentation) {
                    mediaItems[item.id] = item.copy(
                        enrichmentStatus = "PENDING",
                        enrichmentFailureCount = 0
                    )
                    updatedCount++
                }
            }
            return updatedCount
        }

        fun getNextEnrichmentBatch(limit: Int): List<MediaEntity> {
            return mediaItems.values
                .filter { item ->
                    !item.isDeleted &&
                    item.compatibilityStatus !in listOf("CORRUPT", "UNSUPPORTED", "DELETED") &&
                    item.enrichmentStatus in listOf("PENDING", "FAILED_RETRYABLE", "TEXT_ONLY", "VISUAL_ONLY") &&
                    item.enrichmentFailureCount < 5
                }
                .take(limit)
        }

        fun updateEnrichmentStatus(id: String, status: String) {
            mediaItems[id]?.let {
                mediaItems[id] = it.copy(enrichmentStatus = status)
            }
        }
    }

    @Test
    fun `test A through E - complete state transition STRANDED to PENDING to PROCESSING to COMPLETE`() {
        val db = SimulatedRecoveryDatabase()
        
        // Setup stranded record
        val strandedId = "stranded-media-1"
        val initialStranded = MediaEntity(
            id = strandedId,
            title = "Stranded Photo",
            mediaType = "PHOTO",
            enrichmentStatus = "FAILED_RETRYABLE",
            enrichmentFailureCount = 5
        )
        db.mediaItems[strandedId] = initialStranded

        // Test A & B: Recovery Detection & Reset
        val recoveredCount = db.autoHealStrandedEnrichment()
        assertEquals(1, recoveredCount)

        val resetItem = db.mediaItems[strandedId]!!
        assertEquals("PENDING", resetItem.enrichmentStatus)
        assertEquals(0, resetItem.enrichmentFailureCount)

        // Test C: Worker Selection
        val batch = db.getNextEnrichmentBatch(10)
        assertEquals(1, batch.size)
        assertEquals(strandedId, batch[0].id)

        // Test D: Processing State Assignment
        db.updateEnrichmentStatus(strandedId, "PROCESSING")
        assertEquals("PROCESSING", db.mediaItems[strandedId]!!.enrichmentStatus)

        // Test E: Successful Completion
        db.updateEnrichmentStatus(strandedId, "COMPLETE")
        assertEquals("COMPLETE", db.mediaItems[strandedId]!!.enrichmentStatus)
        assertEquals(0, db.mediaItems[strandedId]!!.enrichmentFailureCount)
    }

    @Test
    fun `test F - TinyCLIP control record remains protected throughout recovery`() {
        val db = SimulatedRecoveryDatabase()

        val tinyclipId = "tinyclip-control-1"
        val controlEntity = MediaEntity(
            id = tinyclipId,
            title = "TinyCLIP Indexed Photo",
            mediaType = "PHOTO",
            enrichmentStatus = "COMPLETE",
            enrichmentFailureCount = 0
        )
        db.mediaItems[tinyclipId] = controlEntity

        // Add valid TinyCLIP representation
        val representation = SimulatedSemanticRepresentation(
            mediaId = tinyclipId,
            representationType = "VISUAL",
            modelId = "tinyclip-vit-8m-16",
            dimensionality = 512,
            vectorLength = 512
        )
        db.semanticRepresentations.add(representation)

        // Execute recovery pass
        val recoveredCount = db.autoHealStrandedEnrichment()
        assertEquals(0, recoveredCount)

        // Verify control record remains intact
        val afterRecovery = db.mediaItems[tinyclipId]!!
        assertEquals("COMPLETE", afterRecovery.enrichmentStatus)
        assertEquals(0, afterRecovery.enrichmentFailureCount)
        assertEquals("tinyclip-vit-8m-16", db.semanticRepresentations[0].modelId)
        assertEquals(512, db.semanticRepresentations[0].dimensionality)
    }

    @Test
    fun `test G - repeat recovery is idempotent and safe for completed records`() {
        val db = SimulatedRecoveryDatabase()

        val strandedId = "stranded-media-2"
        db.mediaItems[strandedId] = MediaEntity(
            id = strandedId,
            title = "Stranded Video",
            mediaType = "VIDEO",
            enrichmentStatus = "FAILED_RETRYABLE",
            enrichmentFailureCount = 5
        )

        // First recovery
        db.autoHealStrandedEnrichment()
        db.updateEnrichmentStatus(strandedId, "COMPLETE")
        db.semanticRepresentations.add(
            SimulatedSemanticRepresentation(strandedId, "VISUAL", "tinyclip-vit-8m-16", 512, 512)
        )

        // Second recovery pass
        val secondPassCount = db.autoHealStrandedEnrichment()
        assertEquals(0, secondPassCount)

        // Completed status remains COMPLETE
        assertEquals("COMPLETE", db.mediaItems[strandedId]!!.enrichmentStatus)
    }
}
