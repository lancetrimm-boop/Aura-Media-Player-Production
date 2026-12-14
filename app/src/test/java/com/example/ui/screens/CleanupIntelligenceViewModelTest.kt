package com.example.ui.screens

import com.example.data.MediaItem
import com.example.data.MediaRepository
import com.example.data.entitlement.EntitlementRepository
import com.example.data.entitlement.ProFeature
import com.example.data.cleanup.CleanupCategory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@OptIn(ExperimentalCoroutinesApi::class)
class CleanupIntelligenceViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var repository: MediaRepository
    private lateinit var entitlementRepository: EntitlementRepository
    private lateinit var viewModel: CleanupIntelligenceViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        repository = MediaRepository(testDispatcher)
        entitlementRepository = mock()
        
        // Default to Pro so existing tests pass
        whenever(entitlementRepository.isFeatureAvailable(ProFeature.CLEANUP_AUTOMATION)).thenReturn(true)
        whenever(entitlementRepository.proState).thenReturn(MutableStateFlow(com.example.data.entitlement.ProState.Pro()))
        
        // Mock media items
        val items = listOf(
            MediaItem(id = "1", title = "Protected", mediaType = "PHOTO", isFavorite = true, sizeBytes = 1000L),
            MediaItem(id = "2", title = "LowRated", mediaType = "PHOTO", rating = 1.0f, exposureCount = 50, viewCount = 1, sizeBytes = 5000L),
            MediaItem(id = "3", title = "SpaceHog", mediaType = "VIDEO", sizeBytes = 600 * 1024 * 1024L, viewCount = 0)
        )
        repository.setMediaItemsForTesting(items)
        
        viewModel = CleanupIntelligenceViewModel(repository, entitlementRepository, testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun testViewModel_InitialLoad_GeneratesStats() = runTest {
        testDispatcher.scheduler.advanceUntilIdle()
        
        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertFalse(state.isLocked)
        assertTrue(state.totalRecommendations > 0)
        assertEquals(1, state.forgottenCount)
        assertEquals(5000L + 600 * 1024 * 1024L, state.potentialStorageRecovery)
        assertEquals(AnalysisStatus.COMPLETE_WITH_CANDIDATES, state.analysisStatus)
    }

    @Test
    fun testViewModel_NonPro_LockedState() = runTest {
        whenever(entitlementRepository.isFeatureAvailable(ProFeature.CLEANUP_AUTOMATION)).thenReturn(false)
        whenever(entitlementRepository.proState).thenReturn(MutableStateFlow(com.example.data.entitlement.ProState.Free))
        
        viewModel.refreshAnalysis()
        testDispatcher.scheduler.advanceUntilIdle()
        
        val state = viewModel.uiState.value
        assertTrue(state.isLocked)
        assertFalse(state.isLoading)
        assertEquals(AnalysisStatus.INCOMPLETE, state.analysisStatus)
    }

    @Test
    fun testViewModel_SortByImpact_ReordersItems() = runTest {
        testDispatcher.scheduler.advanceUntilIdle()
        
        viewModel.updateSort(CleanupSort.LARGEST_STORAGE_IMPACT)
        testDispatcher.scheduler.advanceUntilIdle()
        
        val state = viewModel.uiState.value
        assertEquals("3", state.lowestScoreItems[0].mediaId) // Space hog has largest impact
    }

    @Test
    fun testViewModel_HighValueProtection_ExcludesFromCleanup() = runTest {
        testDispatcher.scheduler.advanceUntilIdle()
        
        val state = viewModel.uiState.value
        assertTrue(state.highestScoreItems.any { it.id == "1" })
        assertFalse(state.lowestScoreItems.any { it.mediaId == "1" })
    }

    @Test
    fun testViewModel_AnalysisCompleteNoCandidates() = runTest {
        repository.setMediaItemsForTesting(emptyList())
        viewModel.refreshAnalysis()
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(AnalysisStatus.COMPLETE_NO_CANDIDATES, state.analysisStatus)
        assertFalse(state.isLoading)
    }

    @Test
    fun testViewModel_AnalysisException_SetsFailedState() = runTest {
        val mockRepo = mock<MediaRepository>()
        whenever(mockRepo.databaseState).thenReturn(MutableStateFlow(com.example.data.DatabaseState.READY))
        whenever(mockRepo.mediaItems).thenReturn(MutableStateFlow(listOf(MediaItem(id = "1", title = "Test", mediaType = "PHOTO"))))
        whenever(mockRepo.observeVisualIndexReadiness()).thenReturn(kotlinx.coroutines.flow.flowOf(com.example.data.VisualIndexReadiness(
            state = com.example.data.VisualIndexState.GREEN_READY, totalEligible = 1, verifiedVisualCount = 1, pendingCount = 0, processingCount = 0, failedCount = 0, label = "", isModelReady = true, isInitialScanComplete = true
        )))
        whenever(mockRepo.getSkipCounts(any())).thenThrow(RuntimeException("Simulated Analysis Error"))

        val vm = CleanupIntelligenceViewModel(mockRepo, entitlementRepository, testDispatcher)
        vm.refreshAnalysis()
        testDispatcher.scheduler.advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.isLoading)
        assertEquals(AnalysisStatus.FAILED, state.analysisStatus)
    }
}
