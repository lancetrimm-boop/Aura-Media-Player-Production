package com.example.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.data.*
import com.example.ui.components.LibraryReadinessBar
import com.example.ui.theme.AuraTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class IndexingRetryTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun testLibraryReadinessBarExposesRetryWhenFailed() {
        var retryTriggered = false
        val readiness = VisualIndexReadiness(
            state = VisualIndexState.RED_INCOMPLETE,
            totalEligible = 10,
            verifiedVisualCount = 8,
            pendingCount = 2,
            processingCount = 0,
            failedCount = 2,
            label = "Visual Index Incomplete (2 Failed) — Tap to Retry",
            isModelReady = true
        )

        composeTestRule.setContent {
            AuraTheme {
                LibraryReadinessBar(
                    mediaItems = emptyList(),
                    scanProgress = ScanProgressState(),
                    readiness = readiness,
                    onRetryIndexing = { retryTriggered = true },
                    isRetrying = false
                )
            }
        }

        // Verify "Retry Indexing" action is visible
        composeTestRule.onNodeWithText("Retry Indexing").assertExists().performClick()
        assertTrue(retryTriggered)
    }

    @Test
    fun testLibraryReadinessBarAbsentRetryWhenHealthy() {
        val readiness = VisualIndexReadiness(
            state = VisualIndexState.GREEN_READY,
            totalEligible = 10,
            verifiedVisualCount = 10,
            pendingCount = 0,
            processingCount = 0,
            failedCount = 0,
            label = "Visual Index Ready (100%)",
            isModelReady = true
        )

        composeTestRule.setContent {
            AuraTheme {
                LibraryReadinessBar(
                    mediaItems = emptyList(),
                    scanProgress = ScanProgressState(),
                    readiness = readiness,
                    onRetryIndexing = {},
                    isRetrying = false
                )
            }
        }

        // Verify "Retry Indexing" action is absent when healthy
        composeTestRule.onNodeWithText("Retry Indexing").assertDoesNotExist()
    }

    @Test
    fun testCleanupDashboardExposesRetryWhenFailed() {
        val viewModel = mock<CleanupIntelligenceViewModel>()
        val uiState = CleanupIntelligenceUiState(
            isLoading = false,
            isLocked = false,
            isIndexing = true,
            failedCount = 2,
            readinessState = VisualIndexState.RED_INCOMPLETE,
            indexingLabel = "Visual Index Incomplete (2 Failed) — Tap to Retry"
        )
        whenever(viewModel.uiState).thenReturn(MutableStateFlow(uiState))

        composeTestRule.setContent {
            AuraTheme {
                Box(modifier = Modifier.size(400.dp, 800.dp)) {
                    CleanupIntelligenceDashboardScreen(
                        viewModel = viewModel,
                        onBack = {},
                        onUnlockPro = {}
                    )
                }
            }
        }

        // Verify "Retry Indexing" button appears in Cleanup Dashboard
        composeTestRule.onNodeWithText("Retry Indexing").assertExists().performClick()
        verify(viewModel).retryIndexing()
    }

    @Test
    fun testViewModelRetryInvocationAndDuplicatePrevention() = runTest(testDispatcher.scheduler) {
        val repository = mock<MediaRepository>()
        val entitlementRepository = mock<com.example.data.entitlement.EntitlementRepository>()
        whenever(repository.databaseState).thenReturn(MutableStateFlow(DatabaseState.READY))
        whenever(repository.mediaItems).thenReturn(MutableStateFlow(emptyList()))
        whenever(entitlementRepository.proState).thenReturn(MutableStateFlow(com.example.data.entitlement.ProState.Pro()))
        whenever(repository.observeVisualIndexReadiness()).thenReturn(MutableStateFlow(VisualIndexReadiness(VisualIndexState.RED_INCOMPLETE, 10, 8, 2, 0, 2, "Incomplete", true)))

        val viewModel = CleanupIntelligenceViewModel(repository, entitlementRepository, testDispatcher)
        advanceUntilIdle()

        // 1. Initial call to retryIndexing
        viewModel.retryIndexing()
        // Calling retryIndexing again while in progress
        viewModel.retryIndexing()

        advanceUntilIdle()

        // Verify repository.retryFailedEnrichment() was invoked exactly once (duplicate call ignored)
        verify(repository, times(1)).retryFailedEnrichment()
        assertFalse("isRetryingIndex must reset to false after completion", viewModel.uiState.value.isRetryingIndex)
    }

    @Test
    fun testViewModelRetryErrorRecovery() = runTest(testDispatcher.scheduler) {
        val repository = mock<MediaRepository>()
        val entitlementRepository = mock<com.example.data.entitlement.EntitlementRepository>()
        whenever(repository.databaseState).thenReturn(MutableStateFlow(DatabaseState.READY))
        whenever(repository.mediaItems).thenReturn(MutableStateFlow(emptyList()))
        whenever(entitlementRepository.proState).thenReturn(MutableStateFlow(com.example.data.entitlement.ProState.Pro()))
        whenever(repository.observeVisualIndexReadiness()).thenReturn(MutableStateFlow(VisualIndexReadiness(VisualIndexState.RED_INCOMPLETE, 10, 8, 2, 0, 2, "Incomplete", true)))
        whenever(repository.retryFailedEnrichment()).thenThrow(RuntimeException("Database lock timeout"))

        val viewModel = CleanupIntelligenceViewModel(repository, entitlementRepository, testDispatcher)
        advanceUntilIdle()

        viewModel.retryIndexing()
        advanceUntilIdle()

        // Verify isRetryingIndex recovered to false despite exception
        assertFalse("isRetryingIndex must recover to false even if exception occurs", viewModel.uiState.value.isRetryingIndex)
    }

    @Test
    fun testReadinessStateReportsRedIncompleteOnFailures() {
        val failedReadiness = VisualIndexReadiness(
            state = VisualIndexState.RED_INCOMPLETE,
            totalEligible = 10,
            verifiedVisualCount = 7,
            pendingCount = 3,
            processingCount = 0,
            failedCount = 3,
            label = "Visual Index Incomplete (3 Failed) — Tap to Retry",
            isModelReady = true
        )

        assertEquals(VisualIndexState.RED_INCOMPLETE, failedReadiness.state)
        assertEquals(3, failedReadiness.failedCount)
        assertTrue(failedReadiness.label.contains("Incomplete"))
    }
}
