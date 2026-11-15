package com.example.ui.screens

import com.example.data.TasteDNA
import org.junit.Assert.*
import org.junit.Test

class OnboardingAndLearningTest {

    @Test
    fun testTasteDnaDefaultFineTuningEnabled() {
        val dna = TasteDNA()
        assertTrue("TasteDNA fine-tuning must be enabled by default for new instances", dna.isFineTuningEnabled)
    }

    @Test
    fun testTasteDnaExplicitFalsePreserved() {
        val customDna = TasteDNA(isFineTuningEnabled = false)
        assertFalse("Explicitly disabled fine-tuning must remain false", customDna.isFineTuningEnabled)
    }
}
