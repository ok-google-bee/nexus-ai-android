package com.example

import com.example.ai.AgentSandboxEngine
import com.example.ai.RagAndWebEngine
import com.example.ai.RuleBasedEngine
import com.example.ai.TokenizerEngine
import com.example.ai.WavDsp
import com.example.data.model.ChatMessage
import com.example.data.model.ChatSession
import com.example.data.model.KnowledgeDocument
import com.example.data.model.KnowledgeSourceType
import com.example.data.model.MemoryEntry
import com.example.data.model.NexusProject
import com.example.data.model.ReliabilityTier
import com.example.sync.NexusSyncEngine
import com.example.ui.components.MathFormatter
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiEnginesUnitTest {
    @Test
    fun ruleBasedEngine_matchesKeywordsAndFallsBackCleanly() {
        val hi = RuleBasedEngine.evaluate("Hello bot!", emptyList())
        assertEquals("hello", hi.matchedKeyword)

        val unknown = RuleBasedEngine.evaluate("Explain quantum chromodynamics", emptyList())
        assertEquals(null, unknown.matchedKeyword)
    }

    @Test
    fun tokenizerEngine_splitsSubwordsAndEstimatesTokens() {
        val chips = TokenizerEngine.tokenizeForDisplay("Tokenization 2099!")
        assertTrue(chips.any { it.kind == "subword" })
        assertTrue(chips.any { it.kind == "number" && it.text == "2099" })
        assertTrue(TokenizerEngine.estimateTokens("Hello world") >= 3)
    }

    @Test
    fun ragRetriever_ranksRelevantDocumentFirst() {
        val docs = listOf(
            KnowledgeDocument(
                id = "1",
                title = "Baking Bread",
                content = "Mix flour, water, yeast, and salt to bake sourdough bread.",
                sourceType = KnowledgeSourceType.USER_NOTE.id,
                reliability = ReliabilityTier.USER_KNOWLEDGE.id
            ),
            KnowledgeDocument(
                id = "2",
                title = "Transformer Attention",
                content = "Self-attention computes scaled dot-product weights across query, key, and value vectors.",
                sourceType = KnowledgeSourceType.USER_NOTE.id,
                reliability = ReliabilityTier.USER_KNOWLEDGE.id
            )
        )
        val hits = RagAndWebEngine.retrieveKnowledgeChunks("How does self-attention work?", docs)
        assertTrue(hits.isNotEmpty())
        assertEquals("Transformer Attention", hits.first().docTitle)
    }

    @Test
    fun agentSandbox_evaluatesMathAndBoundedScriptsSafely() = runTest {
        val calc = AgentSandboxEngine.executeTool("calculator", "(125 * 48) + sqrt(144)", emptyList(), emptyList())
        assertTrue(calc.success)
        assertTrue(calc.output.contains("6012"))

        val script = AgentSandboxEngine.executeTool(
            "code_sandbox",
            "let sum = 0\nfor i in 1..10 { let sum = sum + i }\nprint(sum)",
            emptyList(),
            emptyList()
        )
        assertTrue(script.success)
        assertTrue(script.output.contains("55"))

        val overflow = AgentSandboxEngine.executeTool(
            "code_sandbox",
            "for i in 1..500 { print(i) }",
            emptyList(),
            emptyList()
        )
        assertFalse(overflow.success)
    }

    @Test
    fun syncEngine_blocksUnsafeEndpointsAndComputesDeterministicHashes() {
        assertFalse(NexusSyncEngine.validateSyncEndpoint("").valid)
        assertFalse(NexusSyncEngine.validateSyncEndpoint("http://sync.example.com").valid)
        assertFalse(NexusSyncEngine.validateSyncEndpoint("https://localhost:8443").valid)
        assertFalse(NexusSyncEngine.validateSyncEndpoint("https://127.0.0.1/api").valid)
        assertFalse(NexusSyncEngine.validateSyncEndpoint("https://10.0.0.1/api").valid)
        assertFalse(NexusSyncEngine.validateSyncEndpoint("https://172.16.5.2/api").valid)
        assertFalse(NexusSyncEngine.validateSyncEndpoint("https://192.168.1.50/api").valid)
        assertFalse(NexusSyncEngine.validateSyncEndpoint("https://169.254.169.254/latest").valid)
        assertFalse(NexusSyncEngine.validateSyncEndpoint("https://nexus.local/api").valid)
        val ok = NexusSyncEngine.validateSyncEndpoint("https://sync.nexus-ai.example/")
        assertTrue(ok.valid)
        assertEquals("https://sync.nexus-ai.example", ok.normalizedUrl)

        val hash1 = NexusSyncEngine.sha256Hex("nexus-ai-contract-v1")
        val hash2 = NexusSyncEngine.sha256Hex("nexus-ai-contract-v1")
        assertEquals(64, hash1.length)
        assertEquals(hash1, hash2)
        assertTrue(NexusSyncEngine.isoNowUtc().endsWith("Z"))
    }

    @Test
    fun wavDsp_writesHeaderAndAppliesTrimGainAndFade() {
        // 1 second of 16kHz PCM audio at constant amplitude 1000
        val samples = ShortArray(WavDsp.SAMPLE_RATE) { 1000 }
        val wav = WavDsp.samplesToWavBytes(samples, WavDsp.SAMPLE_RATE)
        assertEquals("RIFF", String(wav.copyOfRange(0, 4), Charsets.US_ASCII))
        assertEquals(1000L, WavDsp.estimateWavDurationMs(wav))

        val edited = WavDsp.trimAndProcessWav(
            wavBytes = wav,
            trimStartMs = 250L,
            trimEndMs = 750L,
            gainMultiplier = 2.0f,
            fadeInMs = 50L,
            fadeOutMs = 50L
        )
        assertEquals(500L, WavDsp.estimateWavDurationMs(edited))
        val editedSamples = WavDsp.pcmBytesToSamples(edited.copyOfRange(WavDsp.HEADER_BYTES, edited.size))
        assertEquals(0, editedSamples.first().toInt())
        assertEquals(2000, editedSamples[editedSamples.size / 2].toInt())
    }

    @Test
    fun mathFormatter_beautifiesLatexEquations() {
        val formatted = MathFormatter.formatLatex("\\frac{a}{b} + \\sum_{i=1}^{\\infty} \\alpha_i")
        assertTrue(formatted.contains("(a) / (b)"))
        assertTrue(formatted.contains("∑"))
        assertTrue(formatted.contains("∞"))
        assertTrue(formatted.contains("α"))
    }
}
