package com.example.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.data.cleanup.CleanupCategory
import com.example.data.cleanup.CleanupRecommendation
import com.example.data.cleanup.CleanupReason
import com.example.ui.theme.AuraTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CleanupIntelligenceDashboardTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun testIndexingBannerAppearsWhenIndexingIsTrue() {
        val viewModel = mock<CleanupIntelligenceViewModel>()
        val sampleRec = CleanupRecommendation(
            mediaId = "test_media_123",
            keepScore = 0.2f,
            confidenceScore = 0.9f,
            category = CleanupCategory.SPACE_HOGS,
            reasons = listOf(CleanupReason.LARGE_FILE_SIZE),
            storageSize = 1024L * 1024L * 500L,
            explanation = "Large file taking up space"
        )
        val uiState = CleanupIntelligenceUiState(
            isLoading = false,
            isLocked = false,
            isIndexing = true,
            indexingLabel = "Semantic Indexing: 5 / 10 processed",
            lowestScoreItems = listOf(sampleRec)
        )
        org.mockito.kotlin.whenever(viewModel.uiState).thenReturn(kotlinx.coroutines.flow.MutableStateFlow(uiState))

        composeTestRule.setContent {
            AuraTheme {
                Box(modifier = Modifier.size(400.dp, 1200.dp)) {
                    CleanupIntelligenceDashboardScreen(
                        viewModel = viewModel,
                        onBack = {},
                        onUnlockPro = {}
                    )
                }
            }
        }

        // Assert indexing banner title and label are visible
        composeTestRule.onNodeWithText("Smart Cleanup Indexing in Progress").assertExists()
        composeTestRule.onNodeWithText("Semantic Indexing: 5 / 10 processed").assertExists()

        // Assert available recommendations remain visible and accessible during indexing
        composeTestRule.onNode(hasScrollAction()).performScrollToNode(hasText("test_media_123"))
        composeTestRule.onNodeWithText("test_media_123").assertExists()
    }

    @Test
    fun testIndexingBannerAbsentWhenIndexingIsFalse() {
        val viewModel = mock<CleanupIntelligenceViewModel>()
        val sampleRec = CleanupRecommendation(
            mediaId = "test_media_123",
            keepScore = 0.2f,
            confidenceScore = 0.9f,
            category = CleanupCategory.SPACE_HOGS,
            reasons = listOf(CleanupReason.LARGE_FILE_SIZE),
            storageSize = 1024L * 1024L * 500L,
            explanation = "Large file taking up space"
        )
        val uiState = CleanupIntelligenceUiState(
            isLoading = false,
            isLocked = false,
            isIndexing = false,
            indexingLabel = "",
            lowestScoreItems = listOf(sampleRec)
        )
        org.mockito.kotlin.whenever(viewModel.uiState).thenReturn(kotlinx.coroutines.flow.MutableStateFlow(uiState))

        composeTestRule.setContent {
            AuraTheme {
                Box(modifier = Modifier.size(400.dp, 1200.dp)) {
                    CleanupIntelligenceDashboardScreen(
                        viewModel = viewModel,
                        onBack = {},
                        onUnlockPro = {}
                    )
                }
            }
        }

        // Assert indexing banner is absent
        composeTestRule.onNodeWithText("Smart Cleanup Indexing in Progress").assertDoesNotExist()

        // Assert normal completed dashboard presentation remains visible
        composeTestRule.onNode(hasScrollAction()).performScrollToNode(hasText("Lowest Keep Score Media"))
        composeTestRule.onNodeWithText("Lowest Keep Score Media").assertExists()
        composeTestRule.onNode(hasScrollAction()).performScrollToNode(hasText("test_media_123"))
        composeTestRule.onNodeWithText("test_media_123").assertExists()
    }
}
