package com.example.data

import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SeeSimilarBackNavigationTest {

    private lateinit var repository: MediaRepository
    private val itemSource = MediaItem(id = "source_1", title = "Source Media", mediaType = "VIDEO", compatibilityStatus = CompatibilityStatus.PLAYABLE)
    private val itemSimilar1 = MediaItem(id = "similar_1", title = "Similar 1", mediaType = "VIDEO", compatibilityStatus = CompatibilityStatus.PLAYABLE)
    private val itemSimilar2 = MediaItem(id = "similar_2", title = "Similar 2", mediaType = "VIDEO", compatibilityStatus = CompatibilityStatus.PLAYABLE)

    @Before
    fun setUp() {
        repository = MediaRepository.getInstance(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        repository.setMediaItemsForTesting(listOf(itemSource, itemSimilar1, itemSimilar2))
        repository.clearPlaylist()
    }

    @Test
    fun testOrdinaryPlaylistClearsOnBack() {
        repository.setPlaylist(listOf(itemSource), initialIndex = 0, sourceTitle = "Library")
        assertTrue(repository.isPlayerActive.value)

        val popped = repository.popPlaylistOrClear()
        assertFalse(popped)
        assertFalse(repository.isPlayerActive.value)
        assertNull(repository.activePlaylist.value)
    }

    @Test
    fun testSeeSimilarRestoresSourceContextOnBack() {
        // 1. Open source item in detail
        repository.setPlaylist(listOf(itemSource), initialIndex = 0, sourceTitle = "Library")
        assertEquals("source_1", repository.activePlaylist.value?.currentItem?.id)

        // 2. Open See Similar
        val queue = listOf(itemSource, itemSimilar1)
        repository.setPlaylist(queue, initialIndex = 0, sourceTitle = "See Similar — Source Media", isFinite = true)
        assertEquals("See Similar — Source Media", repository.activePlaylist.value?.sourceTitle)

        // 3. Back restores source playlist
        val popped = repository.popPlaylistOrClear()
        assertTrue("Back should restore source playlist", popped)
        assertTrue(repository.isPlayerActive.value)
        assertEquals("Library", repository.activePlaylist.value?.sourceTitle)
        assertEquals("source_1", repository.activePlaylist.value?.currentItem?.id)
    }

    @Test
    fun testRepeatedSeeSimilarUnwindsSafely() {
        repository.setPlaylist(listOf(itemSource), initialIndex = 0, sourceTitle = "Library")

        // First See Similar
        repository.setPlaylist(listOf(itemSource, itemSimilar1), initialIndex = 0, sourceTitle = "See Similar 1", isFinite = true)

        // Second See Similar
        repository.setPlaylist(listOf(itemSimilar1, itemSimilar2), initialIndex = 0, sourceTitle = "See Similar 2", isFinite = true)

        // Pop 1 -> Returns to See Similar 1
        assertTrue(repository.popPlaylistOrClear())
        assertEquals("See Similar 1", repository.activePlaylist.value?.sourceTitle)

        // Pop 2 -> Returns to Library
        assertTrue(repository.popPlaylistOrClear())
        assertEquals("Library", repository.activePlaylist.value?.sourceTitle)

        // Pop 3 -> Returns to Grid (false)
        assertFalse(repository.popPlaylistOrClear())
        assertFalse(repository.isPlayerActive.value)
    }

    @Test
    fun testMissingSourceItemFallsBackToLibrarySafely() {
        repository.setPlaylist(listOf(itemSource), initialIndex = 0, sourceTitle = "Library")
        repository.setPlaylist(listOf(itemSource, itemSimilar1), initialIndex = 0, sourceTitle = "See Similar — Source Media", isFinite = true)

        // Delete source item while viewing See Similar
        val deletedSource = itemSource.copy(isDeleted = true, compatibilityStatus = CompatibilityStatus.DELETED)
        repository.setMediaItemsForTesting(listOf(deletedSource, itemSimilar1, itemSimilar2))

        // Back should detect source item unavailable and fall back safely to library (false)
        val popped = repository.popPlaylistOrClear()
        assertFalse("Unavailable source item should safely fall back to library clear", popped)
        assertFalse(repository.isPlayerActive.value)
    }

    @Test
    fun testSeeSimilarPlaylistStructureAndDeduplication() {
        val similarCandidates = listOf(itemSimilar1, itemSimilar2)
        
        // Construct See Similar queue (replicating MainActivity playlist logic: listOf(targetItem) + candidates)
        val filteredCandidates = similarCandidates.filter { it.id != itemSource.id }
        val queue = listOf(itemSource) + filteredCandidates
        
        repository.setPlaylist(items = queue, initialIndex = 0, sourceTitle = "See Similar — ${itemSource.title}", isFinite = true)
        val active = repository.activePlaylist.value
        
        assertNotNull(active)
        assertEquals(0, active!!.currentIndex)
        assertEquals("source_1", active.currentItem?.id)
        
        // Verify reference item occurs exactly once
        val sourceCount = active.items.count { it.id == itemSource.id }
        assertEquals(1, sourceCount)
        
        // Verify candidate order preserved
        assertEquals(3, active.items.size)
        assertEquals(itemSource, active.items[0])
        assertEquals(itemSimilar1, active.items[1])
        assertEquals(itemSimilar2, active.items[2])

        // Verify empty candidate list creates playlist with reference item alone
        val emptyQueue = listOf(itemSource) + emptyList<MediaItem>()
        repository.setPlaylist(items = emptyQueue, initialIndex = 0, sourceTitle = "See Similar — ${itemSource.title}", isFinite = true)
        val emptyActive = repository.activePlaylist.value
        assertNotNull(emptyActive)
        assertEquals(1, emptyActive!!.items.size)
        assertEquals(itemSource, emptyActive.items[0])
    }
}
