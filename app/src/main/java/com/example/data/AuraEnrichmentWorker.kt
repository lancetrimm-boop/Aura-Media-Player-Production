package com.example.data

import android.content.Context
import android.util.Log
import androidx.work.*
import com.example.data.db.MediaEntity
import com.example.data.semantic.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Robust background worker for continuous AI embedding generation and enrichment.
 */
class AuraEnrichmentWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    companion object {
        private const val TAG = "AuraEnrichmentWorker"
        private const val BATCH_SIZE = 15 
        
        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiresBatteryNotLow(true)
                .setRequiresStorageNotLow(true)
                .build()

            val request = OneTimeWorkRequestBuilder<AuraEnrichmentWorker>()
                .setConstraints(constraints)
                .addTag(TAG)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                TAG,
                ExistingWorkPolicy.REPLACE, 
                request
            )
        }
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val repository = MediaRepository.getInstance(applicationContext)
        val db = repository.getDatabase() ?: return@withContext Result.retry()
        val mediaDao = db.mediaDao()
        
        mediaDao.recoverStuckEnrichment()

        val textEngine = repository.embeddingProvider
        val visualEngine = repository.mobileCLIPProvider
        val hasVisualReady = visualEngine != null && visualEngine.isReady()

        android.util.Log.d("AuraSemanticTrace", "ENRICHMENT_SESSION_START textEngine=${textEngine?.descriptor?.modelId} visualEngine=${visualEngine?.descriptor?.modelId} visualReady=$hasVisualReady")

        val startTime = System.currentTimeMillis()
        while (!isStopped && (System.currentTimeMillis() - startTime < 300000)) {
            val unattemptedCount = try { mediaDao.getUnattemptedCount() } catch (e: Exception) { -1 }
            if (unattemptedCount == -1) {
                Log.e(TAG, "Database error querying unattempted count; requesting retry.")
                return@withContext Result.retry()
            }
            if (unattemptedCount == 0) {
                logStats(repository)
                return@withContext Result.success()
            }

            val batch = mediaDao.getNextEnrichmentBatch(BATCH_SIZE)
            if (batch.isEmpty()) {
                Log.w(TAG, "Queue reported unattemptedCount=$unattemptedCount but next batch is empty; requesting retry.")
                return@withContext Result.retry()
            }

            Log.i(TAG, "Executing enrichment batch - Items: ${batch.size}, IDs: ${batch.map { it.id.take(8) }}, Statuses: ${batch.map { it.enrichmentStatus }}, FailureCounts: ${batch.map { it.enrichmentFailureCount }}")

            batch.forEach { entity ->
                if (isStopped) return@forEach

                if (repository.isForegroundVisualQueryActive.value) {
                    Log.d(TAG, "Foreground visual query active - yielding enrichment worker item")
                    kotlinx.coroutines.delay(100)
                    if (repository.isForegroundVisualQueryActive.value) return@forEach
                }

                val currentStatus = try { EnrichmentStatus.valueOf(entity.enrichmentStatus) } catch (e: Exception) { EnrichmentStatus.PENDING }
                
                val canImproveText = currentStatus == EnrichmentStatus.PENDING || 
                                    currentStatus == EnrichmentStatus.FAILED_RETRYABLE || 
                                    currentStatus == EnrichmentStatus.VISUAL_ONLY
                
                val canImproveVisual = hasVisualReady && (
                                    currentStatus == EnrichmentStatus.PENDING || 
                                    currentStatus == EnrichmentStatus.FAILED_RETRYABLE || 
                                    currentStatus == EnrichmentStatus.TEXT_ONLY
                                   )

                if (!canImproveText && !canImproveVisual) {
                    mediaDao.updateEnrichmentStatusWithTimestamp(entity.id, entity.enrichmentStatus)
                    return@forEach
                }

                try {
                    mediaDao.updateEnrichmentStatus(entity.id, EnrichmentStatus.PROCESSING.name)
                    
                    val representationsToSave = mutableListOf<SemanticRepresentation>()
                    val (finalStatus, visualFailed) = processItemEnrichment(repository, entity, hasVisualReady, representationsToSave)
                    
                    if (visualFailed) {
                        mediaDao.recordEnrichmentFailure(entity.id, finalStatus.name)
                    } else {
                        for (rep in representationsToSave) {
                            db.semanticRepresentationDao().upsert(RoomSemanticRepresentationRepository.toEntity(rep))
                        }
                        mediaDao.updateEnrichmentStatusWithTimestamp(entity.id, finalStatus.name)
                        for (rep in representationsToSave) {
                            if (repository.getMediaItemById(entity.id) != null) {
                                repository.semanticCandidateRetriever?.onRepresentationAdded(rep)
                            }
                        }
                    }
                    
                } catch (e: Exception) {
                    Log.e(TAG, "Unexpected error processing item ${entity.id}", e)
                    mediaDao.recordEnrichmentFailure(entity.id, EnrichmentStatus.FAILED_RETRYABLE.name)
                }
            }
        }

        logStats(repository)

        val finalUnattempted = try { mediaDao.getUnattemptedCount() } catch (_: Exception) { -1 }
        if (finalUnattempted == -1) {
            return@withContext Result.retry()
        } else if (!isStopped && finalUnattempted > 0) {
            Log.i(TAG, "Time budget expired or stopped with $finalUnattempted unattempted items remaining; requesting retry.")
            return@withContext Result.retry()
        }

        Result.success()
    }

    private suspend fun processItemEnrichment(
        repository: MediaRepository, 
        entity: MediaEntity,
        hasVisualReady: Boolean,
        representationsToSave: MutableList<SemanticRepresentation>
    ): Pair<EnrichmentStatus, Boolean> {
        val initialStatus = try { EnrichmentStatus.valueOf(entity.enrichmentStatus) } catch (e: Exception) { EnrichmentStatus.PENDING }
        
        // Modal attempts are independent
        val contentResult = processContentEnrichment(repository, entity, representationsToSave)
        val visualResult = if (hasVisualReady) processVisualEnrichment(repository, entity, representationsToSave) else ModalityResult.ENGINE_MISSING
        val visualFailed = (visualResult == ModalityResult.FAILURE)
        
        // Modal success definition (New OR Previously successful)
        val hasText = contentResult == ModalityResult.SUCCESS || 
                      contentResult == ModalityResult.ALREADY_PRESENT || 
                      initialStatus == EnrichmentStatus.TEXT_ONLY || 
                      initialStatus == EnrichmentStatus.COMPLETE
        
        val hasVisual = visualResult == ModalityResult.SUCCESS || 
                        visualResult == ModalityResult.ALREADY_PRESENT || 
                        initialStatus == EnrichmentStatus.VISUAL_ONLY || 
                        initialStatus == EnrichmentStatus.COMPLETE
        
        val finalStatus = when {
            hasText && hasVisual -> EnrichmentStatus.COMPLETE
            hasText -> EnrichmentStatus.TEXT_ONLY
            hasVisual -> EnrichmentStatus.VISUAL_ONLY
            else -> EnrichmentStatus.FAILED_RETRYABLE
        }

        android.util.Log.d("AuraSemanticTrace", "ENRICHMENT_ITEM mediaId=${entity.id} initial=${entity.enrichmentStatus} final=${finalStatus.name} text=$contentResult visual=$visualResult")
        
        return Pair(finalStatus, visualFailed)
    }

    private enum class ModalityResult { SUCCESS, FAILURE, ALREADY_PRESENT, ENGINE_MISSING }

    private suspend fun processContentEnrichment(
        repository: MediaRepository, 
        entity: MediaEntity,
        representationsToSave: MutableList<SemanticRepresentation>
    ): ModalityResult {
        val provider = repository.embeddingProvider ?: return ModalityResult.ENGINE_MISSING
        val repo = repository.semanticRepresentationRepository ?: return ModalityResult.FAILURE
        val currentHash = entity.contentHash ?: "v1_${entity.sizeBytes}_${entity.title.hashCode()}"
        val descriptor = provider.descriptor
        
        val existing = repo.getSpecificRepresentation(entity.id, descriptor.primaryType, descriptor)
        if (existing != null && existing.sourceDataHash == currentHash) return ModalityResult.ALREADY_PRESENT

        val input = SemanticInput.Text(entity.title)
        val result = provider.generateEmbedding(entity.id, input, currentHash)
        
        return when (result) {
            is EmbeddingResult.Success -> {
                representationsToSave.add(result.representation)
                ModalityResult.SUCCESS
            }
            is EmbeddingResult.Failure -> ModalityResult.FAILURE
        }
    }

    private suspend fun processVisualEnrichment(
        repository: MediaRepository, 
        entity: MediaEntity,
        representationsToSave: MutableList<SemanticRepresentation>
    ): ModalityResult {
        val provider = repository.mobileCLIPProvider 
        if (provider == null || !provider.isReady()) return ModalityResult.ENGINE_MISSING

        val repo = repository.semanticRepresentationRepository ?: return ModalityResult.FAILURE
        val descriptor = provider.descriptor
        val existing = repo.getSpecificRepresentation(entity.id, descriptor.primaryType, descriptor)
        if (existing != null) return ModalityResult.ALREADY_PRESENT

        val indexingService = repository.visualIndexingService
        if (indexingService != null) {
            val mediaItem = repository.mediaItemsMap.value[entity.id] ?: MediaItem(
                id = entity.id,
                title = entity.title,
                mediaType = entity.mediaType ?: "PHOTO",
                duration = "00:00",
                durationMs = entity.durationMs,
                genre = entity.genre ?: "",
                uriPath = entity.uriPath,
                imageUrl = entity.imageUrl,
                sizeBytes = entity.sizeBytes
            )
            val result = indexingService.indexVisual(applicationContext, mediaItem)
            return when (result) {
                is EmbeddingResult.Success -> {
                    representationsToSave.add(result.representation)
                    ModalityResult.SUCCESS
                }
                is EmbeddingResult.Failure -> ModalityResult.FAILURE
            }
        }

        val visualEngine = repository.visualContextEngine
        val success = visualEngine.enrichMedia(entity.id, entity.uriPath, entity.durationMs, applicationContext)
        return if (success) ModalityResult.SUCCESS else ModalityResult.FAILURE
    }

    private suspend fun logStats(repository: MediaRepository) {
        val db = repository.getDatabase() ?: return
        val mediaDao = db.mediaDao()
        
        try {
            val metrics = mediaDao.getEnrichmentMetrics()
            val total = metrics.totalEligible
            val textCount = metrics.textCount
            val visualCount = metrics.visualCount
            val complete = metrics.completeCount
            val textOnly = metrics.textOnlyCount
            val failed = metrics.failedCount
            
            val usableCoverage = if (total > 0) (textCount.toFloat() / total * 100) else 100f
            val coverageStr = String.format(java.util.Locale.US, "%.2f%%", usableCoverage)
            
            android.util.Log.i("AuraSemanticTrace", "EMBEDDING_PROGRESS total=$total text=$textCount visual=$visualCount complete=$complete textOnly=$textOnly usableCoverage=$coverageStr failed=$failed")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to log enrichment stats", e)
        }
    }
}
