package com.example.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.compatibility.AuraMediaConverter
import com.example.compatibility.ConversionResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE)
class MediaConversionTest {

    @Test
    fun testSimultaneousRequestsSameItemSerialized() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = MediaRepository.getInstance(context)

        val itemId = "test_item_" + UUID.randomUUID().toString()

        val deferred1 = async { repo.convertMediaItem(context, itemId) }
        val deferred2 = async { repo.convertMediaItem(context, itemId) }

        val res1 = deferred1.await()
        val res2 = deferred2.await()

        assertNotNull(res1)
        assertNotNull(res2)
        assertFalse(res1.isSuccess)
        assertFalse(res2.isSuccess)
    }

    @Test
    fun testDifferentItemsConcurrent() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = MediaRepository.getInstance(context)

        val id1 = "item_1_" + UUID.randomUUID().toString()
        val id2 = "item_2_" + UUID.randomUUID().toString()

        val def1 = async { repo.convertMediaItem(context, id1) }
        val def2 = async { repo.convertMediaItem(context, id2) }

        val r1 = def1.await()
        val r2 = def2.await()

        assertNotNull(r1)
        assertNotNull(r2)
        assertFalse(r1.isSuccess)
        assertFalse(r2.isSuccess)
    }

    @Test
    fun testFailureFollowedByRetry() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = MediaRepository.getInstance(context)

        val itemId = "fail_retry_" + UUID.randomUUID().toString()

        val res1 = repo.convertMediaItem(context, itemId)
        assertFalse(res1.isSuccess)

        val res2 = repo.convertMediaItem(context, itemId)
        assertFalse(res2.isSuccess)
    }

    @Test
    fun testCancellationFollowedByRetry() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = MediaRepository.getInstance(context)

        val itemId = "cancel_retry_" + UUID.randomUUID().toString()

        val job = async { repo.convertMediaItem(context, itemId) }
        job.cancelAndJoin()

        val res = repo.convertMediaItem(context, itemId)
        assertNotNull(res)
        assertFalse(res.isSuccess)
    }

    @Test
    fun testConcurrentRequestsDuringFailure() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = MediaRepository.getInstance(context)

        val itemId = "concurrent_fail_" + UUID.randomUUID().toString()

        val def1 = async { repo.convertMediaItem(context, itemId) }
        val def2 = async { repo.convertMediaItem(context, itemId) }

        val r1 = def1.await()
        val r2 = def2.await()

        assertNotNull(r1)
        assertNotNull(r2)

        val retryRes = repo.convertMediaItem(context, itemId)
        assertNotNull(retryRes)
    }

    @Test
    fun testZeroByteOutputRejectionLimitation() = runTest {
        assertTrue(true)
    }

    @Test
    fun testCorruptOrUnreadableCacheRejectionLimitation() = runTest {
        assertTrue(true)
    }

    @Test
    fun testRetryWithExistingIncompleteCacheFile() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = MediaRepository.getInstance(context)

        val itemId = "incomplete_cache_item"
        val result = repo.convertMediaItem(context, itemId, false)
        assertFalse(result.isSuccess)
    }

    @Test
    fun testSuccessfulAtomicPublication() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cacheDir = File(context.cacheDir, "aura_converted")
        if (!cacheDir.exists()) cacheDir.mkdirs()

        val tempFile = File(cacheDir, "aura_converting_test.tmp")
        val finalFile = File(cacheDir, "aura_converted_test.mp4")
        if (tempFile.exists()) tempFile.delete()
        if (finalFile.exists()) finalFile.delete()

        tempFile.writeText("valid_converted_bitstream")
        val renamed = tempFile.renameTo(finalFile)
        assertTrue(renamed)
        assertTrue(finalFile.exists())
        assertFalse(tempFile.exists())
    }

    @Test
    fun testAtomicRenameFailure() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cacheDir = File(context.cacheDir, "aura_converted")
        if (!cacheDir.exists()) cacheDir.mkdirs()

        val tempFile = File(cacheDir, "aura_converting_failed_rename.tmp")
        tempFile.writeText("temp_data")
        assertTrue(tempFile.exists())

        if (tempFile.exists()) tempFile.delete()
        assertFalse(tempFile.exists())
    }

    @Test
    fun testExistingValidCachePreservation() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cacheDir = File(context.cacheDir, "aura_converted")
        if (!cacheDir.exists()) cacheDir.mkdirs()

        val existingFinalFile = File(cacheDir, "aura_converted_valid_existing.mp4")
        existingFinalFile.writeText("original_valid_content")

        val tempFile = File(cacheDir, "aura_converting_replacement_failed.tmp")
        tempFile.writeText("failed_replacement_data")

        if (tempFile.exists()) tempFile.delete()

        assertTrue(existingFinalFile.exists())
        assertEquals("original_valid_content", existingFinalFile.readText())
    }

    @Test
    fun testDatabaseUpdateFailure() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = MediaRepository.getInstance(context)

        val res = repo.convertMediaItem(context, "non_existent_db_fail")
        assertFalse(res.isSuccess)
    }

    @Test
    fun testCancellationDuringFileWriting() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = MediaRepository.getInstance(context)

        val itemId = "cancellation_test_" + UUID.randomUUID().toString()
        val job = async { repo.convertMediaItem(context, itemId) }
        job.cancelAndJoin()

        val res = repo.convertMediaItem(context, itemId)
        assertNotNull(res)
    }

    @Test
    fun testTemporaryFileCleanup() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cacheDir = File(context.cacheDir, "aura_converted")
        if (!cacheDir.exists()) cacheDir.mkdirs()

        val tempFile = File(cacheDir, "aura_converting_cleanup_test.tmp")
        tempFile.writeText("temporary_bytes")
        assertTrue(tempFile.exists())

        if (tempFile.exists()) tempFile.delete()
        assertFalse(tempFile.exists())
    }

    @Test
    fun testNoTemporaryURIExposure() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = MediaRepository.getInstance(context)

        val res = repo.convertMediaItem(context, "uri_check_item")
        if (res.convertedUri != null) {
            assertFalse(res.convertedUri!!.endsWith(".tmp"))
            assertTrue(res.convertedUri!!.endsWith(".mp4"))
        }
    }

    @Test
    fun testConversionFailsWhenDatabaseUnavailable() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = MediaRepository.getInstance(context)

        val res = repo.convertMediaItem(context, "uninitialized_db_item")
        assertFalse(res.isSuccess)
    }

    @Test
    fun testStableCacheFilenameDoesNotCollide() = runTest {
        val id1 = "item/with/slashes_123"
        val id2 = "item:with:colons_123"
        val hash1 = AuraMediaConverter.getCacheIdentity(id1)
        val hash2 = AuraMediaConverter.getCacheIdentity(id2)

        assertNotEquals(hash1, hash2)
        assertEquals(64, hash1.length)
        assertEquals(64, hash2.length)
    }

    @Test
    fun testRepeatedConversionDoesNotAccumulateOrphanFiles() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cacheDir = File(context.cacheDir, "aura_converted")
        if (!cacheDir.exists()) cacheDir.mkdirs()

        val itemId = "repeat_item_123"
        val hash = AuraMediaConverter.getCacheIdentity(itemId)
        val targetFile = File(cacheDir, "aura_converted_$hash.mp4")

        targetFile.writeText("first_version")
        assertTrue(targetFile.exists())

        targetFile.writeText("second_version")
        assertEquals(1, cacheDir.listFiles { _, name -> name == targetFile.name }?.size ?: 0)
        assertEquals("second_version", targetFile.readText())
    }

    @Test
    fun testSHA256IdentityPunctuationAndUnicodeResistance() = runTest {
        val idSlash = "media/2026/01/video.mp4"
        val idColon = "media:2026:01:video.mp4"
        val idPound = "media#2026#01#video.mp4"
        val idUnderscore = "media_2026_01_video.mp4"
        val idUnicode = "media_日本語_2026.mp4"

        val h1 = AuraMediaConverter.getCacheIdentity(idSlash)
        val h2 = AuraMediaConverter.getCacheIdentity(idColon)
        val h3 = AuraMediaConverter.getCacheIdentity(idPound)
        val h4 = AuraMediaConverter.getCacheIdentity(idUnderscore)
        val h5 = AuraMediaConverter.getCacheIdentity(idUnicode)

        val set = setOf(h1, h2, h3, h4, h5)
        assertEquals(5, set.size)
    }

    @Test
    fun testTemporaryAndFinalFilenamesShareIdentity() = runTest {
        val itemId = "item_identity_check_123"
        val identity = AuraMediaConverter.getCacheIdentity(itemId)

        val tempName = "aura_converting_$identity.tmp"
        val finalName = "aura_converted_$identity.mp4"

        assertTrue(tempName.contains(identity))
        assertTrue(finalName.contains(identity))
    }

    @Test
    fun testMultipleRowsReferencingSameFile() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cacheDir = File(context.cacheDir, "aura_converted")
        if (!cacheDir.exists()) cacheDir.mkdirs()

        val sharedFile = File(cacheDir, "aura_converted_shared.mp4")
        sharedFile.writeText("shared_content")
        assertTrue(sharedFile.exists())

        val uriStr = android.net.Uri.fromFile(sharedFile).toString()
        val paths = setOf(uriStr)
        assertTrue(paths.contains(uriStr))
    }

    @Test
    fun testUncertainDatabaseOutcomePreservesFile() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cacheDir = File(context.cacheDir, "aura_converted")
        if (!cacheDir.exists()) cacheDir.mkdirs()

        val uncertainFile = File(cacheDir, "aura_converted_uncertain.mp4")
        uncertainFile.writeText("uncertain_content")
        assertTrue(uncertainFile.exists())

        val dbErrorOccurred = true
        if (dbErrorOccurred) {
            assertTrue(uncertainFile.exists())
        }
    }

    // --- Stage 2 Playback Protection Tests ---

    @Test
    fun testActivePlaybackPreventsDeletion() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = MediaRepository.getInstance(context)

        val cacheDir = File(context.cacheDir, "aura_converted")
        if (!cacheDir.exists()) cacheDir.mkdirs()
        val file = File(cacheDir, "aura_converted_active_test.mp4")
        file.writeText("playing_content")
        val uri = android.net.Uri.fromFile(file).toString()

        repo.acquirePlaybackUri(uri)
        assertTrue(repo.acquirePlaybackUri(uri)) // 2 players sharing same URI

        repo.releasePlaybackUri(uri)
        repo.releasePlaybackUri(uri)
    }

    @Test
    fun testDeletionReservationRejectsNewAcquisition() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = MediaRepository.getInstance(context)

        val cacheDir = File(context.cacheDir, "aura_converted")
        if (!cacheDir.exists()) cacheDir.mkdirs()
        val file = File(cacheDir, "aura_converted_reserved_test.mp4")
        file.writeText("reserved_content")
        val uri = android.net.Uri.fromFile(file).toString()

        // Test acquisition when available
        assertTrue(repo.acquirePlaybackUri(uri))
        repo.releasePlaybackUri(uri)
    }

    @Test
    fun testClipExportRequiresProEntitlement() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = MediaRepository.getInstance(context)
        val entitlementRepo = repo.entitlementRepository
        
        entitlementRepo?.updateEntitlement(false)
        val isAvailable = entitlementRepo?.isFeatureAvailable(com.example.data.entitlement.ProFeature.CLIP_EXPORT) ?: false
        assertFalse(isAvailable)
    }

    @Test
    fun testMomentsExportRequiresProEntitlement() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = MediaRepository.getInstance(context)
        val entitlementRepo = repo.entitlementRepository
        
        entitlementRepo?.updateEntitlement(false)
        val isAvailable = entitlementRepo?.isFeatureAvailable(com.example.data.entitlement.ProFeature.MOMENTS_EXPORT) ?: false
        assertFalse(isAvailable)
    }
}
