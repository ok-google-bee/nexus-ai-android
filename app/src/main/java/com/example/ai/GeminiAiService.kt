package com.example.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.example.data.model.AudioAnalysisReport
import com.example.data.model.ChatMessage
import com.example.data.model.MemoryCategory
import com.example.data.model.MemorySuggestion
import com.example.data.model.ModelCatalog
import com.example.data.model.PendingAttachment
import com.example.data.model.VideoAnalysisReport
import com.example.data.model.VideoStoryboardScene
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.util.UUID

private const val TAG = "GeminiAiService"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val STUDIO_IMAGE_TIMEOUT_MS = 60_000L
private const val STUDIO_MEDIA_TIMEOUT_MS = 55_000L
private const val MAX_INLINE_BYTES = 20L * 1024L * 1024L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("""\b(?:429|503|504)\b""")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("""\b(?:400|401|403)\b""")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable", "overloaded", "high demand", "resource exhausted",
    "resource_exhausted", "quota", "rate limit", "too many requests", "deadline exceeded"
)

data class AiStreamResult(
    val text: String,
    val modelUsed: String,
    val usedFallback: Boolean,
    val promptTokens: Int,
    val outputTokens: Int,
    val totalTokens: Int,
    val ttftMs: Long,
    val latencyMs: Long
)

data class PlannedAgentStep(
    val title: String,
    val toolName: String,
    val toolInput: String
)

data class HallucinationAudit(
    val verdict: String, // GROUNDED, UNCERTAIN, LIKELY_HALLUCINATION
    val confidencePercent: Int,
    val unsupportedClaims: List<String>,
    val explanation: String
)

data class StudioImageResult(
    val bitmap: Bitmap,
    val modelUsed: String,
    val latencyMs: Long
)

interface AiProvider {
    val providerId: String
    suspend fun streamChatTurn(
        modelId: String,
        systemInstruction: String,
        history: List<ChatMessage>,
        userPrompt: String,
        attachments: List<PendingAttachment>,
        temperature: Float,
        maxOutputTokens: Int,
        onDelta: (String) -> Unit
    ): AiStreamResult
}

class GeminiAiService : AiProvider {
    override val providerId: String = "firebase_ai_logic_gemini"

    private val liteFallbackModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
                maxOutputTokens = 2048
            }
        )
    }

    private fun buildModel(
        modelId: String,
        systemInstructionText: String? = null,
        temperature: Float? = null,
        maxOutputTokens: Int = 2048,
        schema: Schema? = null,
        forceThinkingLevel: ThinkingLevel? = null
    ): GenerativeModel {
        val spec = ModelCatalog.find(modelId)
        val safeLevel = forceThinkingLevel ?: spec.defaultThinkingLevel
        return Firebase.ai.generativeModel(
            modelName = spec.id,
            systemInstruction = systemInstructionText?.takeIf { it.isNotBlank() }?.let {
                content { text(it) }
            },
            generationConfig = generationConfig {
                if (temperature != null && schema == null) {
                    this.temperature = temperature.coerceIn(0f, 2f)
                }
                this.maxOutputTokens = maxOutputTokens.coerceIn(256, 8192)
                if (schema != null) {
                    responseMimeType = "application/json"
                    responseSchema = schema
                }
                thinkingConfig = thinkingConfig {
                    thinkingLevel = safeLevel
                }
            }
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { it in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        primaryModelId: String,
        block: suspend (GenerativeModel, String, Boolean) -> T
    ): T {
        val shouldFailover = primaryModelId != "gemini-3.5-flash-lite"
        if (!shouldFailover) {
            return withTimeout(FALLBACK_TIMEOUT_MS) { block(primary, primaryModelId, false) }
        }
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary, primaryModelId, false) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model $primaryModelId timed out; falling back to gemini-3.5-flash-lite", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary model $primaryModelId hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) {
            block(fallback, "gemini-3.5-flash-lite", true)
        }
    }

    override suspend fun streamChatTurn(
        modelId: String,
        systemInstruction: String,
        history: List<ChatMessage>,
        userPrompt: String,
        attachments: List<PendingAttachment>,
        temperature: Float,
        maxOutputTokens: Int,
        onDelta: (String) -> Unit
    ): AiStreamResult {
        val spec = ModelCatalog.find(modelId)
        val safeSystem = systemInstruction.trim().take(6000)
        val primary = buildModel(
            modelId = spec.id,
            systemInstructionText = safeSystem,
            temperature = temperature,
            maxOutputTokens = maxOutputTokens
        )
        val fallback = buildModel(
            modelId = "gemini-3.5-flash-lite",
            systemInstructionText = safeSystem,
            temperature = temperature,
            maxOutputTokens = maxOutputTokens,
            forceThinkingLevel = ThinkingLevel.MINIMAL
        )

        val sdkHistory = history
            .filter { it.role == "user" || it.role == "assistant" }
            .takeLast(24)
            .map { msg ->
                val sdkRole = if (msg.role == "assistant") "model" else "user"
                content(sdkRole) { text(msg.text.take(12000)) }
            }

        val currentContent = buildMultimodalContent(userPrompt, attachments)
        val startMs = System.currentTimeMillis()
        var firstTokenMs = 0L

        return runWithFallback(primary, fallback, spec.id) { model, activeModel, usedFallback ->
            val chat = model.startChat(history = sdkHistory)
            val buffer = StringBuilder()
            var promptTok = 0
            var outTok = 0
            var totalTok = 0

            chat.sendMessageStream(currentContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    if (firstTokenMs == 0L) {
                        firstTokenMs = System.currentTimeMillis() - startMs
                    }
                    buffer.append(delta)
                    onDelta(buffer.toString())
                }
                chunk.usageMetadata?.let { meta ->
                    promptTok = meta.promptTokenCount ?: 0
                    outTok = meta.candidatesTokenCount ?: 0
                    totalTok = meta.totalTokenCount ?: 0
                }
            }

            val fullText = buffer.toString()
            val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            val estPrompt = if (promptTok > 0) promptTok else TokenizerEngine.estimateTokens(
                safeSystem + sdkHistory.joinToString("") { it.parts.toString() } + userPrompt
            )
            val estOut = if (outTok > 0) outTok else TokenizerEngine.estimateTokens(fullText)
            AiStreamResult(
                text = fullText,
                modelUsed = activeModel,
                usedFallback = usedFallback,
                promptTokens = estPrompt,
                outputTokens = estOut,
                totalTokens = if (totalTok > 0) totalTok else estPrompt + estOut,
                ttftMs = if (firstTokenMs > 0L) firstTokenMs else elapsed,
                latencyMs = elapsed
            )
        }
    }

    private fun buildMultimodalContent(
        promptText: String,
        attachments: List<PendingAttachment>
    ): Content = content("user") {
        attachments.forEach { att ->
            if (att.sizeBytes > MAX_INLINE_BYTES) {
                throw IllegalArgumentException("Attachment ${att.displayName} exceeds 20MB inline limit.")
            }
            when {
                att.isImage -> {
                    val bitmap = LocalMediaProcessor.decodeSampledBitmap(att.bytes, maxDimensionPx = 1600)
                    if (bitmap != null) {
                        image(bitmap)
                    } else {
                        inlineData(att.bytes, att.mimeType)
                    }
                }
                att.mimeType.startsWith("text/") -> {
                    val txt = String(att.bytes, Charsets.UTF_8).take(20_000)
                    text("<attached_document name=\"${att.displayName}\">\n$txt\n</attached_document>")
                }
                else -> {
                    inlineData(att.bytes, att.mimeType)
                }
            }
        }
        text(promptText.ifBlank { "Analyze the attached files clearly and concisely." })
    }

    suspend fun summarizeConversation(
        existingSummary: String,
        messages: List<ChatMessage>
    ): String {
        val transcript = messages.takeLast(20).joinToString("\n") {
            val label = if (it.role == "user") "User" else "Assistant"
            "$label: ${it.text.take(600)}"
        }
        val prompt = """
            Summarize this conversation compactly (3-6 bullet points max) preserving key facts, user preferences, names, decisions, and open questions. Do not invent facts.
            Previous summary: ${existingSummary.ifBlank { "(none)" }}
            Recent turns:
            $transcript
        """.trimIndent()

        return withTimeout(PRIMARY_TIMEOUT_MS) {
            val buffer = StringBuilder()
            liteFallbackModel.generateContentStream(prompt).collect { chunk ->
                buffer.append(chunk.text.orEmpty())
            }
            buffer.toString().trim()
        }
    }

    suspend fun extractCandidateMemories(
        userMessage: String,
        assistantMessage: String,
        sessionId: String
    ): List<MemorySuggestion> {
        val schema = Schema.obj(
            properties = mapOf(
                "memories" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "content" to Schema.string(description = "Short, durable fact or preference about the user"),
                            "category" to Schema.enumeration(
                                values = listOf("preference", "fact", "project", "instruction"),
                                description = "Memory category"
                            )
                        )
                    ),
                    description = "0 to 3 durable user facts worth remembering across sessions"
                )
            )
        )
        val primary = buildModel(
            modelId = "gemini-3.5-flash-lite",
            maxOutputTokens = 1024,
            schema = schema,
            forceThinkingLevel = ThinkingLevel.MINIMAL
        )
        val prompt = """
            Extract ONLY durable personal facts, preferences, project details, or persistent style instructions explicitly stated by the USER. Return an empty array if nothing durable was stated. Never extract assistant hallucinations or transient questions.
            User message: ${userMessage.take(1200)}
            Assistant reply: ${assistantMessage.take(600)}
        """.trimIndent()

        return withTimeout(20_000L) {
            val buffer = StringBuilder()
            primary.generateContentStream(prompt).collect { chunk ->
                buffer.append(chunk.text.orEmpty())
            }
            val raw = buffer.toString()
            if (raw.isBlank()) return@withTimeout emptyList()
            val arr = JSONObject(raw).optJSONArray("memories") ?: return@withTimeout emptyList()
            buildList {
                for (i in 0 until minOf(arr.length(), 3)) {
                    val obj = arr.getJSONObject(i)
                    val content = obj.optString("content").trim()
                    val cat = MemoryCategory.fromId(obj.optString("category"))
                    if (content.length >= 4) {
                        add(MemorySuggestion(UUID.randomUUID().toString(), content, cat, sessionId))
                    }
                }
            }
        }
    }

    suspend fun planAgentExecution(
        userGoal: String,
        modelId: String
    ): List<PlannedAgentStep> {
        val schema = Schema.obj(
            properties = mapOf(
                "steps" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "title" to Schema.string(description = "Short step description"),
                            "toolName" to Schema.enumeration(
                                values = listOf("calculator", "code_sandbox", "knowledge_search", "web_search", "memory_lookup"),
                                description = "Tool to invoke"
                            ),
                            "toolInput" to Schema.string(description = "Exact expression, mini-script, or search query for the tool")
                        )
                    ),
                    description = "1 to 4 sequential steps to solve the goal"
                )
            )
        )
        val primary = buildModel(
            modelId = modelId,
            maxOutputTokens = 2048,
            schema = schema
        )
        val fallback = buildModel(
            modelId = "gemini-3.5-flash-lite",
            maxOutputTokens = 2048,
            schema = schema,
            forceThinkingLevel = ThinkingLevel.MINIMAL
        )
        val prompt = """
            You are an AI Agent Planner. Break the user goal into 1-4 minimal steps using ONLY these tools:
            - calculator: math expressions like (125 * 48) + sqrt(144)
            - code_sandbox: safe mini-script syntax: `let x = 0`, `for i in 1..10 { let x = x + i }`, `if x > 5 { print(x) }`, `print("result=" + x)`
            - knowledge_search: short search query for user's saved Knowledge Base
            - web_search: concise query for Wikipedia / arXiv research
            - memory_lookup: concise query for user-approved memories
            User goal: ${userGoal.take(1500)}
        """.trimIndent()

        val rawJson = runWithFallback(primary, fallback, modelId) { model, _, _ ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                buffer.append(chunk.text.orEmpty())
            }
            buffer.toString()
        }

        if (rawJson.isBlank()) return emptyList()
        val arr = JSONObject(rawJson).optJSONArray("steps") ?: return emptyList()
        return buildList {
            for (i in 0 until minOf(arr.length(), 4)) {
                val obj = arr.getJSONObject(i)
                add(
                    PlannedAgentStep(
                        title = obj.optString("title", "Step ${i + 1}").take(120),
                        toolName = obj.optString("toolName", "web_search"),
                        toolInput = obj.optString("toolInput", userGoal.take(120)).take(1000)
                    )
                )
            }
        }
    }

    suspend fun auditHallucination(
        question: String,
        modelAnswer: String,
        evidenceText: String
    ): HallucinationAudit {
        val schema = Schema.obj(
            properties = mapOf(
                "verdict" to Schema.enumeration(
                    values = listOf("GROUNDED", "UNCERTAIN", "LIKELY_HALLUCINATION"),
                    description = "Whether the answer is supported by evidence or factual certainty"
                ),
                "confidencePercent" to Schema.integer(description = "0 to 100 confidence in this audit"),
                "unsupportedClaims" to Schema.array(
                    items = Schema.string(),
                    description = "Claims lacking evidence or referring to future/unverified events"
                ),
                "explanation" to Schema.string(description = "Brief 1-2 sentence audit rationale")
            )
        )
        val model = buildModel(
            modelId = "gemini-3.5-flash-lite",
            maxOutputTokens = 2048,
            schema = schema,
            forceThinkingLevel = ThinkingLevel.MINIMAL
        )
        val prompt = """
            Audit the model answer below for hallucinations, unverified future predictions, or claims unsupported by the provided evidence.
            Question: ${question.take(800)}
            Model answer: ${modelAnswer.take(2000)}
            Retrieved evidence (may be empty): ${evidenceText.take(2500).ifBlank { "(none)" }}
        """.trimIndent()

        val raw = withTimeout(25_000L) {
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                buffer.append(chunk.text.orEmpty())
            }
            buffer.toString()
        }
        val json = JSONObject(raw)
        val claimsArr = json.optJSONArray("unsupportedClaims")
        val claims = buildList {
            if (claimsArr != null) {
                for (i in 0 until claimsArr.length()) add(claimsArr.optString(i))
            }
        }
        return HallucinationAudit(
            verdict = json.optString("verdict", "UNCERTAIN"),
            confidencePercent = json.optInt("confidencePercent", 50).coerceIn(0, 100),
            unsupportedClaims = claims,
            explanation = json.optString("explanation", "")
        )
    }

    suspend fun singleShotText(
        modelId: String,
        systemPrompt: String,
        prompt: String,
        temperature: Float = 0.2f
    ): AiStreamResult {
        return streamChatTurn(
            modelId = modelId,
            systemInstruction = systemPrompt,
            history = emptyList(),
            userPrompt = prompt,
            attachments = emptyList(),
            temperature = temperature,
            maxOutputTokens = 1024,
            onDelta = {}
        )
    }

    // =========================================================================
    // STAGE 2 MULTIMODAL STUDIO CAPABILITIES
    // =========================================================================

    suspend fun generateOrEditStudioImage(
        modelId: String,
        prompt: String,
        inputBitmap: Bitmap? = null
    ): StudioImageResult {
        val safeModel = ModelCatalog.imageModels.firstOrNull { it.id == modelId }?.id ?: "gemini-nano-banana-2.1"
        val config = generationConfig {
            responseModalities = listOf(ResponseModality.IMAGE)
        }
        val imageModel = Firebase.ai.generativeModel(
            modelName = safeModel,
            generationConfig = config
        )
        val startMs = System.currentTimeMillis()
        val response = withTimeout(STUDIO_IMAGE_TIMEOUT_MS) {
            if (inputBitmap != null) {
                imageModel.generateContent(
                    content {
                        image(inputBitmap)
                        text(prompt.trim().take(1500))
                    }
                )
            } else {
                imageModel.generateContent(prompt.trim().take(1500))
            }
        }
        val imagePart = response.candidates.firstOrNull()
            ?.content?.parts?.filterIsInstance<ImagePart>()
            ?.firstOrNull()
        val bitmap = imagePart?.image
            ?: throw IllegalStateException("No image was returned by $safeModel. Note: Image generation models require Firebase Blaze billing and App Check.")
        return StudioImageResult(
            bitmap = bitmap,
            modelUsed = safeModel,
            latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        )
    }

    suspend fun analyzeVideoStoryboard(
        videoBytes: ByteArray,
        mimeType: String,
        fileName: String,
        focusPrompt: String
    ): VideoAnalysisReport {
        if (videoBytes.size > MAX_INLINE_BYTES) {
            throw IllegalArgumentException("Video $fileName exceeds the 20MB inline analysis limit.")
        }
        val schema = Schema.obj(
            properties = mapOf(
                "summary" to Schema.string(description = "Concise executive summary of the video"),
                "transcript" to Schema.string(description = "Spoken dialogue or audio transcription observed in the video"),
                "scenes" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "timestampRange" to Schema.string(description = "e.g. 00:00-00:05"),
                            "visualSummary" to Schema.string(description = "Visual action and framing in this scene"),
                            "transcriptSnippet" to Schema.string(description = "Spoken or key audio note in this scene")
                        )
                    ),
                    description = "2 to 8 chronological storyboard scenes"
                )
            )
        )
        val model = buildModel(
            modelId = "gemini-4-hydrogen",
            maxOutputTokens = 4096,
            schema = schema
        )
        val startMs = System.currentTimeMillis()
        val reqContent = content("user") {
            inlineData(videoBytes, mimeType.ifBlank { "video/mp4" })
            text(
                "Analyze this video ($fileName). Produce a summary, full spoken transcript (or '[No speech]' if silent), and structured chronological storyboard scenes.\nExtra focus: ${focusPrompt.ifBlank { "General breakdown" }}"
            )
        }
        val raw = withTimeout(STUDIO_MEDIA_TIMEOUT_MS) {
            val buf = StringBuilder()
            model.generateContentStream(reqContent).collect { chunk ->
                buf.append(chunk.text.orEmpty())
            }
            buf.toString()
        }
        val json = JSONObject(raw)
        val arr = json.optJSONArray("scenes")
        val scenes = buildList {
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val s = arr.getJSONObject(i)
                    add(
                        VideoStoryboardScene(
                            timestampRange = s.optString("timestampRange", "00:00"),
                            visualSummary = s.optString("visualSummary", ""),
                            transcriptSnippet = s.optString("transcriptSnippet", "")
                        )
                    )
                }
            }
        }
        return VideoAnalysisReport(
            summary = json.optString("summary", "Analysis complete."),
            transcript = json.optString("transcript", ""),
            scenes = scenes,
            modelUsed = "gemini-4-hydrogen",
            latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        )
    }

    suspend fun analyzeAudioTrack(
        audioBytes: ByteArray,
        mimeType: String,
        fileName: String,
        focusPrompt: String
    ): AudioAnalysisReport {
        if (audioBytes.size > MAX_INLINE_BYTES) {
            throw IllegalArgumentException("Audio $fileName exceeds the 20MB inline analysis limit.")
        }
        val schema = Schema.obj(
            properties = mapOf(
                "transcript" to Schema.string(description = "Verbatim speech/vocal transcription or '[Instrumental]'"),
                "moodAndStyle" to Schema.string(description = "Musical mood, genre, energy, or speech tone"),
                "estimatedBpmAndKey" to Schema.string(description = "Estimated tempo/BPM and musical key if tonal"),
                "instrumentation" to Schema.string(description = "Observed instruments, vocals, or acoustic environment")
            )
        )
        val model = buildModel(
            modelId = "gemini-4-hydrogen",
            maxOutputTokens = 2048,
            schema = schema
        )
        val startMs = System.currentTimeMillis()
        val reqContent = content("user") {
            inlineData(audioBytes, mimeType.ifBlank { "audio/wav" })
            text("Transcribe and analyze this audio ($fileName). ${focusPrompt.ifBlank { "" }}")
        }
        val raw = withTimeout(STUDIO_MEDIA_TIMEOUT_MS) {
            val buf = StringBuilder()
            model.generateContentStream(reqContent).collect { chunk ->
                buf.append(chunk.text.orEmpty())
            }
            buf.toString()
        }
        val json = JSONObject(raw)
        return AudioAnalysisReport(
            transcript = json.optString("transcript", ""),
            moodAndStyle = json.optString("moodAndStyle", ""),
            estimatedBpmAndKey = json.optString("estimatedBpmAndKey", ""),
            instrumentation = json.optString("instrumentation", ""),
            modelUsed = "gemini-4-hydrogen",
            latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        )
    }

    suspend fun buildMusicPrompt(
        concept: String,
        genre: String,
        mood: String,
        bpm: Int
    ): AiStreamResult {
        val sys = "You are a NEXUS Music Producer & Arrangement Architect. Output a crisp structured production sheet (Song Prompt, Chord & Scale Spec, Arrangement Timeline, Mix Notes). Never claim to output an audio binary."
        val prompt = "Concept: ${concept.take(400)}\nGenre: $genre\nMood: $mood\nTarget BPM: $bpm"
        return singleShotText(
            modelId = "gemini-3.5-flash-lite",
            systemPrompt = sys,
            prompt = prompt,
            temperature = 0.7f
        )
    }

    suspend fun runLiveHealthProbe(): Result<String> {
        return try {
            val start = System.currentTimeMillis()
            val out = withTimeout(12_000L) {
                val buf = StringBuilder()
                liteFallbackModel.generateContentStream("Reply with OK").collect { buf.append(it.text.orEmpty()) }
                buf.toString().trim()
            }
            val ms = System.currentTimeMillis() - start
            Result.success("Healthy (${ms}ms): ${out.take(40)}")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
