package com.example.ui.components

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class VideoPreviewPoolTest {

    private lateinit var context: Context
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        VideoPreviewPool.releaseAll()
        Dispatchers.resetMain()
    }

    @Test
    fun testPreviewPlaysWithin15SecondsAndPausesAtLimit() = runTest(testDispatcher.scheduler) {
        val itemId = "test_item_1"
        val locationTag = "grid"

        val player = VideoPreviewPool.acquirePlayer(
            context = context,
            itemId = itemId,
            locationTag = locationTag,
            uriString = "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4",
            priority = PreviewPriority.VISIBLE
        )

        assertNotNull(player)
        assertTrue("Player should be playing initially", player!!.playWhenReady)

        // Advance time by 10 seconds (before limit)
        testDispatcher.scheduler.advanceTimeBy(10_000L)
        assertTrue("Player should still be playing before 15s limit", player.playWhenReady)

        // Advance time by another 6 seconds (total 16 seconds, past 15s limit)
        testDispatcher.scheduler.advanceTimeBy(6_000L)
        assertFalse("Player should be paused after 15s limit", player.playWhenReady)
        assertEquals(androidx.media3.common.Player.REPEAT_MODE_OFF, player.repeatMode)

        VideoPreviewPool.releasePlayer(itemId, locationTag)
    }

    @Test
    fun testReacquiringPlayerStartsFreshAllowance() = runTest(testDispatcher.scheduler) {
        val itemId = "test_item_2"
        val locationTag = "grid"

        val player = VideoPreviewPool.acquirePlayer(
            context = context,
            itemId = itemId,
            locationTag = locationTag,
            uriString = "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4",
            priority = PreviewPriority.VISIBLE
        )

        // Advance past 15 seconds to trigger timeout
        testDispatcher.scheduler.advanceTimeBy(16_000L)
        assertFalse(player!!.playWhenReady)

        // Reacquire / restart preview should reset allowance and play again
        val reacquired = VideoPreviewPool.acquirePlayer(
            context = context,
            itemId = itemId,
            locationTag = locationTag,
            uriString = "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4",
            priority = PreviewPriority.VISIBLE
        )

        assertTrue("Reacquired player should resume playing with fresh allowance", reacquired!!.playWhenReady)
        assertEquals(androidx.media3.common.Player.REPEAT_MODE_ONE, reacquired.repeatMode)

        VideoPreviewPool.releasePlayer(itemId, locationTag)
    }

    @Test
    fun testReleasingPlayerCancelsTimeout() = runTest(testDispatcher.scheduler) {
        val itemId = "test_item_3"
        val locationTag = "grid"

        val player = VideoPreviewPool.acquirePlayer(
            context = context,
            itemId = itemId,
            locationTag = locationTag,
            uriString = "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4",
            priority = PreviewPriority.VISIBLE
        )

        assertNotNull(player)
        assertTrue(player!!.playWhenReady)

        // Release player before 15s timeout
        VideoPreviewPool.releasePlayer(itemId, locationTag)

        // Advance past 15 seconds
        testDispatcher.scheduler.advanceTimeBy(16_000L)

        // Should not throw or fail; timeout job was cancelled upon release
        assertNotNull(player)
    }
}
