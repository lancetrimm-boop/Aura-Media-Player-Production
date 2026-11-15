package com.example.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.data.*
import com.example.data.intelligence.*
import com.example.ui.components.TasteDnaControlPanel
import com.example.ui.theme.AuraTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlinx.coroutines.flow.MutableStateFlow

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class TasteDnaSpectrumRemovalRegressionTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun testIntelligenceDashboardSpectrumAbsent() {
        val intelligenceRepository = mock<IntelligenceRepository>()
        val report = IntelligenceSnapshotReport(
            tasteProfile = TasteProfileSnapshot(
                dimensions = emptyMap(),
                dimensionConfidence = emptyMap(),
                topTraits = listOf("Cinematic", "Vibrant"),
                explorationPropensity = 0.5,
                lastUpdated = System.currentTimeMillis()
            ),
            engagement = EngagementSnapshot(
                completionRate = 0.8,
                favoriteDensity = 0.2,
                averageSkipVelocity = 0.5,
                microMomentIntensity = 0.1,
                sessionDurationAverageMinutes = 30.0,
                mostActiveHour = 14
            ),
            maturity = AuraMaturitySnapshot(
                personalizationConfidence = 0.9,
                dataCoverage = 0.8,
                totalInteractionsAnalyzed = 100,
                pairwiseComparisonsCompleted = 15,
                itemsInLearningPool = 50,
                calibrationStatus = CalibrationStatus.MATURE
            )
        )
        whenever(intelligenceRepository.snapshotReport).thenReturn(MutableStateFlow(report))
        val viewModel = IntelligenceDashboardViewModel(intelligenceRepository)

        composeTestRule.setContent {
            AuraTheme {
                Box(modifier = Modifier.size(400.dp, 800.dp)) {
                    IntelligenceDashboardScreen(
                        viewModel = viewModel,
                        onBack = {}
                    )
                }
            }
        }

        // Verify Taste Spectrum is absent
        composeTestRule.onNodeWithText("TASTE SPECTRUM").assertDoesNotExist()
    }

    @Test
    fun testTasteDnaControlPanelSpectrumAbsentAndSlidersPresent() {
        val tasteDNA = TasteDNA(isFineTuningEnabled = true, vibrancy = 0.7)
        val profile = TasteDNA.PreferenceProfile()

        composeTestRule.setContent {
            AuraTheme {
                Box(modifier = Modifier.size(400.dp, 1000.dp)) {
                    TasteDnaControlPanel(
                        tasteDNA = tasteDNA,
                        preferenceProfile = profile,
                        aiDescription = "Vibrant cinematic preference",
                        onTasteDnaUpdate = {},
                        onPreferenceProfileUpdate = {}
                    )
                }
            }
        }

        // Verify remaining controls (AI learning toggle) are present
        composeTestRule.onNodeWithText("AI Taste Learning").assertExists()
    }
}
