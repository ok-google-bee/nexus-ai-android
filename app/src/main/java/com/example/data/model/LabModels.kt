package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class BotMode(val id: String, val label: String, val shortLabel: String, val description: String) {
    RULE("rule", "1. Rule-Based", "Rules", "Deterministic keyword matching without AI or context."),
    LLM("llm", "2. Gemini LLM", "Gemini", "Live streaming neural language model with system instructions."),
    RAG("rag", "3. RAG + Web", "RAG", "Grounds answers in your Knowledge Base and live Wikipedia/arXiv."),
    AGENT("agent", "4. AI Agent", "Agent", "Plans multi-step tasks, runs sandboxed tools, and verifies outputs.");

    companion object {
        fun fromId(raw: String?): BotMode = entries.firstOrNull { it.id == raw } ?: LLM
    }
}

enum class AssistantPersona(
    val id: String,
    val label: String,
    val systemPrompt: String
) {
    TUTOR(
        "tutor",
        "AI Tutor",
        "You are a friendly NEXUS AI tutor who explains concepts clearly and concisely."
    ),
    CODING(
        "coding",
        "Coding",
        "You are a senior software & Kotlin/TypeScript architect. Provide clean, idiomatic code, edge-case checks, and concise explanations."
    ),
    RESEARCH(
        "research",
        "Research",
        "You are a rigorous scientific research assistant. Cite retrieved evidence explicitly, distinguish facts from hypotheses, and state uncertainty."
    ),
    STUDY(
        "study",
        "Study Coach",
        "You are an active-recall study coach. Break topics into crisp mental models, formulas, and quick self-check questions."
    ),
    DOCUMENT(
        "document",
        "Doc Analyst",
        "You are a structured document analyst. Extract key claims, action items, risks, and tables accurately from attached files."
    ),
    CREATIVE(
        "creative",
        "Creative Studio",
        "You are a creative director and storyteller. Craft vivid concepts, storyboards, and imaginative yet structured output."
    )
}

enum class MemoryCategory(val id: String, val label: String) {
    PREFERENCE("preference", "Preference"),
    FACT("fact", "Fact"),
    PROJECT("project", "Project"),
    INSTRUCTION("instruction", "Instruction");

    companion object {
        fun fromId(raw: String?): MemoryCategory = entries.firstOrNull { it.id == raw } ?: FACT
    }
}

enum class KnowledgeSourceType(val id: String, val label: String) {
    USER_NOTE("user_note", "User Note"),
    IMPORTED_FILE("imported_file", "Imported Doc"),
    WEB_RESEARCH("web_research", "Web Research");

    companion object {
        fun fromId(raw: String?): KnowledgeSourceType = entries.firstOrNull { it.id == raw } ?: USER_NOTE
    }
}

enum class ReliabilityTier(val id: String, val label: String) {
    VERIFIED_WEB("verified_web", "Verified Web Source"),
    PEER_REVIEWED("peer_reviewed", "Peer-Reviewed Preprint"),
    USER_KNOWLEDGE("user_knowledge", "User Knowledge Base");

    companion object {
        fun fromId(raw: String?): ReliabilityTier = entries.firstOrNull { it.id == raw } ?: USER_KNOWLEDGE
    }
}

enum class StudioTab(val label: String) {
    IMAGE("Image"),
    VIDEO("Video"),
    MUSIC("Music & Audio"),
    VOICE("Voice")
}

data class GeminiModelSpec(
    val id: String,
    val displayName: String,
    val providerName: String,
    val tagline: String,
    val contextWindowTokens: Int,
    val defaultThinkingLevel: ThinkingLevel,
    val supportsMultimodal: Boolean,
    val supportsStreaming: Boolean,
    val requiresBlaze: Boolean,
    val latencyTier: String,
    val imageGenerationOnly: Boolean = false
)

object ModelCatalog {
    val models: List<GeminiModelSpec> = listOf(
        GeminiModelSpec(
            id = "gemini-4-hydrogen",
            displayName = "Gemini 4 Hydrogen",
            providerName = "Firebase AI Logic",
            tagline = "Flagship efficiency: multimodal, coding, structured JSON, fast thinking.",
            contextWindowTokens = 1_000_000,
            defaultThinkingLevel = ThinkingLevel.LOW,
            supportsMultimodal = true,
            supportsStreaming = true,
            requiresBlaze = false,
            latencyTier = "Balanced"
        ),
        GeminiModelSpec(
            id = "gemini-3.5-flash-lite",
            displayName = "Gemini 3.5 Flash-Lite",
            providerName = "Firebase AI Logic",
            tagline = "Ultra-low latency interactive model & automatic failover target.",
            contextWindowTokens = 1_000_000,
            defaultThinkingLevel = ThinkingLevel.MINIMAL,
            supportsMultimodal = true,
            supportsStreaming = true,
            requiresBlaze = false,
            latencyTier = "Ultra Fast"
        ),
        GeminiModelSpec(
            id = "gemini-3.8-flash",
            displayName = "Gemini 3.8 Flash",
            providerName = "Firebase AI Logic",
            tagline = "High-throughput general-purpose model for chat and extraction.",
            contextWindowTokens = 1_000_000,
            defaultThinkingLevel = ThinkingLevel.LOW,
            supportsMultimodal = true,
            supportsStreaming = true,
            requiresBlaze = false,
            latencyTier = "Fast"
        ),
        GeminiModelSpec(
            id = "gemini-4-argon",
            displayName = "Gemini 4 Argon",
            providerName = "Firebase AI Logic",
            tagline = "Deep STEM, math, and multi-step reasoning (Blaze plan required).",
            contextWindowTokens = 1_000_000,
            defaultThinkingLevel = ThinkingLevel.MEDIUM,
            supportsMultimodal = true,
            supportsStreaming = true,
            requiresBlaze = true,
            latencyTier = "Deep"
        )
    )

    val imageModels: List<GeminiModelSpec> = listOf(
        GeminiModelSpec(
            id = "gemini-nano-banana-2.1",
            displayName = "Nano Banana 2.1",
            providerName = "Firebase AI Logic",
            tagline = "Fast image generation & editing (Blaze plan required).",
            contextWindowTokens = 32_768,
            defaultThinkingLevel = ThinkingLevel.MINIMAL,
            supportsMultimodal = true,
            supportsStreaming = false,
            requiresBlaze = true,
            latencyTier = "Studio",
            imageGenerationOnly = true
        ),
        GeminiModelSpec(
            id = "gemini-3.1-flash-lite-image",
            displayName = "Nano Banana 2 Lite",
            providerName = "Firebase AI Logic",
            tagline = "Low-latency interactive image generation & editing (Blaze plan).",
            contextWindowTokens = 32_768,
            defaultThinkingLevel = ThinkingLevel.MINIMAL,
            supportsMultimodal = true,
            supportsStreaming = false,
            requiresBlaze = true,
            latencyTier = "Fast Studio",
            imageGenerationOnly = true
        ),
        GeminiModelSpec(
            id = "gemini-3-pro-image",
            displayName = "Nano Banana Pro",
            providerName = "Firebase AI Logic",
            tagline = "High-fidelity asset & text rendering image model (Blaze plan).",
            contextWindowTokens = 32_768,
            defaultThinkingLevel = ThinkingLevel.MEDIUM,
            supportsMultimodal = true,
            supportsStreaming = false,
            requiresBlaze = true,
            latencyTier = "Pro Studio",
            imageGenerationOnly = true
        )
    )

    fun find(modelId: String?): GeminiModelSpec =
        models.firstOrNull { it.id == modelId } ?: models.first()
}

@Keep
@IgnoreExtraProperties
data class ChatSession(
    @DocumentId val id: String = "",
    val title: String = "NEXUS Intelligence Session",
    val mode: String = BotMode.LLM.id,
    val modelId: String = "gemini-4-hydrogen",
    val systemPrompt: String = AssistantPersona.TUTOR.systemPrompt,
    val summary: String = "",
    val messageCount: Long = 0L,
    val totalTokens: Long = 0L,
    val temperature: Double = 0.7,
    val maxTokens: Long = 2048L,
    val memoryEnabled: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val role: String = "user",
    val text: String = "",
    val mode: String = BotMode.LLM.id,
    val modelId: String = "gemini-4-hydrogen",
    val meta: String = "",
    val sourceBadge: String = "",
    val promptTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val latencyMs: Long = 0L,
    val injectedMemoryCount: Long = 0L,
    val orderIndex: Long = 0L,
    val citations: List<Map<String, String>> = emptyList(),
    val agentSteps: List<Map<String, String>> = emptyList(),
    val attachmentNames: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class MemoryEntry(
    @DocumentId val id: String = "",
    val content: String = "",
    val category: String = MemoryCategory.FACT.id,
    val approved: Boolean = true,
    val sourceSessionId: String = "",
    val usageCount: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class KnowledgeDocument(
    @DocumentId val id: String = "",
    val title: String = "",
    val content: String = "",
    val sourceType: String = KnowledgeSourceType.USER_NOTE.id,
    val sourceUrl: String = "",
    val reliability: String = ReliabilityTier.USER_KNOWLEDGE.id,
    val chunkCount: Long = 1L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class BenchmarkRun(
    @DocumentId val id: String = "",
    val suiteName: String = "",
    val modelId: String = "",
    val mode: String = BotMode.LLM.id,
    val totalCases: Long = 0L,
    val passedCases: Long = 0L,
    val avgLatencyMs: Long = 0L,
    val totalTokens: Long = 0L,
    val toolSuccessRate: Double = 0.0,
    val citationAccuracy: Double = 0.0,
    val contextRetentionScore: Double = 0.0,
    val codingScore: Double = 0.0,
    val caseResults: List<Map<String, Any>> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class KeywordRuleDoc(
    @DocumentId val id: String = "",
    val keywords: List<String> = emptyList(),
    val reply: String = "",
    val enabled: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class NexusProject(
    @DocumentId val id: String = "",
    val name: String = "",
    val description: String = "",
    val files: List<Map<String, Any>> = emptyList(),
    val tags: List<String> = emptyList(),
    val syncVersion: Long = 1L,
    val syncStatus: String = "local_only",
    val deletedAtIso: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class NexusMediaItem(
    @DocumentId val id: String = "",
    val mediaType: String = "image",
    val title: String = "",
    val prompt: String = "",
    val mimeType: String = "image/png",
    val localPath: String = "",
    val storageRef: String = "",
    val providerId: String = "firebase_ai_logic",
    val durationMs: Long = 0L,
    val syncVersion: Long = 1L,
    val syncStatus: String = "local_only",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

data class PendingAttachment(
    val id: String,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val bytes: ByteArray
) {
    val isImage: Boolean get() = mimeType.startsWith("image/")
    val isAudio: Boolean get() = mimeType.startsWith("audio/")
    val isVideo: Boolean get() = mimeType.startsWith("video/")
    val isPdfOrDoc: Boolean get() = mimeType == "application/pdf" || mimeType.startsWith("text/")
}

data class MemorySuggestion(
    val id: String,
    val content: String,
    val category: MemoryCategory,
    val sourceSessionId: String
)

data class CitationSource(
    val index: Int,
    val title: String,
    val url: String,
    val reliability: ReliabilityTier,
    val snippet: String,
    val score: Double = 1.0
)

data class AgentStepTrace(
    val stepNumber: Int,
    val title: String,
    val toolName: String,
    val toolInput: String,
    val status: String,
    val output: String,
    val durationMs: Long = 0L
)

data class TokenChip(
    val text: String,
    val kind: String
)

data class ContextBudget(
    val systemTokens: Int,
    val memoryTokens: Int,
    val ragTokens: Int,
    val summaryTokens: Int,
    val historyTokens: Int,
    val maxWindowTokens: Int
) {
    val totalUsed: Int get() = systemTokens + memoryTokens + ragTokens + summaryTokens + historyTokens
    val utilization: Float get() = (totalUsed.toFloat() / maxWindowTokens.coerceAtLeast(1)).coerceIn(0f, 1f)
}

data class VideoStoryboardScene(
    val timestampRange: String,
    val visualSummary: String,
    val transcriptSnippet: String
)

data class VideoAnalysisReport(
    val summary: String,
    val transcript: String,
    val scenes: List<VideoStoryboardScene>,
    val modelUsed: String,
    val latencyMs: Long
)

data class AudioAnalysisReport(
    val transcript: String,
    val moodAndStyle: String,
    val estimatedBpmAndKey: String,
    val instrumentation: String,
    val modelUsed: String,
    val latencyMs: Long
)

data class ProviderConnectionInfo(
    val id: String,
    val name: String,
    val category: String,
    val authType: String,
    val freeTierAvailable: Boolean,
    val requiresBilling: Boolean,
    val connectionStatus: String, // Connected, Configured, Optional, Unavailable, Guarded
    val permissionStatus: String,
    val healthStatus: String, // Healthy, Untested, Restricted, Error
    val supportedFeatures: List<String>,
    val notes: String
)

data class OfflineSyncOp(
    val opId: String,
    val recordType: String,
    val recordId: String,
    val action: String, // upsert, delete
    val version: Long,
    val updatedAtIso: String,
    val payloadJson: String
)

data class SyncConflictItem(
    val recordType: String,
    val recordId: String,
    val title: String,
    val localVersion: Long,
    val remoteVersion: Long,
    val remoteUpdatedAt: String,
    val remoteSummary: String,
    val remoteChecksumSha256: String = "",
    val remotePayloadJson: String = ""
)

data class BackendReadinessReport(
    val configured: Boolean,
    val endpointValid: Boolean,
    val healthOk: Boolean,
    val authOk: Boolean,
    val serverTime: String = "",
    val schemaVersion: String = "",
    val missingConfigurations: List<String> = emptyList(),
    val statusMessage: String = ""
) {
    val isEnabled: Boolean get() = configured && endpointValid && healthOk && authOk
}

data class DiscoveredProviderModel(
    val providerId: String,
    val modelId: String,
    val displayName: String,
    val tier: String,
    val requiresBlaze: Boolean,
    val contextWindowTokens: Int,
    val capabilities: List<String>
)

data class ProviderRegistryReport(
    val success: Boolean,
    val schemaVersion: String = "1.0",
    val registryUpdatedAt: String = "",
    val models: List<DiscoveredProviderModel> = emptyList(),
    val message: String = ""
)

data class PulledSyncRecord(
    val recordType: String,
    val recordId: String,
    val userId: String,
    val version: Long,
    val updatedAtIso: String,
    val deletedAtIso: String?,
    val checksumSha256: String,
    val checksumVerified: Boolean,
    val payloadJson: String
)

data class SyncPullReport(
    val success: Boolean,
    val pagesFetched: Int,
    val records: List<PulledSyncRecord>,
    val serverWatermarkIso: String,
    val statusMessage: String
)

data class MediaTransferResult(
    val mediaId: String,
    val storageRef: String,
    val checksumSha256: String,
    val sizeBytes: Long,
    val localPath: String = "",
    val alreadyExists: Boolean = false
)

enum class IntegrationCheckStatus(val label: String) {
    PENDING("Pending"),
    RUNNING("Running"),
    PASSED("Passed"),
    FAILED("Failed"),
    BLOCKED("Missing Config")
}

data class IntegrationCheckResult(
    val id: String,
    val name: String,
    val status: IntegrationCheckStatus,
    val latencyMs: Long = 0L,
    val details: String = "",
    val missingConfig: String? = null
)

data class IntegrationSuiteState(
    val isRunning: Boolean = false,
    val lastRunAtIso: String = "",
    val readiness: BackendReadinessReport? = null,
    val checks: List<IntegrationCheckResult> = emptyList()
)

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}
