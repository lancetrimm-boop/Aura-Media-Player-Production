package com.example.data.semantic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MultimodalRerankerTest {

    @Test
    fun testRerank_BoostsAlignedCandidates() {
        val candidate1 = HybridCandidate(
            mediaId = "m1",
            rrfScore = 1.0,
            channelRanks = mapOf(
                SearchChannel.SEMANTIC_CONTENT to 1,
                SearchChannel.SEMANTIC_VISUAL to 1
            ),
            channelScores = mapOf(
                SearchChannel.SEMANTIC_CONTENT to 0.9f,
                SearchChannel.SEMANTIC_VISUAL to 0.9f
            )
        )
        
        val candidate2 = HybridCandidate(
            mediaId = "m2",
            rrfScore = 1.05,
            channelRanks = mapOf(SearchChannel.SEMANTIC_CONTENT to 1),
            channelScores = mapOf(SearchChannel.SEMANTIC_CONTENT to 0.95f)
        )

        val reranker = VideoIntelligenceReranker()
        val result = reranker.rerank(listOf(candidate1, candidate2))
        
        // m1 should now have score 1.0 * 1.15 = 1.15, which outranks m2 (1.05)
        assertEquals("m1", result[0].mediaId)
        assertTrue(result[0].matchExplanation.contains("Aligned Multi-Modal Boost"))
    }

    @Test
    fun testLexicalProtection_TextMode() {
        val candidate = HybridCandidate(
            mediaId = "m_lex",
            rrfScore = 1.0,
            channelRanks = mapOf(SearchChannel.KEYWORD to 1),
            channelScores = mapOf(SearchChannel.KEYWORD to 1.0f),
            isAuthoritativeLexical = true,
            selectedMode = SelectedSearchMode.TEXT
        )
        val reranker = VideoIntelligenceReranker()
        val result = reranker.rerank(listOf(candidate))
        assertEquals(5.0, result[0].rrfScore, 1e-4)
    }

    @Test
    fun testVisualMode_SuppressesLexicalBoost() {
        val candidate = HybridCandidate(
            mediaId = "m_vis",
            rrfScore = 1.0,
            channelRanks = mapOf(SearchChannel.KEYWORD to 1),
            channelScores = mapOf(SearchChannel.KEYWORD to 1.0f),
            isAuthoritativeLexical = true,
            selectedMode = SelectedSearchMode.VISUAL
        )
        val reranker = VideoIntelligenceReranker()
        val result = reranker.rerank(listOf(candidate))
        // Boost is suppressed in Visual mode, so score remains 1.0 (unboosted)
        assertEquals(1.0, result[0].rrfScore, 1e-4)
    }
}
