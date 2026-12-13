package com.example

import com.example.ai.AgentSandboxEngine
import com.example.ai.BenchmarkEngine
import com.example.ai.OfflineSearchEngine
import com.example.ai.OfflineSearchKind
import com.example.ai.RagAndWebEngine
import com.example.ai.WavDsp
import com.example.android.NexusCrashHandler
import com.example.data.model.BenchmarkRun
import com.example.data.model.ChatMessage
import com.example.data.model.ChatSession
import com.example.data.model.KnowledgeDocument
import com.example.data.model.KnowledgeSourceType
import com.example.data.model.MemoryCategory
import com.example.data.model.MemoryEntry
import com.example.data.model.NexusMediaItem
import com.example.data.model.NexusProject
import com.example.data.model.ReliabilityTier
import com.example.sync.NexusSyncEngine
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.sin

class NexusStage45UnitTest {

    @Test
    fun agentSandbox_handlesQuotesMathFunctionsInfinityAndLocalPlanning() = runTest {
        // 1. Single-quote crash regression guard: let s = "
        val unterminated = AgentSandboxEngine.executeTool(
            "code_sandbox",
            "let s = \"",
            emptyList(),
            emptyList()
        )
        assertFalse(unterminated.success)

        // 2. String length + plus inside string literal
        val strScript = AgentSandboxEngine.executeTool(
            "code_sandbox",
            "let msg = \"2+2=4\"\nprint(msg)\nprint(len(\"nexus\"))",
            emptyList(),
            emptyList()
        )
        assertTrue(strScript.success)
        assertTrue(strScript.output.contains("2+2=4"))
        assertTrue(strScript.output.contains("5"))

        // 3. min/max/clamp math functions & division-by-zero rejection
        val clamped = AgentSandboxEngine.executeTool(
            "calculator",
            "clamp(min(42, 99), 0, 10) + max(3, 7)",
            emptyList(),
            emptyList()
        )
        assertTrue(clamped.success)
        assertTrue(clamped.output.contains("17"))

        val divZero = AgentSandboxEngine.executeTool("calculator", "10 / 0", emptyList(), emptyList())
        assertFalse(divZero.success)

        // 4. Local offline agent planner chooses appropriate tools
        val steps = AgentSandboxEngine.planLocallyForGoal("Calculate (25 * 4) and search my notes on transformers")
        assertTrue(steps.any { it.toolName == "calculator" })
        assertTrue(steps.any { it.toolName == "knowledge_search" })
    }

    @Test
    fun ragAndOfflineAuditors_workDeterministicallyOffline() {
        val docs = listOf(
            KnowledgeDocument(
                id = "d1",
                title = "Offline Architecture Guide",
                content = "NEXUS uses BM25 and TF-IDF ranking over local Firestore caches and chunked knowledge documents.",
                sourceType = KnowledgeSourceType.USER_NOTE.id,
                reliability = ReliabilityTier.USER_KNOWLEDGE.id
            ),
            KnowledgeDocument(
                id = "d2",
                title = "Audio Signal Notes",
                content = "PCM WAV recording operates at 16000 Hz mono with normalize and silence trimming.",
                sourceType = KnowledgeSourceType.USER_NOTE.id,
                reliability = ReliabilityTier.USER_KNOWLEDGE.id
            )
        )
        val hits1 = RagAndWebEngine.retrieveKnowledgeChunks("BM25 Firestore ranking", docs, topK = 2)
        val hits2 = RagAndWebEngine.retrieveKnowledgeChunks("BM25 Firestore ranking", docs, topK = 2)
        assertEquals(hits1.first().docId, hits2.first().docId)
        assertEquals("d1", hits1.first().docId)

        // Usage-weighted & category-weighted memories
        val memories = listOf(
            MemoryEntry(id = "m1", content = "Always answer concisely.", category = MemoryCategory.INSTRUCTION.id, approved = true, usageCount = 5),
            MemoryEntry(id = "m2", content = "User dislikes noisy alerts.", category = MemoryCategory.PREFERENCE.id, approved = false, usageCount = 10)
        )
        val relevant = RagAndWebEngine.retrieveRelevantMemories("concisely", memories)
        assertEquals(1, relevant.size)
        assertEquals("m1", relevant.first().id)

        // Extractive summarizer
        val msgs = listOf(
            ChatMessage(id = "c1", role = "user", text = "Explain how offline RAG retrieval works on Android."),
            ChatMessage(id = "c2", role = "assistant", text = "Offline RAG splits user documents into chunks and scores them locally with BM25 and TF-IDF.")
        )
        val summary = RagAndWebEngine.summarizeLocallyExtractive("", msgs, maxBullets = 2)
        assertTrue(summary.contains("RAG"))

        // Offline lexical hallucination auditor
        val futureHallucination = RagAndWebEngine.auditGroundingLocally(
            question = "Who won the 2099 World Cup?",
            modelAnswer = "Atlantis defeated Mars 3-1 in the 2099 final.",
            evidenceText = ""
        )
        assertEquals("LIKELY_HALLUCINATION", futureHallucination.verdict)

        val groundedAudit = RagAndWebEngine.auditGroundingLocally(
            question = "What sample rate does NEXUS WAV use?",
            modelAnswer = "NEXUS records mono PCM WAV audio at 16000 Hz.",
            evidenceText = "PCM WAV recording operates at 16000 Hz mono with normalize and silence trimming."
        )
        assertEquals("GROUNDED", groundedAudit.verdict)
    }

    @Test
    fun wavDsp_computesStatsWaveformNormalizeTrimAndReverse() {
        // 0.2s silence + 0.4s sine wave at ~0.25 amplitude + 0.2s silence
        val sr = WavDsp.SAMPLE_RATE
        val silence = ShortArray((sr * 0.2).toInt()) { 0 }
        val tone = ShortArray((sr * 0.4).toInt()) { i ->
            (sin(2.0 * PI * 440.0 * i / sr) * 8000.0).toInt().toShort()
        }
        val combined = silence + tone + silence
        val wav = WavDsp.samplesToWavBytes(combined, sr)

        val stats = WavDsp.analyzeWavStats(wav)
        assertEquals(sr, stats.sampleRateHz)
        assertTrue(stats.peakAmplitude in 0.20f..0.30f)
        assertTrue(stats.rmsDbfs < 0f && stats.rmsDbfs > -40f)
        assertEquals(0, stats.clippedSamples)

        val bars = WavDsp.computeWaveformBars(wav, barCount = 24)
        assertEquals(24, bars.size)
        assertTrue(bars.first() <= 0.1f)
        assertTrue(bars[12] > 0.2f)

        val normalized = WavDsp.normalizeWav(wav, targetPeak = 0.9f)
        val normStats = WavDsp.analyzeWavStats(normalized)
        assertTrue(normStats.peakAmplitude in 0.85f..0.95f)

        val trimmed = WavDsp.trimSilence(wav, threshold = 0.05f)
        assertTrue(WavDsp.estimateWavDurationMs(trimmed) < WavDsp.estimateWavDurationMs(wav))

        // Asymmetric ramp to verify reverse flips sample order
        val ramp = ShortArray(400) { idx -> (idx * 20).toShort() }
        val reversed = WavDsp.reverseWav(WavDsp.samplesToWavBytes(ramp, sr))
        val revSamples = WavDsp.pcmBytesToSamples(reversed.copyOfRange(WavDsp.HEADER_BYTES, reversed.size))
        assertTrue(revSamples.first() > revSamples.last())
    }

    @Test
    fun offlineSearchEngine_ranksAcrossAllCachedEntities() {
        val hits = OfflineSearchEngine.searchAll(
            query = "quantum",
            sessions = listOf(ChatSession(id = "s1", title = "Quantum Computing Notes", summary = "Qubits and gates")),
            activeMessages = listOf(ChatMessage(id = "m1", role = "assistant", text = "Quantum entanglement connects two qubits.")),
            memories = listOf(MemoryEntry(id = "mem1", content = "User studies quantum cryptography.")),
            knowledgeDocs = listOf(KnowledgeDocument(id = "k1", title = "Shor Algorithm", content = "Quantum factoring algorithm")),
            projects = listOf(NexusProject(id = "p1", name = "Quantum Lab", description = "Circuit benchmarks")),
            mediaItems = listOf(NexusMediaItem(id = "med1", title = "quantum_wave.wav", prompt = "DSP capture"))
        )
        assertEquals(6, hits.size)
        assertTrue(hits.any { it.kind == OfflineSearchKind.SESSION })
        assertTrue(hits.any { it.kind == OfflineSearchKind.MESSAGE })
        assertTrue(hits.any { it.kind == OfflineSearchKind.MEMORY })
        assertTrue(hits.any { it.kind == OfflineSearchKind.KNOWLEDGE })
        assertTrue(hits.any { it.kind == OfflineSearchKind.PROJECT })
        assertTrue(hits.any { it.kind == OfflineSearchKind.MEDIA })
    }

    @Test
    fun securityHelpers_redactCrashLogsAndIsolateAccountQueues() {
        val rawCrash = "Authorization: Bearer ya29.secretTokenValue123\n" +
            "Key: AIzaSyDummyTestKey1234567890abcdefgh\n" +
            "User: alice@example.com\n" +
            "Path: /data/user/0/com.aistudio.ailab.qxtrvn/files/nexus_media/secret.png"
        val sanitized = NexusCrashHandler.sanitizeCrashText(rawCrash)
        assertFalse(sanitized.contains("ya29.secretTokenValue123"))
        assertFalse(sanitized.contains("AIzaSyDummyTestKey1234567890abcdefgh"))
        assertFalse(sanitized.contains("alice@example.com"))
        assertFalse(sanitized.contains("secret.png"))
        assertTrue(sanitized.contains("Bearer [REDACTED]"))
        assertTrue(sanitized.contains("[API_KEY_REDACTED]"))
        assertTrue(sanitized.contains("[EMAIL_REDACTED]"))
        assertTrue(sanitized.contains("/[PATH_REDACTED]"))

        // Queue file hashing isolates UIDs cleanly
        val hashA = NexusSyncEngine.sha256Hex("uid-alpha").take(16)
        val hashB = NexusSyncEngine.sha256Hex("uid-beta").take(16)
        assertNotEquals(hashA, hashB)

        val tmpDir = Files.createTempDirectory("nexus_q_iso").toFile()
        try {
            val fileA = File(tmpDir, "nexus_offline_queue_$hashA.json")
            val fileB = File(tmpDir, "nexus_offline_queue_$hashB.json")
            NexusSyncEngine.saveOfflineQueueToFile(
                fileA,
                listOf(com.example.data.model.OfflineSyncOp("op1", "project", "pA", "upsert", 1L, "2026-01-01T00:00:00Z", "{}"))
            )
            assertEquals(1, NexusSyncEngine.loadOfflineQueueFromFile(fileA).size)
            assertEquals(0, NexusSyncEngine.loadOfflineQueueFromFile(fileB).size)
        } finally {
            tmpDir.deleteRecursively()
        }

        // Markdown benchmark export format sanity check
        val md = BenchmarkEngine.buildComparisonMarkdown(
            listOf(BenchmarkRun(id = "r1", mode = "agent", modelId = "gemini-4-hydrogen", totalCases = 5, passedCases = 5, avgLatencyMs = 420, totalTokens = 850, toolSuccessRate = 1.0, codingScore = 1.0))
        )
        assertTrue(md.contains("# NEXUS AI Android Benchmark Report"))
        assertTrue(md.contains("AGENT"))
        assertTrue(md.contains("5/5"))
    }
}
