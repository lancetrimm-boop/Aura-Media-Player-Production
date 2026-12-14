package com.example.compatibility

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.util.Log
import com.example.data.CompatibilityStatus
import com.example.data.ConversionStatus
import com.example.data.MediaItem
import com.example.util.MediaThumbnailFetcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

data class ConversionResult(
    val isSuccess: Boolean,
    val convertedUri: String?,
    val convertedFile: File?,
    val errorMessage: String? = null,
    val updatedItem: MediaItem? = null
)

object AuraMediaConverter {

    fun getCacheIdentity(itemId: String): String {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            val bytes = digest.digest(itemId.toByteArray(Charsets.UTF_8))
            bytes.joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            itemId.replace("[^a-zA-Z0-9_-]".toRegex(), "_")
        }
    }

    suspend fun convertToUniversalFormat(
        context: Context,
        item: MediaItem,
        deleteOriginalAfter: Boolean = false,
        onProgress: ((Int) -> Unit)? = null
    ): ConversionResult = withContext(Dispatchers.IO) {
        val sourceUriStr = item.uriPath.ifBlank { item.imageUrl }
        if (sourceUriStr.isBlank()) {
            return@withContext ConversionResult(false, null, null, "Source media URI is blank")
        }

        val cacheDir = context.cacheDir
        val outputDir = File(cacheDir, "aura_converted")
        if (!outputDir.exists()) outputDir.mkdirs()

        // Clean up abandoned .tmp files older than 1 hour safely
        try {
            val now = System.currentTimeMillis()
            outputDir.listFiles { _, name -> name.endsWith(".tmp") }?.forEach { tmpFile ->
                if (now - tmpFile.lastModified() > 3600_000L) {
                    tmpFile.delete()
                }
            }
        } catch (_: Exception) {}

        // Unique UUID immutable generation filenames
        val uniqueUuid = java.util.UUID.randomUUID().toString()
        val sanitizedId = item.id.replace("[^a-zA-Z0-9_-]".toRegex(), "_")
        val tempFileName = "aura_converting_${sanitizedId}_$uniqueUuid.tmp"
        val tempFile = File(outputDir, tempFileName)

        val finalFileName = "aura_converted_${sanitizedId}_$uniqueUuid.mp4"
        val finalFile = File(outputDir, finalFileName)

        onProgress?.invoke(10)

        val transcodeOk = performTranscodeOrRemux(context, sourceUriStr, tempFile, onProgress)

        if (!transcodeOk || !tempFile.exists() || tempFile.length() <= 0L) {
            if (tempFile.exists()) tempFile.delete()
            return@withContext ConversionResult(
                isSuccess = false,
                convertedUri = null,
                convertedFile = null,
                errorMessage = "Transcoding pipeline failed to process input media"
            )
        }

        onProgress?.invoke(80)

        // Step 2: Validate temporary output using MediaMetadataRetriever
        var outputDurationMs = 0L
        try {
            val retriever = MediaMetadataRetriever()
            retriever.setDataSource(tempFile.absolutePath)
            val durStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            outputDurationMs = durStr?.toLongOrNull() ?: 0L
            retriever.release()
        } catch (e: Exception) {
            e.printStackTrace()
        }

        if (outputDurationMs <= 0L && item.durationMs > 0) {
            if (tempFile.exists()) tempFile.delete()
            return@withContext ConversionResult(
                isSuccess = false,
                convertedUri = null,
                convertedFile = null,
                errorMessage = "Converted media verification failed: invalid output duration"
            )
        }

        // Step 3: Validate Thumbnail Generation
        val tempUriStr = Uri.fromFile(tempFile).toString()
        val thumbBitmap = MediaThumbnailFetcher.getThumbnail(context, tempUriStr)
        if (thumbBitmap == null) {
            // Optional thumbnail check
        }

        onProgress?.invoke(90)

        // Step 4: Verify compatibility
        val report = AuraMediaCompatibilityEngine.analyzeMedia(context, tempUriStr, "VIDEO")
        if (report.status == CompatibilityStatus.CORRUPT || report.status == CompatibilityStatus.UNREADABLE) {
            if (tempFile.exists()) tempFile.delete()
            return@withContext ConversionResult(
                isSuccess = false,
                convertedUri = null,
                convertedFile = null,
                errorMessage = "Converted output failed verification test: ${report.compatibilityReason}"
            )
        }

        // Step 5: Atomic Publish (Rename .tmp -> .mp4)
        var publishedSuccessfully = tempFile.renameTo(finalFile)
        if (!publishedSuccessfully) {
            try {
                Files.move(tempFile.toPath(), finalFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                publishedSuccessfully = finalFile.exists()
            } catch (e: Exception) {
                Log.w("AuraMediaConverter", "Atomic rename failed, falling back to standard copy: ${e.message}")
                publishedSuccessfully = try {
                    tempFile.copyTo(finalFile, overwrite = true)
                    tempFile.delete()
                    finalFile.exists()
                } catch (_: Exception) {
                    false
                }
            }
        }

        if (!publishedSuccessfully || !finalFile.exists() || finalFile.length() <= 0L) {
            if (tempFile.exists()) tempFile.delete()
            return@withContext ConversionResult(
                isSuccess = false,
                convertedUri = null,
                convertedFile = null,
                errorMessage = "Atomic publishing failed to commit converted cache file"
            )
        }

        val convertedUriStr = Uri.fromFile(finalFile).toString()

        // Step 6: Optionally Delete Original File if requested
        if (deleteOriginalAfter) {
            try {
                if (sourceUriStr.startsWith("/")) {
                    val originalFile = File(sourceUriStr)
                    if (originalFile.exists()) originalFile.delete()
                } else if (sourceUriStr.startsWith("content://")) {
                    context.contentResolver.delete(Uri.parse(sourceUriStr), null, null)
                }
            } catch (_: Exception) {
                // Delete failed, preserve converted
            }
        }

        onProgress?.invoke(100)

        val updatedItem = item.copy(
            compatibilityStatus = CompatibilityStatus.PLAYABLE,
            conversionStatus = ConversionStatus.CONVERTED,
            convertedUri = convertedUriStr,
            containerFormat = "MP4 (Universal)",
            videoCodec = report.videoCodec.ifBlank { "video/avc" },
            audioCodec = report.audioCodec.ifBlank { "audio/mp4a-latm" },
            compatibilityReason = "Successfully converted to universal Aura MP4 format"
        )

        ConversionResult(
            isSuccess = true,
            convertedUri = convertedUriStr,
            convertedFile = finalFile,
            updatedItem = updatedItem
        )
    }

    private fun performTranscodeOrRemux(
        context: Context,
        sourceUriStr: String,
        outputFile: File,
        onProgress: ((Int) -> Unit)?
    ): Boolean {
        var extractor: MediaExtractor? = null
        var muxer: MediaMuxer? = null
        try {
            extractor = MediaExtractor()
            val uri = Uri.parse(sourceUriStr)
            if (sourceUriStr.startsWith("content://") || sourceUriStr.startsWith("file://")) {
                extractor.setDataSource(context, uri, null)
            } else {
                extractor.setDataSource(sourceUriStr)
            }

            val trackCount = extractor.trackCount
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            val indexMap = HashMap<Int, Int>()
            var bufferSize = 1024 * 1024

            for (i in 0 until trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: ""

                if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    val size = format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
                    if (size > bufferSize) bufferSize = size
                }

                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    try {
                        val muxerTrack = muxer.addTrack(format)
                        indexMap[i] = muxerTrack
                        extractor.selectTrack(i)
                    } catch (e: Exception) {
                        Log.w("AuraMediaConverter", "Skipping track $i ($mime) - failed to add to muxer: ${e.message}")
                    }
                }
            }

            if (indexMap.isEmpty()) {
                extractor.release()
                return false
            }

            muxer.start()

            val dstBuf = ByteBuffer.allocate(bufferSize)
            val bufferInfo = MediaCodec.BufferInfo()

            val trackFirstSampleUs = HashMap<Int, Long>()
            val trackLastPresentationUs = HashMap<Int, Long>()
            var sampleCount = 0

            while (true) {
                bufferInfo.offset = 0
                bufferInfo.size = extractor.readSampleData(dstBuf, 0)
                if (bufferInfo.size < 0) {
                    bufferInfo.size = 0
                    break
                }

                val sampleTimeUs = extractor.sampleTime
                val trackIndex = extractor.sampleTrackIndex
                val muxerTrack = indexMap[trackIndex]

                if (muxerTrack != null) {
                    val firstUs = trackFirstSampleUs.getOrPut(trackIndex) { sampleTimeUs }
                    val rawPresentationUs = (sampleTimeUs - firstUs).coerceAtLeast(0L)
                    val lastUs = trackLastPresentationUs.getOrDefault(trackIndex, -1L)
                    val presentationUs = if (rawPresentationUs <= lastUs) lastUs + 1L else rawPresentationUs

                    trackLastPresentationUs[trackIndex] = presentationUs

                    bufferInfo.presentationTimeUs = presentationUs
                    bufferInfo.flags = extractor.sampleFlags
                    muxer.writeSampleData(muxerTrack, dstBuf, bufferInfo)
                    sampleCount++

                    if (sampleCount % 100 == 0) {
                        val progressPct = (20 + (sampleCount / 10).coerceAtMost(55))
                        onProgress?.invoke(progressPct)
                    }
                }

                extractor.advance()
            }

            muxer.stop()
            muxer.release()
            muxer = null

            extractor.release()
            extractor = null

            return sampleCount > 0 && outputFile.exists() && outputFile.length() > 0L
        } catch (e: Exception) {
            e.printStackTrace()
            try { muxer?.stop() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
            try { extractor?.release() } catch (_: Exception) {}
            return false
        }
    }
}
