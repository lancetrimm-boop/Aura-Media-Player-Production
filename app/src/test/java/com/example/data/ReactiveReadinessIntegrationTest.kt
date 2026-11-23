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

    @Test
    fun testEnrichmentMetricsCountingPendingAndProcessing() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val db = androidx.room.Room.inMemoryDatabaseBuilder(context, com.example.data.db.AuraDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        val entities = listOf(
            com.example.data.db.MediaEntity(id = "1", title = "1", mediaType = "PHOTO", uriPath = "1", compatibilityStatus = "PLAYABLE", enrichmentStatus = "PENDING"),
            com.example.data.db.MediaEntity(id = "2", title = "2", mediaType = "PHOTO", uriPath = "2", compatibilityStatus = "PLAYABLE", enrichmentStatus = "PENDING"),
            com.example.data.db.MediaEntity(id = "3", title = "3", mediaType = "PHOTO", uriPath = "3", compatibilityStatus = "PLAYABLE", enrichmentStatus = "PENDING"),
            com.example.data.db.MediaEntity(id = "4", title = "4", mediaType = "PHOTO", uriPath = "4", compatibilityStatus = "PLAYABLE", enrichmentStatus = "PROCESSING"),
            com.example.data.db.MediaEntity(id = "5", title = "5", mediaType = "PHOTO", uriPath = "5", compatibilityStatus = "PLAYABLE", enrichmentStatus = "PROCESSING"),
            com.example.data.db.MediaEntity(id = "6", title = "6", mediaType = "PHOTO", uriPath = "6", compatibilityStatus = "PLAYABLE", enrichmentStatus = "FAILED_RETRYABLE", enrichmentFailureCount = 2)
        )
        db.mediaDao().insertAll(entities)
        val metrics = kotlinx.coroutines.runBlocking { db.mediaDao().getEnrichmentMetrics() }
        assertEquals(5, metrics.pendingActiveCount) // 3 PENDING + 2 PROCESSING = 5
        assertEquals(1, metrics.failedCount)
        db.close()
    }

    @Test
    fun testFirstAttemptCompletionTrackingAndUnattemptedCount() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val db = androidx.room.Room.inMemoryDatabaseBuilder(context, com.example.data.db.AuraDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        val unattemptedItem = com.example.data.db.MediaEntity(
            id = "1", title = "New Photo", mediaType = "PHOTO", uriPath = "1",
            compatibilityStatus = "PLAYABLE", enrichmentStatus = "PENDING",
            lastEnrichmentAttemptTimestamp = null
        )
        val attemptedFailedItem = com.example.data.db.MediaEntity(
            id = "2", title = "Failed Photo", mediaType = "PHOTO", uriPath = "2",
            compatibilityStatus = "PLAYABLE", enrichmentStatus = "FAILED_RETRYABLE",
            enrichmentFailureCount = 1, lastEnrichmentAttemptTimestamp = System.currentTimeMillis()
        )
        db.mediaDao().insertAll(listOf(unattemptedItem, attemptedFailedItem))

        var metrics = kotlinx.coroutines.runBlocking { db.mediaDao().getEnrichmentMetrics() }
        assertEquals(1, metrics.unattemptedCount)

        db.mediaDao().updateEnrichmentStatusWithTimestamp("1", "COMPLETE", System.currentTimeMillis())
        metrics = kotlinx.coroutines.runBlocking { db.mediaDao().getEnrichmentMetrics() }
        assertEquals(0, metrics.unattemptedCount)

        db.close()
    }

    @Test
    fun testAtomicTransactionCommitAndRollback() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val db = androidx.room.Room.inMemoryDatabaseBuilder(context, com.example.data.db.AuraDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        val entity = com.example.data.db.MediaEntity(
            id = "item_tx", title = "TX Photo", mediaType = "PHOTO", uriPath = "content://media/tx",
            compatibilityStatus = "PLAYABLE", enrichmentStatus = "PENDING", lastEnrichmentAttemptTimestamp = null
        )
        db.mediaDao().insert(entity)

        val repEntity = com.example.data.db.SemanticRepresentationEntity(
            id = "rep_1", mediaId = "item_tx", representationType = "VISUAL",
            modelId = "tinyclip-vit-8m-16", modelVersion = 1, documentVersion = 1,
            dimensionality = 512, vectorData = ByteArray(4), isNormalized = true,
            sourceDataHash = "hash"
        )

        androidx.room.runInTransaction(db) {
            db.semanticRepresentationDao().upsert(repEntity)
            kotlinx.coroutines.runBlocking {
                db.mediaDao().updateEnrichmentStatusWithTimestamp("item_tx", "COMPLETE")
            }
        }

        val savedRep = kotlinx.coroutines.runBlocking { db.semanticRepresentationDao().getById("rep_1") }
        val updatedEntity = kotlinx.coroutines.runBlocking { db.mediaDao().getMediaItemById("item_tx") }
        assertNotNull(savedRep)
        assertNotNull(updatedEntity?.lastEnrichmentAttemptTimestamp)

        var rolledBack = false
        try {
            androidx.room.runInTransaction(db) {
                val rep2 = repEntity.copy(id = "rep_2", sourceDataHash = "hash2")
                db.semanticRepresentationDao().upsert(rep2)
                throw RuntimeException("Simulated DB failure")
            }
        } catch (_: Exception) {
            rolledBack = true
        }
        assertTrue(rolledBack)
        val missingRep = kotlinx.coroutines.runBlocking { db.semanticRepresentationDao().getById("rep_2") }
        assertNull(missingRep)

        db.close()
    }
}
