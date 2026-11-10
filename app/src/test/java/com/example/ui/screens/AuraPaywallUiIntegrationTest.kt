package com.example.ui.screens

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.data.entitlement.ProFeature
import com.example.ui.components.AuraProLockScreen
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AuraPaywallUiIntegrationTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `AuraProLockScreen renders feature name and handles actions`() {
        var dismissed = false

        composeTestRule.setContent {
            AuraProLockScreen(
                featureName = ProFeature.CLEANUP_AUTOMATION.displayName,
                onBack = { dismissed = true },
                onSubscribe = { }
            )
        }

        // Verify title and feature name are displayed
        composeTestRule.onNodeWithText("Aura Pro").assertExists()
        composeTestRule.onNodeWithText("Cleanup Automation").assertExists()

        // Test back / dismiss
        composeTestRule.onNodeWithContentDescription("Back").performClick()
        assertTrue(dismissed)
    }

    @Test
    fun `Compose UI test verifies FIFO queue behavior and sequential paywall presentation`() {
        var activeDeniedFeature by mutableStateOf<ProFeature?>(null)
        var denialQueue by mutableStateOf<List<ProFeature>>(emptyList())

        fun handleDenial(feature: ProFeature) {
            if (activeDeniedFeature == null) {
                activeDeniedFeature = feature
            } else if (activeDeniedFeature != feature && !denialQueue.contains(feature)) {
                denialQueue = denialQueue + feature
            }
        }

        composeTestRule.setContent {
            if (activeDeniedFeature != null) {
                AuraProLockScreen(
                    featureName = activeDeniedFeature!!.displayName,
                    onBack = {
                        if (denialQueue.isNotEmpty()) {
                            activeDeniedFeature = denialQueue.first()
                            denialQueue = denialQueue.drop(1)
                        } else {
                            activeDeniedFeature = null
                        }
                    }
                )
            }
        }

        // 1. Trigger first denial (Cleanup Automation)
        composeTestRule.runOnIdle {
            handleDenial(ProFeature.CLEANUP_AUTOMATION)
        }
        composeTestRule.onNodeWithText("Cleanup Automation").assertExists()

        // 2. Trigger second denial while first is open (Moments Export -> queued)
        composeTestRule.runOnIdle {
            handleDenial(ProFeature.MOMENTS_EXPORT)
        }
        // First is still shown
        composeTestRule.onNodeWithText("Cleanup Automation").assertExists()

        // 3. Dismiss first paywall -> should show second queued feature (Aura Moments Export)
        composeTestRule.onNodeWithContentDescription("Back").performClick()
        composeTestRule.onNodeWithText("Aura Moments Export").assertExists()

        // 4. Dismiss second paywall -> queue empty, closes paywall
        composeTestRule.onNodeWithContentDescription("Back").performClick()
        assertNull(activeDeniedFeature)
        assertTrue(denialQueue.isEmpty())
    }
}
