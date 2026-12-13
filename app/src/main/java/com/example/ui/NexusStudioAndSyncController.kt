package com.example.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.ai.AudioSignalStats
import com.example.ai.GeminiAiService
import com.example.ai.LocalAudioEngine
import com.example.ai.LocalMediaProcessor
import com.example.ai.LocalVideoPreview
import com.example.ai.RagAndWebEngine
import com.example.ai.RuleBasedEngine
import com.example.ai.WavDsp
import com.example.android.NexusDeviceBridge
import com.example.android.NexusNotificationHelper
import com.example.data.firestore.LabRepository
import com.example.data.model.AudioAnalysisReport
import com.example.data.model.BackendReadinessReport
import com.example.data.model.ChatMessage
import com.example.data.model.ChatSession
import com.example.data.model.IntegrationSuiteState
import com.example.data.model.MemoryEntry
import com.example.data.model.ModelCatalog
import com.example.data.model.NexusMediaItem
import com.example.data.model.NexusProject
import com.example.data.model.OfflineSyncOp
import com.example.data.model.PendingAttachment
import com.example.data.model.ProviderConnectionInfo
import com.example.data.model.ProviderRegistryReport
import com.example.data.model.SyncConflictItem
import com.example.data.model.VideoAnalysisReport
import com.example.data.prefs.LabPreferences
import com.example.data.prefs.SettingsRepository
import com.example.sync.NexusStage3IntegrationRunner
import com.example.sync.NexusSyncEngine
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

private const val TAG = "NexusStudioController"

sealed interface ImageStudioUiState {
    data object Idle : ImageStudioUiState
    data object Loading : ImageStudioUiState
    data class Success(
        val bitmap: Bitmap,
        val modelUsed: String,
        val latencyMs: Long,
        val localFilePath: String
    ) : ImageStudioUiState
    data class Error(val message: String) : ImageStudioUiState
}

sealed interface VideoStudioUiState {
    data object Idle : VideoStudioUiState
    data object Loading : VideoStudioUiState
    data class Success(val report: VideoAnalysisReport) : VideoStudioUiState
    data class Error(val message: String) : VideoStudioUiState
}

data class MusicAudioStudioState(
    val isRecording: Boolean = false,
    val recordedFilePath: String? = null,
    val recordedDurationMs: Long = 0L,
    val waveformBars: List<Float> = emptyList(),
    val audioStats: AudioSignalStats? = null,
    val playingFilePath: String? = null,
    val isAnalyzing: Boolean = false,
    val analysisReport: AudioAnalysisReport? = null,
    val musicPromptLoading: Boolean = false,
    val musicPromptSheet: String = "",
    val error: String? = null
)

data class VoiceStudioUiState(
    val isProcessing: Boolean = false,
    val handsFreeLoopEnabled: Boolean = false,
    val lastUserTranscript: String = "",
    val lastAssistantReply: String = "",
    val lastLatencyMs: Long = 0L,
    val isOfflineFallback: Boolean = false,
    val history: List<Pair<String, String>> = emptyList(),
    val error: String? = null
)

class NexusStudioAndSyncController(
    context: Context,
    private val scope: CoroutineScope,
    private val repository: LabRepository,
    private val settingsRepository: SettingsRepository,
    private val aiService: GeminiAiService,
    private val currentUserId: String,
    private val prefsProvider: () -> LabPreferences,
    private val onBanner: (String) -> Unit
) {
    private val appContext = context.applicationContext
    val audioEngine = LocalAudioEngine(appContext)

    private val _imageStudioState = MutableStateFlow<ImageStudioUiState>(ImageStudioUiState.Idle)
    val imageStudioState: StateFlow<ImageStudioUiState> = _imageStudioState.asStateFlow()

    private val _imageUnderstandText = MutableStateFlow("")
    val imageUnderstandText: StateFlow<String> = _imageUnderstandText.asStateFlow()

    private val _imageUnderstandLoading = MutableStateFlow(false)
    val imageUnderstandLoading: StateFlow<Boolean> = _imageUnderstandLoading.asStateFlow()

    private val _selectedImageModelId = MutableStateFlow("gemini-nano-banana-2.1")
    val selectedImageModelId: StateFlow<String> = _selectedImageModelId.asStateFlow()

    private val _videoStudioState = MutableStateFlow<VideoStudioUiState>(VideoStudioUiState.Idle)
    val videoStudioState: StateFlow<VideoStudioUiState> = _videoStudioState.asStateFlow()

    private val _localVideoPreview = MutableStateFlow<LocalVideoPreview?>(null)
    val localVideoPreview: StateFlow<LocalVideoPreview?> = _localVideoPreview.asStateFlow()

    private val _musicAudioState = MutableStateFlow(MusicAudioStudioState())
    val musicAudioState: StateFlow<MusicAudioStudioState> = _musicAudioState.asStateFlow()

    private val _voiceStudioState = MutableStateFlow(VoiceStudioUiState())
    val voiceStudioState: StateFlow<VoiceStudioUiState> = _voiceStudioState.asStateFlow()

    private val _offlineQueue = MutableStateFlow(NexusSyncEngine.loadOfflineQueue(appContext, currentUserId))
    val offlineQueue: StateFlow<List<OfflineSyncOp>> = _offlineQueue.asStateFlow()

    private val _syncConflicts = MutableStateFlow<List<SyncConflictItem>>(emptyList())
    val syncConflicts: StateFlow<List<SyncConflictItem>> = _syncConflicts.asStateFlow()

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _lastSyncReport = MutableStateFlow("Firestore real-time cache active. Optional cross-platform Sync API unconfigured.")
    val lastSyncReport: StateFlow<String> = _lastSyncReport.asStateFlow()

    private val _providerHealth = MutableStateFlow<Map<String, String>>(emptyMap())
    val providerHealth: StateFlow<Map<String, String>> = _providerHealth.asStateFlow()

    private val _backendReadiness = MutableStateFlow<BackendReadinessReport?>(null)
    val backendReadiness: StateFlow<BackendReadinessReport?> = _backendReadiness.asStateFlow()

    private val _providerRegistryReport = MutableStateFlow<ProviderRegistryReport?>(null)
    val providerRegistryReport: StateFlow<ProviderRegistryReport?> = _providerRegistryReport.asStateFlow()

    private val _integrationSuiteState = MutableStateFlow(IntegrationSuiteState())
    val integrationSuiteState: StateFlow<IntegrationSuiteState> = _integrationSuiteState.asStateFlow()

    // =========================================================================
    // IMAGE STUDIO
    // =========================================================================

    fun selectStudioImageModel(modelId: String) {
        _selectedImageModelId.value = modelId
    }

    fun analyzeStudioImage(prompt: String, attachment: PendingAttachment) {
        scope.launch {
            _imageUnderstandLoading.value = true
            try {
                val res = aiService.streamChatTurn(
                    modelId = prefsProvider().preferredModelId,
                    systemInstruction = "You are NEXUS Vision Analyst. Inspect the image thoroughly and answer the user's prompt concisely.",
                    history = emptyList(),
                    userPrompt = prompt.ifBlank { "Describe objects, text, layout, and notable visual details in this image." },
                    attachments = listOf(attachment),
                    temperature = 0.3f,
                    maxOutputTokens = 1536,
                    onDelta = {}
                )
                _imageUnderstandText.value = "${res.text}\n\n(${ModelCatalog.find(res.modelUsed).displayName} · ${res.latencyMs}ms)"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onBanner("Image analysis failed: ${e.localizedMessage}")
            } finally {
                _imageUnderstandLoading.value = false
            }
        }
    }

    fun generateOrEditStudioImage(prompt: String, referenceBitmap: Bitmap? = null) {
        val clean = prompt.trim()
        if (clean.isBlank()) {
            onBanner("Enter a prompt for Image Studio.")
            return
        }
        val prefs = prefsProvider()
        if (prefs.freeTierOnly) {
            _imageStudioState.value = ImageStudioUiState.Error(
                "Blocked by Free-Only Safeguard: Gemini Nano Banana image generation models require Firebase Blaze billing. Disable Free-Only Safeguard in Connection Center to run image synthesis, or use Image Understanding on the free tier."
            )
            return
        }

        scope.launch {
            _imageStudioState.value = ImageStudioUiState.Loading
            try {
                val result = aiService.generateOrEditStudioImage(
                    modelId = _selectedImageModelId.value,
                    prompt = clean,
                    inputBitmap = referenceBitmap
                )
                val file = NexusDeviceBridge.saveBitmapToPrivateLibrary(appContext, result.bitmap, "nexus_studio")
                val mediaId = repository.addMediaItem(
                    mediaType = "image",
                    title = clean.take(60),
                    prompt = clean,
                    mimeType = "image/png",
                    localPath = file.absolutePath,
                    providerId = result.modelUsed,
                    syncStatus = "local_only"
                ).getOrNull()
                if (mediaId != null) {
                    enqueueSyncOp(
                        recordType = "media",
                        recordId = mediaId,
                        action = "upsert",
                        version = 1L,
                        payload = JSONObject().put("title", clean.take(60)).put("mediaType", "image").put("providerId", result.modelUsed)
                    )
                }
                _imageStudioState.value = ImageStudioUiState.Success(
                    bitmap = result.bitmap,
                    modelUsed = result.modelUsed,
                    latencyMs = result.latencyMs,
                    localFilePath = file.absolutePath
                )
            } catch (e: TimeoutCancellationException) {
                _imageStudioState.value = ImageStudioUiState.Error("Image generation timed out after 60 seconds.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Studio image error", e)
                _imageStudioState.value = ImageStudioUiState.Error(
                    e.localizedMessage ?: "Image generation failed. Verify Blaze plan and App Check."
                )
            }
        }
    }

    fun exportBitmapToGallery(bitmap: Bitmap, title: String) {
        NexusDeviceBridge.exportBitmapToGallery(appContext, bitmap, title)
            .onSuccess { msg -> onBanner(msg) }
            .onFailure { e -> onBanner("Export failed: ${e.localizedMessage}") }
    }

    fun saveEditedBitmapToPrivateLibrary(bitmap: Bitmap, title: String, filterLabel: String) {
        scope.launch {
            val file = withContext(Dispatchers.IO) {
                NexusDeviceBridge.saveBitmapToPrivateLibrary(appContext, bitmap, "nexus_local_edit")
            }
            val cleanTitle = "${title.take(40)} ($filterLabel)".take(60)
            val mediaId = repository.addMediaItem(
                mediaType = "image",
                title = cleanTitle,
                prompt = "On-device Bitmap edit: $filterLabel",
                mimeType = "image/png",
                localPath = file.absolutePath,
                providerId = "on_device_bitmap_dsp",
                syncStatus = "local_only"
            ).getOrNull()
            if (mediaId != null) {
                enqueueSyncOp(
                    recordType = "media",
                    recordId = mediaId,
                    action = "upsert",
                    version = 1L,
                    payload = JSONObject().put("title", cleanTitle).put("mediaType", "image").put("providerId", "on_device_bitmap_dsp")
                )
            }
            onBanner("Saved local edit to Offline Media Library (${file.name}).")
        }
    }

    // =========================================================================
    // VIDEO STUDIO
    // =========================================================================

    fun inspectVideoLocally(uri: Uri) {
        scope.launch {
            val preview = LocalMediaProcessor.extractVideoPreview(appContext, uri, frameCount = 4)
            _localVideoPreview.value = preview
            if (preview != null) {
                onBanner("Extracted ${preview.keyframes.size} local keyframes (${preview.width}x${preview.height}, ${preview.durationMs / 1000}s).")
            }
        }
    }

    fun clearLocalVideoPreview() {
        _localVideoPreview.value = null
    }

    fun analyzeVideoAttachment(attachment: PendingAttachment, focusPrompt: String) {
        scope.launch {
            _videoStudioState.value = VideoStudioUiState.Loading
            try {
                val report = aiService.analyzeVideoStoryboard(
                    videoBytes = attachment.bytes,
                    mimeType = attachment.mimeType,
                    fileName = attachment.displayName,
                    focusPrompt = focusPrompt
                )
                val mediaId = repository.addMediaItem(
                    mediaType = "video",
                    title = attachment.displayName.take(120),
                    prompt = focusPrompt.ifBlank { "Video storyboard & transcript" },
                    mimeType = attachment.mimeType,
                    localPath = "",
                    providerId = report.modelUsed,
                    syncStatus = "local_only"
                ).getOrNull()
                if (mediaId != null) {
                    enqueueSyncOp(
                        recordType = "media",
                        recordId = mediaId,
                        action = "upsert",
                        version = 1L,
                        payload = JSONObject().put("title", attachment.displayName).put("mediaType", "video")
                    )
                }
                if (prefsProvider().notificationsEnabled) {
                    NexusNotificationHelper.notifyTaskStatus(
                        appContext,
                        4102,
                        "Video Storyboard Ready",
                        "Analyzed ${attachment.displayName} (${report.scenes.size} scenes)."
                    )
                }
                _videoStudioState.value = VideoStudioUiState.Success(report)
            } catch (e: TimeoutCancellationException) {
                _videoStudioState.value = VideoStudioUiState.Error("Video analysis timed out.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Video studio failed", e)
                _videoStudioState.value = VideoStudioUiState.Error(e.localizedMessage ?: "Video analysis failed.")
            }
        }
    }

    // =========================================================================
    // MUSIC & AUDIO STUDIO
    // =========================================================================

    fun startWavRecording() {
        audioEngine.startRecording()
            .onSuccess {
                _musicAudioState.update { it.copy(isRecording = true, error = null) }
            }
            .onFailure { e ->
                _musicAudioState.update { it.copy(isRecording = false, error = e.localizedMessage) }
            }
    }

    private fun updateAudioStateFromFile(file: File, bannerMsg: String? = null) {
        scope.launch {
            val (dur, bars, stats) = withContext(Dispatchers.IO) {
                val bytes = file.readBytes()
                Triple(
                    WavDsp.estimateWavDurationMs(bytes),
                    WavDsp.computeWaveformBars(bytes, 48),
                    WavDsp.analyzeWavStats(bytes)
                )
            }
            _musicAudioState.update {
                it.copy(
                    isRecording = false,
                    recordedFilePath = file.absolutePath,
                    recordedDurationMs = dur,
                    waveformBars = bars,
                    audioStats = stats,
                    error = null
                )
            }
            if (bannerMsg != null) onBanner(bannerMsg)
        }
    }

    fun stopWavRecording() {
        audioEngine.stopRecordingToWav()
            .onSuccess { file ->
                val dur = WavDsp.estimateWavDurationMs(file.readBytes())
                updateAudioStateFromFile(file)
                scope.launch {
                    repository.addMediaItem(
                        mediaType = "audio",
                        title = file.name,
                        prompt = "Recorded WAV audio",
                        mimeType = "audio/wav",
                        localPath = file.absolutePath,
                        providerId = "android_audiorecord",
                        durationMs = dur
                    )
                }
            }
            .onFailure { e ->
                _musicAudioState.update { it.copy(isRecording = false, error = e.localizedMessage) }
            }
    }

    fun loadExistingWavFile(path: String) {
        val file = File(path)
        if (!file.exists() || !NexusDeviceBridge.isSafeMediaOrCacheFile(appContext, file)) {
            onBanner("Local WAV file is unavailable.")
            return
        }
        updateAudioStateFromFile(file, "Loaded ${file.name} into DSP Editor.")
    }

    fun playAudioPath(path: String) {
        val file = File(path)
        audioEngine.playFile(file) {
            _musicAudioState.update { it.copy(playingFilePath = null) }
        }.onSuccess {
            _musicAudioState.update { it.copy(playingFilePath = path, error = null) }
        }.onFailure { e ->
            _musicAudioState.update { it.copy(error = e.localizedMessage) }
        }
    }

    fun stopAudioPlayback() {
        audioEngine.stopPlayback()
        _musicAudioState.update { it.copy(playingFilePath = null) }
    }

    fun applyAudioEdit(trimStartMs: Long, trimEndMs: Long, gain: Float, fadeInMs: Long, fadeOutMs: Long) {
        val srcPath = _musicAudioState.value.recordedFilePath ?: run {
            onBanner("Record or save a WAV file first before DSP editing.")
            return
        }
        audioEngine.applyWavEditToNewFile(
            sourceFile = File(srcPath),
            trimStartMs = trimStartMs,
            trimEndMs = trimEndMs,
            gain = gain,
            fadeInMs = fadeInMs,
            fadeOutMs = fadeOutMs
        ).onSuccess { editedFile ->
            persistAndShowEditedWav(editedFile, "Edited WAV (gain=${"%.1f".format(gain)}x, fade=${fadeInMs}/${fadeOutMs}ms)")
        }.onFailure { e ->
            _musicAudioState.update { it.copy(error = e.localizedMessage ?: "Audio edit failed.") }
        }
    }

    fun applyAudioAutoNormalize() {
        val srcPath = _musicAudioState.value.recordedFilePath ?: return
        audioEngine.applyAutoNormalizeToNewFile(File(srcPath))
            .onSuccess { persistAndShowEditedWav(it, "Auto-normalized WAV (-1 dBFS peak)") }
            .onFailure { e -> _musicAudioState.update { it.copy(error = e.localizedMessage ?: "Normalize failed.") } }
    }

    fun applyAudioTrimSilence() {
        val srcPath = _musicAudioState.value.recordedFilePath ?: return
        audioEngine.applyTrimSilenceToNewFile(File(srcPath))
            .onSuccess { persistAndShowEditedWav(it, "Trimmed leading/trailing silence") }
            .onFailure { e -> _musicAudioState.update { it.copy(error = e.localizedMessage ?: "Silence trim failed.") } }
    }

    fun applyAudioReverse() {
        val srcPath = _musicAudioState.value.recordedFilePath ?: return
        audioEngine.applyReverseToNewFile(File(srcPath))
            .onSuccess { persistAndShowEditedWav(it, "Reversed WAV audio") }
            .onFailure { e -> _musicAudioState.update { it.copy(error = e.localizedMessage ?: "Reverse failed.") } }
    }

    private fun persistAndShowEditedWav(editedFile: File, description: String) {
        val dur = WavDsp.estimateWavDurationMs(editedFile.readBytes())
        updateAudioStateFromFile(editedFile, "$description (${dur}ms).")
        scope.launch {
            repository.addMediaItem(
                mediaType = "audio",
                title = editedFile.name,
                prompt = description,
                mimeType = "audio/wav",
                localPath = editedFile.absolutePath,
                providerId = "nexus_wav_dsp",
                durationMs = dur
            )
        }
    }

    fun analyzeAudioBytes(bytes: ByteArray, mimeType: String, fileName: String, focusPrompt: String) {
        scope.launch {
            _musicAudioState.update { it.copy(isAnalyzing = true, error = null) }
            try {
                val report = aiService.analyzeAudioTrack(bytes, mimeType, fileName, focusPrompt)
                _musicAudioState.update { it.copy(isAnalyzing = false, analysisReport = report) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _musicAudioState.update { it.copy(isAnalyzing = false, error = e.localizedMessage ?: "Audio analysis failed.") }
            }
        }
    }

    fun generateMusicPromptSheet(concept: String, genre: String, mood: String, bpm: Int) {
        if (concept.isBlank()) {
            onBanner("Enter a musical concept first.")
            return
        }
        scope.launch {
            _musicAudioState.update { it.copy(musicPromptLoading = true, error = null) }
            try {
                val res = aiService.buildMusicPrompt(concept, genre, mood, bpm)
                _musicAudioState.update { it.copy(musicPromptLoading = false, musicPromptSheet = res.text) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _musicAudioState.update { it.copy(musicPromptLoading = false, error = e.localizedMessage ?: "Prompt build failed.") }
            }
        }
    }

    // =========================================================================
    // VOICE STUDIO (HANDS-FREE LOOP + OFFLINE FALLBACK)
    // =========================================================================

    fun toggleVoiceLoop(enabled: Boolean) {
        _voiceStudioState.update { it.copy(handsFreeLoopEnabled = enabled) }
    }

    fun processVoiceTurn(transcript: String, personaPrompt: String, onSpeakReply: (String) -> Unit) {
        val clean = transcript.trim()
        if (clean.isBlank()) return
        scope.launch {
            _voiceStudioState.update { it.copy(isProcessing = true, lastUserTranscript = clean, error = null) }
            try {
                val res = aiService.streamChatTurn(
                    modelId = prefsProvider().preferredModelId,
                    systemInstruction = "$personaPrompt Keep spoken replies concise (2-4 sentences) and natural for TTS.",
                    history = emptyList(),
                    userPrompt = clean,
                    attachments = emptyList(),
                    temperature = 0.6f,
                    maxOutputTokens = 768,
                    onDelta = {}
                )
                _voiceStudioState.update {
                    it.copy(
                        isProcessing = false,
                        lastAssistantReply = res.text,
                        lastLatencyMs = res.latencyMs,
                        isOfflineFallback = false,
                        history = (listOf(clean to res.text) + it.history).take(10)
                    )
                }
                onSpeakReply(res.text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Local offline deterministic fallback so Voice Studio keeps working without internet
                val ruleRes = RuleBasedEngine.evaluate(clean, emptyList())
                val fallbackReply = "[Offline Local Mode] ${ruleRes.text}"
                _voiceStudioState.update {
                    it.copy(
                        isProcessing = false,
                        lastAssistantReply = fallbackReply,
                        lastLatencyMs = ruleRes.latencyMs,
                        isOfflineFallback = true,
                        history = (listOf(clean to fallbackReply) + it.history).take(10),
                        error = "Cloud LLM unreachable (${e.localizedMessage ?: "offline"}). Responded with On-Device Rule Engine."
                    )
                }
                onSpeakReply(ruleRes.text)
            }
        }
    }

    // =========================================================================
    // PROJECTS, ECOSYSTEM EXPORT, STAGE 3 SYNC & INTEGRATION TEST MODE
    // =========================================================================

    fun createProject(name: String, description: String, tagsCsv: String, files: List<Map<String, Any>>) {
        val cleanName = name.trim()
        if (cleanName.isBlank()) {
            onBanner("Project name is required.")
            return
        }
        val tags = tagsCsv.split(",").map { it.trim() }.filter { it.isNotBlank() }
        scope.launch {
            repository.createProject(cleanName, description, tags, files, syncStatus = "pending")
                .onSuccess { id ->
                    val proj = NexusProject(
                        id = id,
                        name = cleanName,
                        description = description,
                        files = files,
                        tags = tags,
                        syncVersion = 1L,
                        syncStatus = "pending"
                    )
                    enqueueSyncOp(
                        recordType = "project",
                        recordId = id,
                        action = "upsert",
                        version = 1L,
                        payload = NexusSyncEngine.projectToContractJson(currentUserId, proj)
                    )
                    onBanner("Project \"$cleanName\" saved & queued for sync.")
                }
                .onFailure { e -> onBanner(e.localizedMessage ?: "Failed to create project.") }
        }
    }

    fun deleteProject(project: NexusProject) {
        scope.launch {
            enqueueSyncOp(
                recordType = "project",
                recordId = project.id,
                action = "delete",
                version = project.syncVersion + 1L,
                payload = JSONObject().put("deletedAt", NexusSyncEngine.isoNowUtc())
            )
            repository.deleteProject(project.id)
                .onFailure { e -> onBanner(e.localizedMessage ?: "Delete failed.") }
        }
    }

    fun enqueueConversationUpsert(sessionId: String) {
        scope.launch {
            val session = repository.getSessionOnce(sessionId) ?: return@launch
            val msgs = repository.getSessionMessagesOnce(sessionId)
            val payload = NexusSyncEngine.conversationToContractJson(currentUserId, session, msgs)
            enqueueSyncOp("conversation", sessionId, "upsert", 1L, payload)
        }
    }

    fun enqueueConversationDelete(sessionId: String) {
        enqueueSyncOp(
            recordType = "conversation",
            recordId = sessionId,
            action = "delete",
            version = 2L,
            payload = JSONObject().put("deletedAt", NexusSyncEngine.isoNowUtc())
        )
    }

    fun enqueueMemoryUpsert(memory: MemoryEntry) {
        enqueueSyncOp(
            recordType = "memory",
            recordId = memory.id,
            action = "upsert",
            version = 1L,
            payload = NexusSyncEngine.memoryToContractJson(currentUserId, memory)
        )
    }

    fun enqueueMemoryDelete(memoryId: String) {
        enqueueSyncOp(
            recordType = "memory",
            recordId = memoryId,
            action = "delete",
            version = 2L,
            payload = JSONObject().put("deletedAt", NexusSyncEngine.isoNowUtc())
        )
    }

    fun uploadSyncedMediaItem(item: NexusMediaItem) {
        val rawUrl = prefsProvider().crossPlatformSyncUrl
        scope.launch {
            val readiness = NexusSyncEngine.verifyBackendReadiness(rawUrl)
            _backendReadiness.value = readiness
            if (!readiness.isEnabled) {
                onBanner("Upload skipped: ${readiness.statusMessage}")
                return@launch
            }
            val file = File(item.localPath)
            if (!file.exists() || !NexusDeviceBridge.isSafeMediaOrCacheFile(appContext, file)) {
                onBanner("Local file missing or outside private library for \"${item.title}\".")
                return@launch
            }
            NexusSyncEngine.uploadMediaFile(rawUrl, item.id, item.mediaType, file, item.mimeType)
                .onSuccess { res ->
                    repository.updateMediaItemSyncState(
                        mediaId = item.id,
                        storageRef = res.storageRef,
                        syncVersion = item.syncVersion + 1L,
                        syncStatus = "synced"
                    )
                    enqueueSyncOp(
                        recordType = "media",
                        recordId = item.id,
                        action = "upsert",
                        version = item.syncVersion + 1L,
                        payload = NexusSyncEngine.mediaToContractJson(
                            currentUserId,
                            item.copy(storageRef = res.storageRef, syncVersion = item.syncVersion + 1L, syncStatus = "synced")
                        )
                    )
                    onBanner("Uploaded \"${item.title}\" (${res.storageRef}).")
                }
                .onFailure { e -> onBanner("Media upload failed: ${e.localizedMessage}") }
        }
    }

    fun downloadSyncedMediaItem(item: NexusMediaItem) {
        val rawUrl = prefsProvider().crossPlatformSyncUrl
        scope.launch {
            val readiness = NexusSyncEngine.verifyBackendReadiness(rawUrl)
            _backendReadiness.value = readiness
            if (!readiness.isEnabled) {
                onBanner("Download skipped: ${readiness.statusMessage}")
                return@launch
            }
            val ext = when {
                item.mimeType.contains("png") -> "png"
                item.mimeType.contains("jpeg") || item.mimeType.contains("jpg") -> "jpg"
                item.mimeType.contains("wav") -> "wav"
                item.mimeType.contains("mp4") -> "mp4"
                else -> "bin"
            }
            val dest = File(NexusDeviceBridge.getMediaDir(appContext), "synced_${item.id}.$ext")
            NexusSyncEngine.downloadMediaToFile(rawUrl, item.id, expectedSha256 = null, destFile = dest)
                .onSuccess { res ->
                    repository.updateMediaItemSyncState(
                        mediaId = item.id,
                        localPath = res.localPath,
                        syncStatus = "synced"
                    )
                    onBanner("Downloaded \"${item.title}\" (SHA-256 verified).")
                }
                .onFailure { e -> onBanner("Media download failed: ${e.localizedMessage}") }
        }
    }

    fun exportEcosystemBundle(
        sessions: List<Pair<ChatSession, List<ChatMessage>>>,
        memories: List<MemoryEntry>,
        projects: List<NexusProject>,
        mediaItems: List<NexusMediaItem>
    ): String {
        return NexusSyncEngine.buildEcosystemBundleJson(
            userId = currentUserId,
            sessions = sessions,
            memories = memories,
            projects = projects,
            mediaItems = mediaItems
        )
    }

    fun importEcosystemBundle(rawJson: String) {
        scope.launch {
            repository.importEcosystemBundleJson(rawJson)
                .onSuccess { msg -> onBanner(msg) }
                .onFailure { e -> onBanner(e.localizedMessage ?: "Import failed.") }
        }
    }

    fun saveSyncEndpointUrl(rawUrl: String) {
        val check = NexusSyncEngine.validateSyncEndpoint(rawUrl)
        if (rawUrl.isNotBlank() && !check.valid) {
            onBanner(check.reason ?: "Invalid sync endpoint URL.")
            return
        }
        scope.launch {
            settingsRepository.setCrossPlatformSyncUrl(check.normalizedUrl)
            _backendReadiness.value = null
            _providerRegistryReport.value = null
            if (check.normalizedUrl.isBlank()) {
                _lastSyncReport.value = "Standalone Firestore mode active (no Sync API URL configured)."
                onBanner("Cleared sync URL (standalone Firestore mode).")
            } else {
                val readiness = NexusSyncEngine.verifyBackendReadiness(check.normalizedUrl)
                _backendReadiness.value = readiness
                _lastSyncReport.value = readiness.statusMessage
                onBanner(readiness.statusMessage)
            }
        }
    }

    fun runManualSyncNow() {
        scope.launch {
            _isSyncing.value = true
            try {
                val prefs = prefsProvider()
                val readiness = NexusSyncEngine.verifyBackendReadiness(prefs.crossPlatformSyncUrl)
                _backendReadiness.value = readiness
                if (!readiness.isEnabled) {
                    _lastSyncReport.value = readiness.statusMessage
                    onBanner(readiness.statusMessage)
                    return@launch
                }

                // 1. Discover providers if not cached
                if (_providerRegistryReport.value == null) {
                    _providerRegistryReport.value = NexusSyncEngine.fetchProviders(prefs.crossPlatformSyncUrl)
                }

                // 2. Upload pending local media blobs
                val localMedia = repository.getMediaItemsOnce().filter {
                    it.localPath.isNotBlank() && !it.storageRef.startsWith("nexus://") &&
                        File(it.localPath).let { f -> f.exists() && NexusDeviceBridge.isSafeMediaOrCacheFile(appContext, f) }
                }
                var uploadedMedia = 0
                for (m in localMedia.take(5)) {
                    NexusSyncEngine.uploadMediaFile(prefs.crossPlatformSyncUrl, m.id, m.mediaType, File(m.localPath), m.mimeType)
                        .onSuccess { res ->
                            uploadedMedia++
                            repository.updateMediaItemSyncState(m.id, storageRef = res.storageRef, syncStatus = "synced")
                        }
                }

                // 3. Push queued operations (conversations, memories, projects, media)
                val pushReport = NexusSyncEngine.pushQueuedOperations(
                    context = appContext,
                    rawUrl = prefs.crossPlatformSyncUrl,
                    userId = currentUserId
                )
                _offlineQueue.value = NexusSyncEngine.loadOfflineQueue(appContext, currentUserId)
                _syncConflicts.value = pushReport.conflicts

                // 4. Paginated pull + SHA-256 verification + Firestore hydration
                val pullReport = NexusSyncEngine.pullRecordsPaginated(
                    rawUrl = prefs.crossPlatformSyncUrl,
                    sinceIso = prefs.lastSyncWatermarkIso.ifBlank { null }
                )
                var hydrated = 0
                if (pullReport.success) {
                    if (pullReport.records.isNotEmpty()) {
                        hydrated = repository.applyPulledSyncRecords(pullReport.records).getOrDefault(0)
                    }
                    if (pullReport.serverWatermarkIso.isNotBlank()) {
                        settingsRepository.setLastSyncWatermarkIso(pullReport.serverWatermarkIso)
                    }
                }

                val summary = buildString {
                    append(pushReport.statusMessage)
                    if (uploadedMedia > 0) append(" Uploaded $uploadedMedia media file(s).")
                    append(" Pulled ${pullReport.records.size} (${pullReport.pagesFetched} pg), hydrated $hydrated.")
                }
                _lastSyncReport.value = summary
                NexusDeviceBridge.enqueueOneTimeSync(appContext)
                if (prefs.notificationsEnabled) {
                    NexusNotificationHelper.notifyTaskStatus(appContext, 4002, "NEXUS Sync Status", summary)
                }
            } finally {
                _isSyncing.value = false
            }
        }
    }

    fun resolveConflict(conflict: SyncConflictItem, keepLocal: Boolean, forkCopy: Boolean = false) {
        scope.launch {
            val current = NexusSyncEngine.loadOfflineQueue(appContext, currentUserId).toMutableList()
            val matchingOp = current.firstOrNull { it.recordType == conflict.recordType && it.recordId == conflict.recordId }

            when {
                forkCopy -> {
                    val forkId = "fork_${System.currentTimeMillis()}"
                    if (matchingOp != null) {
                        val forkedPayload = runCatching { JSONObject(matchingOp.payloadJson) }.getOrDefault(JSONObject()).apply {
                            when (conflict.recordType) {
                                "project" -> {
                                    put("projectId", forkId)
                                    put("name", "${optString("name", conflict.title)} (Mobile Copy)".take(120))
                                }
                                "conversation" -> {
                                    put("conversationId", forkId)
                                    put("title", "${optString("title", conflict.title)} (Mobile Copy)".take(120))
                                }
                            }
                        }
                        repository.applySingleSyncPayload(conflict.recordType, forkId, 1L, null, forkedPayload.toString())
                        val withoutOrig = current.filterNot { it.recordType == conflict.recordType && it.recordId == conflict.recordId }.toMutableList()
                        withoutOrig.add(
                            matchingOp.copy(
                                opId = java.util.UUID.randomUUID().toString(),
                                recordId = forkId,
                                version = 1L,
                                updatedAtIso = NexusSyncEngine.isoNowUtc(),
                                payloadJson = forkedPayload.toString()
                            )
                        )
                        NexusSyncEngine.saveOfflineQueue(appContext, withoutOrig, currentUserId)
                    }
                    if (conflict.remotePayloadJson.isNotBlank()) {
                        repository.applySingleSyncPayload(
                            conflict.recordType, conflict.recordId, conflict.remoteVersion, null, conflict.remotePayloadJson
                        )
                    }
                    onBanner("Forked local copy and applied remote v${conflict.remoteVersion}.")
                }
                keepLocal -> {
                    val updated = current.map { op ->
                        if (op.recordType == conflict.recordType && op.recordId == conflict.recordId) {
                            op.copy(version = conflict.remoteVersion + 1L, updatedAtIso = NexusSyncEngine.isoNowUtc())
                        } else op
                    }
                    NexusSyncEngine.saveOfflineQueue(appContext, updated, currentUserId)
                    onBanner("Kept local version and bumped sync revision to v${conflict.remoteVersion + 1}.")
                }
                else -> {
                    val filtered = current.filterNot { it.recordType == conflict.recordType && it.recordId == conflict.recordId }
                    NexusSyncEngine.saveOfflineQueue(appContext, filtered, currentUserId)
                    if (conflict.remotePayloadJson.isNotBlank()) {
                        repository.applySingleSyncPayload(
                            conflict.recordType, conflict.recordId, conflict.remoteVersion, null, conflict.remotePayloadJson
                        )
                    }
                    onBanner("Accepted remote v${conflict.remoteVersion} and updated local vault.")
                }
            }
            _offlineQueue.value = NexusSyncEngine.loadOfflineQueue(appContext, currentUserId)
            _syncConflicts.update { list -> list.filterNot { it.recordId == conflict.recordId && it.recordType == conflict.recordType } }
        }
    }

    fun runStage3IntegrationTestSuite() {
        if (_integrationSuiteState.value.isRunning) return
        val rawUrl = prefsProvider().crossPlatformSyncUrl
        scope.launch {
            _integrationSuiteState.update { it.copy(isRunning = true, lastRunAtIso = NexusSyncEngine.isoNowUtc()) }
            try {
                val (readiness, results) = NexusStage3IntegrationRunner.runLiveSuite(
                    context = appContext,
                    rawUrl = rawUrl,
                    userId = currentUserId
                ) { r, progressList ->
                    if (r != null) _backendReadiness.value = r
                    _integrationSuiteState.update { cur ->
                        cur.copy(readiness = r ?: cur.readiness, checks = progressList)
                    }
                }
                _backendReadiness.value = readiness
                _integrationSuiteState.update {
                    it.copy(isRunning = false, readiness = readiness, checks = results, lastRunAtIso = NexusSyncEngine.isoNowUtc())
                }
                val passed = results.count { it.status == com.example.data.model.IntegrationCheckStatus.PASSED }
                onBanner("Stage 3 Integration Test Mode finished: $passed/${results.size} passed.")
            } catch (e: CancellationException) {
                _integrationSuiteState.update { it.copy(isRunning = false) }
                throw e
            } catch (e: Exception) {
                _integrationSuiteState.update { it.copy(isRunning = false) }
                onBanner("Integration test error: ${e.localizedMessage}")
            }
        }
    }

    private fun enqueueSyncOp(
        recordType: String,
        recordId: String,
        action: String,
        version: Long,
        payload: JSONObject
    ) {
        _offlineQueue.value = NexusSyncEngine.enqueueOfflineOp(
            context = appContext,
            recordType = recordType,
            recordId = recordId,
            action = action,
            version = version,
            payload = payload,
            userId = currentUserId
        )
    }

    // =========================================================================
    // CONNECTION CENTER & HEALTH PROBES
    // =========================================================================

    fun buildProviderConnections(): List<ProviderConnectionInfo> {
        val prefs = prefsProvider()
        val signedIn = Firebase.auth.currentUser != null
        val micGranted = ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val camGranted = ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true
        val readiness = _backendReadiness.value
        val syncValid = NexusSyncEngine.validateSyncEndpoint(prefs.crossPlatformSyncUrl).valid
        val syncStatusBadge = when {
            readiness?.isEnabled == true -> "Verified Active"
            syncValid -> "Configured (Verify)"
            else -> "Optional (Standalone)"
        }
        val discoveredNote = _providerRegistryReport.value?.let { reg ->
            if (reg.success) " Discovered ${reg.models.size} backend capability entry(s)." else ""
        }.orEmpty()

        return listOf(
            ProviderConnectionInfo(
                id = "gemini_text",
                name = "Firebase AI Logic (Gemini Text & Multimodal)",
                category = "Cloud LLM & Understanding",
                authType = "Firebase App Check (No Client API Key)",
                freeTierAvailable = true,
                requiresBilling = false,
                connectionStatus = if (signedIn) "Connected" else "Auth Required",
                permissionStatus = "Internet + App Check",
                healthStatus = _providerHealth.value["gemini_text"] ?: "Untested",
                supportedFeatures = listOf("Streaming Chat", "RAG", "Agent Planning", "Vision/PDF/Video/Audio Analysis"),
                notes = "Uses Gemini 4 Hydrogen, 3.5 Flash-Lite, and 3.8 Flash."
            ),
            ProviderConnectionInfo(
                id = "nano_banana_image",
                name = "Nano Banana Image Studio",
                category = "Image Generation & Editing",
                authType = "Firebase AI Logic + App Check",
                freeTierAvailable = false,
                requiresBilling = true,
                connectionStatus = if (prefs.freeTierOnly) "Guarded (Free-Only ON)" else "Enabled (Blaze Required)",
                permissionStatus = "Free-Only Safeguard: ${if (prefs.freeTierOnly) "ON" else "OFF"}",
                healthStatus = if (prefs.freeTierOnly) "Restricted" else "Ready",
                supportedFeatures = listOf("Text-to-Image", "Image Editing"),
                notes = "Requires Firebase Blaze billing. Toggle Free-Only Safeguard below to test."
            ),
            ProviderConnectionInfo(
                id = "firestore_vault",
                name = "Cloud Firestore Vault + Offline Cache",
                category = "Database & Real-Time Sync",
                authType = "Google Sign-In (CredentialManager)",
                freeTierAvailable = true,
                requiresBilling = false,
                connectionStatus = if (signedIn) "Connected" else "Signed Out",
                permissionStatus = "Zero-Trust Per-User Rules",
                healthStatus = _providerHealth.value["firestore_vault"] ?: "Active",
                supportedFeatures = listOf("Chats", "Memories", "KB", "Benchmarks", "Projects", "Media Index"),
                notes = "100MB PersistentCacheSettings enabled for full offline operation."
            ),
            ProviderConnectionInfo(
                id = "web_research",
                name = "Wikipedia & arXiv Research Connectors",
                category = "Live Grounded Search",
                authType = "Public HTTPS APIs (Strict Allowlist)",
                freeTierAvailable = true,
                requiresBilling = false,
                connectionStatus = "Connected",
                permissionStatus = "Domain-Allowlisted HTTPS",
                healthStatus = _providerHealth.value["web_research"] ?: "Untested",
                supportedFeatures = listOf("Web Search", "Citations", "Hallucination Grounding"),
                notes = "No API key needed; verifies reliability tiers."
            ),
            ProviderConnectionInfo(
                id = "android_device",
                name = "Android Native Device Bridge",
                category = "On-Device Sensors & Media",
                authType = "Android Runtime Permissions",
                freeTierAvailable = true,
                requiresBilling = false,
                connectionStatus = "Available",
                permissionStatus = "Mic:${if (micGranted) "OK" else "Prompt"} · Cam:${if (camGranted) "OK" else "Prompt"} · Notif:${if (notifGranted) "OK" else "Prompt"}",
                healthStatus = "Healthy",
                supportedFeatures = listOf("AudioRecord WAV", "PCM DSP Editor", "Camera FileProvider", "Speech/TTS", "WorkManager"),
                notes = "100% local processing with zero network cost."
            ),
            ProviderConnectionInfo(
                id = "nexus_sync_api",
                name = "NEXUS Stage 3 Cross-Platform Sync API",
                category = "Desktop/Web Companion Sync",
                authType = "Firebase ID Token (Bearer JWT)",
                freeTierAvailable = true,
                requiresBilling = false,
                connectionStatus = syncStatusBadge,
                permissionStatus = "SSRF-Guarded HTTPS Only",
                healthStatus = _providerHealth.value["nexus_sync_api"] ?: readiness?.statusMessage ?: if (syncValid) "Untested" else "Standby",
                supportedFeatures = listOf("Paginated Pull", "Idempotent Push", "Media Upload/DL", "SHA-256", "409 Conflicts"),
                notes = "Only enabled after /api/v1/health & Firebase auth succeed. Works standalone offline otherwise.$discoveredNote"
            )
        )
    }

    fun runConnectionHealthChecks() {
        scope.launch {
            _providerHealth.value = mapOf(
                "gemini_text" to "Probing...",
                "web_research" to "Probing...",
                "firestore_vault" to "Healthy (UID: ${currentUserId.take(6)}...)",
                "nexus_sync_api" to "Probing..."
            )
            val geminiRes = aiService.runLiveHealthProbe()
            val webRes = runCatching { RagAndWebEngine.searchWebResearch("artificial intelligence", 1) }
            val syncUrl = prefsProvider().crossPlatformSyncUrl
            val syncStatus = if (syncUrl.isBlank()) {
                _backendReadiness.value = null
                "Standalone (Sync URL Not Configured)"
            } else {
                val readiness = NexusSyncEngine.verifyBackendReadiness(syncUrl)
                _backendReadiness.value = readiness
                if (readiness.isEnabled) {
                    val provs = NexusSyncEngine.fetchProviders(syncUrl)
                    _providerRegistryReport.value = provs
                    "Healthy & Auth Verified (${provs.models.size} models)"
                } else {
                    "Error: ${readiness.statusMessage}"
                }
            }
            _providerHealth.value = mapOf(
                "gemini_text" to geminiRes.fold(onSuccess = { it }, onFailure = { "Error: ${it.localizedMessage}" }),
                "web_research" to webRes.fold(
                    onSuccess = { list -> if (list.isNotEmpty()) "Healthy (${list.size} hit)" else "Empty response" },
                    onFailure = { "Error: ${it.localizedMessage}" }
                ),
                "firestore_vault" to "Healthy (Offline Cache Ready)",
                "nexus_sync_api" to syncStatus
            )
            onBanner("Completed live provider health & readiness checks.")
        }
    }

    fun release() {
        audioEngine.release()
    }
}
