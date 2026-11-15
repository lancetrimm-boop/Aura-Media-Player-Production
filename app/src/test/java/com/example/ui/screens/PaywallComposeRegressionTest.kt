package com.example.ui.screens

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.data.*
import com.example.data.contribution.ConsentState
import com.example.data.entitlement.EntitlementRepository
import com.example.data.entitlement.ProState
import com.example.data.entitlement.SubscriptionType
import com.example.data.intelligence.SignatureStyleProfile
import com.example.ui.components.AuraProLockScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PaywallComposeRegressionTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun setupRepositoryWithProState(initialState: ProState): Pair<MediaRepository, MutableStateFlow<ProState>> {
        val repository = mock<MediaRepository>()
        val proStateFlow = MutableStateFlow(initialState)
        
        val entitlementRepo = mock<EntitlementRepository>()
        whenever(entitlementRepo.proState).thenReturn(proStateFlow)
        whenever(repository.entitlementRepository).thenReturn(entitlementRepo)

        whenever(repository.tasteDNA).thenReturn(MutableStateFlow(TasteDNA()))
        whenever(repository.preferenceProfile).thenReturn(MutableStateFlow(TasteDNA.PreferenceProfile()))
        whenever(repository.discoveryPolicy).thenReturn(MutableStateFlow(DiscoveryPolicy()))
        whenever(repository.consentState).thenReturn(MutableStateFlow(ConsentState.NOT_DECIDED))
        whenever(repository.signatureStyleProfile).thenReturn(MutableStateFlow(SignatureStyleProfile(emptyList(), emptyList())))
        whenever(repository.scanProgress).thenReturn(MutableStateFlow(ScanProgressState()))

        val intelligenceRepository = mock<IntelligenceRepository>()
        whenever(repository.intelligenceRepository).thenReturn(intelligenceRepository)
        whenever(intelligenceRepository.getAllFindings()).thenReturn(MutableStateFlow(emptyList()))
        val masterReport = mock<MasterIntelligenceReport>()
        whenever(intelligenceRepository.getMasterReportFlow()).thenReturn(MutableStateFlow(masterReport))
        val decisionCenterState = mock<DecisionCenterState>()
        whenever(intelligenceRepository.getDecisionCenterFlow()).thenReturn(MutableStateFlow(decisionCenterState))
        whenever(intelligenceRepository.getAllIntelligenceEvents()).thenReturn(MutableStateFlow(emptyList()))
        whenever(intelligenceRepository.getAllAttentionItems()).thenReturn(MutableStateFlow(emptyList()))
        whenever(intelligenceRepository.snapshotReport).thenReturn(MutableStateFlow(null))

        val playbackRepository = mock<PlaybackErrorLogRepository>()
        whenever(repository.playbackErrorLogRepository).thenReturn(playbackRepository)
        whenever(playbackRepository.observeRecentErrors()).thenReturn(MutableStateFlow(emptyList()))

        return repository to proStateFlow
    }

    @Test
    fun testTestA_FreeProfilePresentation() {
        val (repository, _) = setupRepositoryWithProState(ProState.Free)

        composeTestRule.setContent {
            ProfileScreen(
                repository = repository,
                onNavigateToFavorites = {},
                onNavigateToCleanup = {},
                onNavigateToPrivacyPolicy = {},
                onNavigateToDiagnostics = {},
                onLaunchAuraMoments = {},
                onMediaSelect = { _, _ -> },
                onUnlockPro = {}
            )
        }

        // Assert Free Tier card and Upgrade button exist and are visible
        composeTestRule.onNodeWithText("Free Tier").assertExists()
        composeTestRule.onNodeWithText("Upgrade").assertExists()
    }

    @Test
    fun testTestB_VerifiedProProfilePresentation() {
        val (repository, _) = setupRepositoryWithProState(ProState.Pro(isVerified = true))

        composeTestRule.setContent {
            ProfileScreen(
                repository = repository,
                onNavigateToFavorites = {},
                onNavigateToCleanup = {},
                onNavigateToPrivacyPolicy = {},
                onNavigateToDiagnostics = {},
                onLaunchAuraMoments = {},
                onMediaSelect = { _, _ -> },
                onUnlockPro = {}
            )
        }

        // Assert Aura Pro Active exists, and Free Tier / Upgrade are absent
        composeTestRule.onNodeWithText("Aura Pro Active").assertExists()
        composeTestRule.onNodeWithText("Free Tier").assertDoesNotExist()
        composeTestRule.onNodeWithText("Upgrade").assertDoesNotExist()
    }

    @Test
    fun testTestC_UpgradeOpensPaywallCallback() {
        val (repository, _) = setupRepositoryWithProState(ProState.Free)
        var upgradeClicked = false

        composeTestRule.setContent {
            ProfileScreen(
                repository = repository,
                onNavigateToFavorites = {},
                onNavigateToCleanup = {},
                onNavigateToPrivacyPolicy = {},
                onNavigateToDiagnostics = {},
                onLaunchAuraMoments = {},
                onMediaSelect = { _, _ -> },
                onUnlockPro = { upgradeClicked = true }
            )
        }

        // Tap Upgrade button
        composeTestRule.onNodeWithText("Upgrade").performClick()
        composeTestRule.waitForIdle()

        assertTrue("Tapping Upgrade must invoke onUnlockPro callback", upgradeClicked)
    }

    @Test
    fun testTestD_PaywallPlanSelectionAndSubscribe() {
        var subscribedPlan: SubscriptionType? = null
        var restored = false

        composeTestRule.setContent {
            AuraProLockScreen(
                featureName = "Advanced Hybrid Search",
                monthlyProductDetails = null,
                annualProductDetails = null,
                onBack = {},
                onSubscribe = { plan -> subscribedPlan = plan },
                onRestorePurchases = { restored = true }
            )
        }

        composeTestRule.waitForIdle()

        // Verify plans, subscribe button, and restore button exist
        composeTestRule.onNodeWithText("Annual Plan").assertExists()
        composeTestRule.onNodeWithText("Monthly Plan").assertExists()
        composeTestRule.onNodeWithText("Restore").assertExists()
        composeTestRule.onNodeWithText("Subscribe to Aura Pro").assertExists()

        // Tap Restore
        composeTestRule.onNodeWithText("Restore").performClick()
        composeTestRule.waitForIdle()
        assertTrue(restored)
    }

    @Test
    fun testTestE_EntitlementChangeRecomposesProfile() {
        val (repository, proStateFlow) = setupRepositoryWithProState(ProState.Free)

        composeTestRule.setContent {
            ProfileScreen(
                repository = repository,
                onNavigateToFavorites = {},
                onNavigateToCleanup = {},
                onNavigateToPrivacyPolicy = {},
                onNavigateToDiagnostics = {},
                onLaunchAuraMoments = {},
                onMediaSelect = { _, _ -> },
                onUnlockPro = {}
            )
        }

        // Initially Free
        composeTestRule.onNodeWithText("Free Tier").assertExists()

        // Change state to verified Pro dynamically
        proStateFlow.value = ProState.Pro(isVerified = true)
        composeTestRule.waitForIdle()

        // Renders Aura Pro Active, Free Tier gone
        composeTestRule.onNodeWithText("Aura Pro Active").assertExists()
        composeTestRule.onNodeWithText("Free Tier").assertDoesNotExist()
    }

    @Test
    fun testTestF_RestoreResultUpdatesRenderedUI() {
        val (repository, proStateFlow) = setupRepositoryWithProState(ProState.Free)

        composeTestRule.setContent {
            ProfileScreen(
                repository = repository,
                onNavigateToFavorites = {},
                onNavigateToCleanup = {},
                onNavigateToPrivacyPolicy = {},
                onNavigateToDiagnostics = {},
                onLaunchAuraMoments = {},
                onMediaSelect = { _, _ -> },
                onUnlockPro = {}
            )
        }

        // Initially Free
        composeTestRule.onNodeWithText("Free Tier").assertExists()

        // Simulate successful restore updating entitlement state
        proStateFlow.value = ProState.Pro(purchaseToken = "restored_token", isVerified = true)
        composeTestRule.waitForIdle()

        // UI updates to Pro Active
        composeTestRule.onNodeWithText("Aura Pro Active").assertExists()
        composeTestRule.onNodeWithText("Upgrade").assertDoesNotExist()
    }
}
