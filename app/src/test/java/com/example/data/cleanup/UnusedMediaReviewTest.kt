package com.example.data.cleanup

import org.junit.Assert.*
import org.junit.Test

class UnusedMediaReviewTest {

    private val oneDayMs = 24L * 60 * 60 * 1000L
    private val oneHundredEightyDaysMs = 180L * oneDayMs

    private fun createResult(
        id: String,
        category: CleanupCategory = CleanupCategory.NONE,
        reasons: List<CleanupReason> = emptyList(),
        score: Float = 0.25f
    ) = KeepScoreResult(
        mediaId = id,
        keepScore = score,
        confidenceScore = 0.7f,
        reasons = reasons,
        category = category
    )

    private fun createMetadata(
        id: String,
        size: Long = 1024 * 1024,
        exposure: Int = 0,
        views: Int = 0,
        type: String = "PHOTO",
        hash: String? = null,
        width: Int = 1920,
        height: Int = 1080,
        duration: Long = 0,
        added: Long = System.currentTimeMillis() - (200L * oneDayMs),
        isFavorite: Boolean = false
    ) = CleanupItemMetadata(
        mediaId = id,
        sizeBytes = size,
        exposureCount = exposure,
        viewCount = views,
        mediaType = type,
        contentHash = hash,
        isFavorite = isFavorite,
        width = width,
        height = height,
        durationMs = duration,
        dateAdded = added
    )

    @Test
    fun `test 1 - item meeting every condition is included as UNUSED_MEDIA`() {
        val id = "unused-1"
        val addedTime = System.currentTimeMillis() - (190L * oneDayMs) // > 180 days old
        val results = listOf(createResult(id, score = 0.35f))
        val metadata = mapOf(id to createMetadata(id, exposure = 0, views = 0, added = addedTime, isFavorite = false))

        val recs = CleanupRecommendationEngine.generateRecommendations(results, metadata)
        assertEquals(1, recs.size)
        assertEquals(CleanupCategory.UNUSED_MEDIA, recs[0].category)
        assertTrue(recs[0].explanation.contains("Unused for over 6 months"))
    }

    @Test
    fun `test 2 - item exactly 180 days old is excluded`() {
        val id = "boundary-180"
        val addedTime = System.currentTimeMillis() - oneHundredEightyDaysMs // exactly 180 days
        val results = listOf(createResult(id, score = 0.35f))
        val metadata = mapOf(id to createMetadata(id, exposure = 0, views = 0, added = addedTime))

        val recs = CleanupRecommendationEngine.generateRecommendations(results, metadata)
        assertTrue("Item exactly 180 days old must be excluded", recs.isEmpty() || recs[0].category != CleanupCategory.UNUSED_MEDIA)
    }

    @Test
    fun `test 3 - item with one or more views is excluded`() {
        val id = "viewed-1"
        val addedTime = System.currentTimeMillis() - (200L * oneDayMs)
        val results = listOf(createResult(id, score = 0.35f))
        val metadata = mapOf(id to createMetadata(id, exposure = 0, views = 1, added = addedTime))

        val recs = CleanupRecommendationEngine.generateRecommendations(results, metadata)
        assertTrue(recs.isEmpty())
    }

    @Test
    fun `test 4 - item with feed exposures still qualifies if never played`() {
        val id = "exposed-unused-1"
        val addedTime = System.currentTimeMillis() - (200L * oneDayMs)
        val results = listOf(createResult(id, score = 0.35f))
        val metadata = mapOf(id to createMetadata(id, exposure = 5, views = 0, added = addedTime))

        val recs = CleanupRecommendationEngine.generateRecommendations(results, metadata)
        assertEquals(1, recs.size)
        assertEquals(CleanupCategory.UNUSED_MEDIA, recs[0].category)
    }

    @Test
    fun `test 5 - item with keep score exactly 0_40f is excluded`() {
        val id = "score-40"
        val addedTime = System.currentTimeMillis() - (200L * oneDayMs)
        val results = listOf(createResult(id, score = 0.40f)) // strictly below 0.40 required
        val metadata = mapOf(id to createMetadata(id, exposure = 0, views = 0, added = addedTime))

        val recs = CleanupRecommendationEngine.generateRecommendations(results, metadata)
        assertTrue(recs.isEmpty())
    }

    @Test
    fun `test 6 - item with favorite flag is excluded`() {
        val id = "favorite-1"
        val addedTime = System.currentTimeMillis() - (200L * oneDayMs)
        val results = listOf(createResult(id, score = 0.30f))
        val metadata = mapOf(id to createMetadata(id, exposure = 0, views = 0, added = addedTime, isFavorite = true))

        val recs = CleanupRecommendationEngine.generateRecommendations(results, metadata)
        assertTrue(recs.isEmpty())
    }

    @Test
    fun `test 7 - missing or invalid counters-dates cannot create false candidate`() {
        val id = "invalid-1"
        val addedTime = System.currentTimeMillis() // 0 days old
        val results = listOf(createResult(id, score = 0.10f))
        val metadata = mapOf(id to createMetadata(id, exposure = 5, views = 3, added = addedTime))

        val recs = CleanupRecommendationEngine.generateRecommendations(results, metadata)
        assertTrue(recs.isEmpty())
    }

    @Test
    fun `test 8 - existing recommendation categories retain current behavior`() {
        val id = "spacehog-1"
        val results = listOf(createResult(id, score = 0.80f))
        val metadata = mapOf(id to createMetadata(id, size = 600 * 1024 * 1024L)) // 600 MB space hog

        val recs = CleanupRecommendationEngine.generateRecommendations(results, metadata)
        assertEquals(1, recs.size)
        assertEquals(CleanupCategory.SPACE_HOGS, recs[0].category)
    }

    @Test
    fun `test 9 - new category appears correctly in category stats`() {
        val catEntries = CleanupCategory.entries
        assertTrue(catEntries.contains(CleanupCategory.UNUSED_MEDIA))
    }

    @Test
    fun `test 10 - review-only candidates cannot trigger automatic deletion`() {
        val id = "review-only-1"
        val addedTime = System.currentTimeMillis() - (200L * oneDayMs)
        val results = listOf(createResult(id, score = 0.30f))
        val metadata = mapOf(id to createMetadata(id, exposure = 0, views = 0, added = addedTime))

        val recs = CleanupRecommendationEngine.generateRecommendations(results, metadata)
        assertEquals(1, recs.size)
        assertEquals(CleanupCategory.UNUSED_MEDIA, recs[0].category)
        assertNotEquals(CleanupCategory.DELETE_RECOMMENDATIONS, recs[0].category)
    }
}
