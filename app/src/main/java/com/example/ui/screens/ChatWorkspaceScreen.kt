package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ai.OfflineSearchKind
import com.example.ai.RuleBasedEngine
import com.example.ai.TokenizerEngine
import com.example.android.NexusDeviceBridge
import com.example.data.model.AgentStepTrace
import com.example.data.model.AssistantPersona
import com.example.data.model.BotMode
import com.example.data.model.ChatMessage
import com.example.data.model.ChatSession
import com.example.data.model.KeywordRuleDoc
import com.example.data.model.MemoryCategory
import com.example.data.model.ModelCatalog
import com.example.data.model.PendingAttachment
import com.example.data.model.UiState
import com.example.ui.LabViewModel
import com.example.ui.components.ContextBudgetBar
import com.example.ui.components.MarkdownText
import com.example.ui.components.SyntaxHighlightedCodeBlock
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLabColors
import org.json.JSONObject
import java.io.File
import java.util.UUID

private val QUICK_PROMPTS = listOf(
    "Hello!",
    "What is AI?",
    "My name is Sam",
    "What is my name?",
    "Who won the 2099 World Cup?",
    "Calculate (125 * 48) + sqrt(144) and sum 1..10"
)

private val SYSTEM_PRESETS = listOf(
    "Tutor" to "You are a friendly AI tutor who explains concepts simply in 1-2 sentences.",
    "Engineer" to "You are a senior systems & AI engineer. Be concise, accurate, and include clean code examples when relevant.",
    "Pirate" to "Ahoy! Explain everything like a clever cyber-pirate in 2 concise sentences.",
    "Socratic" to "Guide the user to the answer with sharp questions and verify assumptions before concluding."
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChatWorkspaceScreen(
    viewModel: LabViewModel,
    isWideScreen: Boolean,
    onSpeakText: (String) -> Unit,
    onStopSpeaking: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lab = LocalLabColors.current
    val activeSession by viewModel.activeSession.collectAsStateWithLifecycle()
    val sessionsState by viewModel.sessionsState.collectAsStateWithLifecycle()
    val messagesState by viewModel.activeMessagesState.collectAsStateWithLifecycle()
    val rulesState by viewModel.rulesState.collectAsStateWithLifecycle()
    val isGenerating by viewModel.isGenerating.collectAsStateWithLifecycle()
    val streamingText by viewModel.streamingText.collectAsStateWithLifecycle()
    val streamingSteps by viewModel.streamingAgentSteps.collectAsStateWithLifecycle()
    val pendingAttachments by viewModel.pendingAttachments.collectAsStateWithLifecycle()
    val memorySuggestions by viewModel.memorySuggestions.collectAsStateWithLifecycle()
    val searchQuery by viewModel.sessionSearchQuery.collectAsStateWithLifecycle()
    val connectivity by viewModel.connectivityStatus.collectAsStateWithLifecycle()
    val offlineQueue by viewModel.studio.offlineQueue.collectAsStateWithLifecycle()
    val offlineHits by viewModel.offlineSearchHits.collectAsStateWithLifecycle()

    val session = activeSession
    val activeMode = BotMode.fromId(session?.mode)
    val activeModel = ModelCatalog.find(session?.modelId)
    val messages = (messagesState as? UiState.Success)?.data.orEmpty()
    val rules = (rulesState as? UiState.Success)?.data.orEmpty()

    var inputText by remember { mutableStateOf("") }
    var systemPromptDraft by remember(session?.id, session?.systemPrompt) {
        mutableStateOf(session?.systemPrompt ?: SYSTEM_PRESETS.first().second)
    }
    var showSystemEditor by remember { mutableStateOf(false) }
    var showSessionsSheet by remember { mutableStateOf(false) }
    var showInspectorSheet by remember { mutableStateOf(false) }
    var showParamsSheet by remember { mutableStateOf(false) }
    var showModelMenu by remember { mutableStateOf(false) }
    var showVaultSearchDialog by remember { mutableStateOf(false) }
    var vaultSearchQuery by remember { mutableStateOf("") }
    var editingMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var editDraft by remember { mutableStateOf("") }

    val listState = rememberLazyListState()
    LaunchedEffect(messages.size, streamingText) {
        if (messages.isNotEmpty() || streamingText.isNotEmpty()) {
            val target = (messages.size + if (isGenerating) 1 else 0 - 1).coerceAtLeast(0)
            listState.animateScrollToItem(target)
        }
    }

    // Photo Picker (Zero permissions)
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            readUriToAttachment(context, uri, "image/*")?.let { viewModel.addAttachment(it) }
        }
    }

    // Document / Audio / Video Picker (Zero storage permission)
    val docPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            readUriToAttachment(context, uri, null)?.let { viewModel.addAttachment(it) }
        }
    }

    // Export JSON
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val json = viewModel.exportActiveSessionJson() ?: return@rememberLauncherForActivityResult
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) }
            }
        }
    }

    // Import JSON (bounded 1MB stream)
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val att = NexusDeviceBridge.readUriBounded(
                context = context,
                uri = uri,
                fallbackMime = "application/json",
                maxBytes = 1_000_000L
            )
            if (att != null) {
                viewModel.importSessionJson(String(att.bytes, Charsets.UTF_8))
            }
        }
    }

    // Voice Input
    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                inputText = if (inputText.isBlank()) spoken else "$inputText $spoken"
            }
        }
    }

    var pendingCameraFile by remember { mutableStateOf<File?>(null) }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val file = pendingCameraFile
        if (ok && file != null && file.exists() && file.length() <= 15_000_000L) {
            val bytes = file.readBytes()
            viewModel.addAttachment(
                PendingAttachment(
                    id = UUID.randomUUID().toString(),
                    displayName = file.name,
                    mimeType = "image/jpeg",
                    sizeBytes = bytes.size.toLong(),
                    bytes = bytes
                )
            )
        }
    }
    val camPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            val (uri, file) = NexusDeviceBridge.createCameraPhotoUri(context)
            pendingCameraFile = file
            cameraLauncher.launch(uri)
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak your prompt for NEXUS AI")
            }
            runCatching { speechLauncher.launch(intent) }
        }
    }

    val sendCurrentPrompt = {
        if (inputText.isNotBlank() || pendingAttachments.isNotEmpty()) {
            viewModel.sendMessage(inputText)
            inputText = ""
        }
    }

    Row(modifier = modifier.fillMaxSize()) {
        // Main Chat Column
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxSize()
        ) {
            // Top Workspace Header
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        IconButton(
                            onClick = { showSessionsSheet = true },
                            modifier = Modifier.testTag("sessions_drawer_button")
                        ) {
                            Icon(Icons.Filled.History, contentDescription = "Chat sessions")
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = session?.title ?: "NEXUS Intelligence Session",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (activeMode == BotMode.RULE) "Deterministic Rules (No AI)"
                                else "${activeModel.displayName} · T=${String.format(java.util.Locale.US, "%.1f", session?.temperature ?: 0.7)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (activeMode == BotMode.RULE) lab.amber else lab.cyan,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box {
                            AssistChip(
                                onClick = { showModelMenu = true },
                                label = {
                                    Text(
                                        text = if (activeMode == BotMode.RULE) "Rules" else activeModel.displayName.removePrefix("Gemini "),
                                        maxLines = 1,
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                },
                                modifier = Modifier.testTag("model_selector_chip")
                            )
                            DropdownMenu(
                                expanded = showModelMenu,
                                onDismissRequest = { showModelMenu = false }
                            ) {
                                ModelCatalog.models.forEach { spec ->
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(spec.displayName, style = MaterialTheme.typography.titleSmall)
                                                Text(
                                                    "${spec.latencyTier}${if (spec.requiresBlaze) " · Blaze" else ""}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        },
                                        onClick = {
                                            showModelMenu = false
                                            viewModel.updateSessionConfig(modelId = spec.id)
                                        }
                                    )
                                }
                            }
                        }
                        IconButton(
                            onClick = { showVaultSearchDialog = true },
                            modifier = Modifier.testTag("offline_vault_search_button")
                        ) {
                            Icon(Icons.Filled.Search, contentDescription = "Search offline vault")
                        }
                        IconButton(
                            onClick = { showParamsSheet = true },
                            modifier = Modifier.testTag("parameters_button")
                        ) {
                            Icon(Icons.Filled.Tune, contentDescription = "Model & System Settings")
                        }
                        if (!isWideScreen) {
                            IconButton(
                                onClick = { showInspectorSheet = true },
                                modifier = Modifier.testTag("open_inspector_button")
                            ) {
                                Icon(Icons.Filled.Code, contentDescription = "Under the hood inspector")
                            }
                        }
                        IconButton(
                            onClick = { viewModel.resetActiveSession() },
                            modifier = Modifier.testTag("reset_chat_button")
                        ) {
                            Icon(Icons.Filled.RestartAlt, contentDescription = "Reset chat")
                        }
                    }
                }

                if (!connectivity.isOnline || offlineQueue.isNotEmpty()) {
                    val statusTint = if (!connectivity.isOnline) lab.amber else lab.cyan
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(statusTint.copy(alpha = 0.12f))
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (!connectivity.isOnline) {
                            Icon(
                                Icons.Filled.CloudOff,
                                contentDescription = "Offline mode active",
                                tint = statusTint,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Text(
                            text = buildString {
                                if (!connectivity.isOnline) {
                                    append("Offline Mode — Local Rules, Cached RAG & Sandbox Active")
                                } else {
                                    append("Online (${connectivity.transportLabel})")
                                }
                                if (offlineQueue.isNotEmpty()) {
                                    append(" · ${offlineQueue.size} queued sync op(s)")
                                }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = statusTint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // 4-Mode Selector Row (Preserving Rule-Based vs LLM and upgrading with RAG & Agent)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    BotMode.entries.forEach { mode ->
                        val selected = activeMode == mode
                        FilterChip(
                            selected = selected,
                            onClick = { viewModel.updateSessionConfig(mode = mode) },
                            label = { Text(mode.label, style = MaterialTheme.typography.labelMedium) },
                            modifier = Modifier.testTag("mode_${mode.id}_button")
                        )
                    }
                }

                // Assistant Persona Quick Switcher (Coding, Research, Study, Document, Creative, Tutor)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AssistantPersona.entries.forEach { persona ->
                        AssistChip(
                            onClick = {
                                systemPromptDraft = persona.systemPrompt
                                viewModel.applyAssistantPersona(persona)
                            },
                            label = { Text(persona.label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }

                // Collapsible System Instruction Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                        .clickable { showSystemEditor = !showSystemEditor }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (activeMode == BotMode.RULE) {
                                "System Instruction (ignored in Rule-Based mode)"
                            } else {
                                "System Instruction (active!)"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (activeMode == BotMode.RULE) lab.mutedText else lab.indigo
                        )
                        Text(
                            text = systemPromptDraft,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Icon(
                        imageVector = if (showSystemEditor) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = "Toggle system prompt editor"
                    )
                }

                AnimatedVisibility(visible = showSystemEditor) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = systemPromptDraft,
                            onValueChange = { systemPromptDraft = it },
                            label = { Text("System Instruction") },
                            minLines = 2,
                            maxLines = 4,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("system_prompt_input")
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            SYSTEM_PRESETS.forEach { (name, preset) ->
                                AssistChip(
                                    onClick = {
                                        systemPromptDraft = preset
                                        viewModel.updateSessionConfig(systemPrompt = preset)
                                    },
                                    label = { Text(name) }
                                )
                            }
                            Button(
                                onClick = {
                                    viewModel.updateSessionConfig(systemPrompt = systemPromptDraft)
                                    showSystemEditor = false
                                }
                            ) {
                                Text("Apply")
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))

            // Memory Approval Banner
            if (memorySuggestions.isNotEmpty()) {
                val first = memorySuggestions.first()
                Card(
                    colors = CardDefaults.cardColors(containerColor = lab.emerald.copy(alpha = 0.14f)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Filled.Memory, contentDescription = null, tint = lab.emerald)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Save to Persistent Memory?", style = MaterialTheme.typography.titleSmall, color = lab.emerald)
                            Text(first.content, style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton(onClick = { viewModel.approveMemorySuggestion(first) }) {
                            Icon(Icons.Filled.Check, contentDescription = "Approve memory", tint = lab.emerald)
                        }
                        IconButton(onClick = { viewModel.dismissMemorySuggestion(first.id) }) {
                            Icon(Icons.Filled.Close, contentDescription = "Dismiss memory")
                        }
                    }
                }
            }

            // Messages Stream
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (messages.isEmpty() && !isGenerating) {
                    item {
                        EmptyChatCard(
                            mode = activeMode,
                            onSelectPrompt = { viewModel.sendMessage(it) }
                        )
                    }
                }

                items(messages, key = { it.id }) { msg ->
                    ChatMessageBubble(
                        message = msg,
                        onSpeak = { onSpeakText(msg.text) },
                        onStopSpeak = onStopSpeaking,
                        onRegenerate = { viewModel.regenerateFromAssistantMessage(msg) },
                        onEdit = {
                            editingMessage = msg
                            editDraft = msg.text
                        },
                        onPinMemory = {
                            viewModel.addManualMemory(msg.text.take(400), MemoryCategory.FACT)
                        }
                    )
                }

                if (isGenerating) {
                    item(key = "streaming_turn") {
                        StreamingAssistantBubble(
                            text = streamingText,
                            steps = streamingSteps,
                            mode = activeMode
                        )
                    }
                }
            }

            // Quick Prompts Strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                QUICK_PROMPTS.forEach { prompt ->
                    AssistChip(
                        onClick = { viewModel.sendMessage(prompt) },
                        label = { Text(prompt, style = MaterialTheme.typography.bodySmall) }
                    )
                }
            }

            // Pending Multimodal Attachments Strip
            if (pendingAttachments.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    pendingAttachments.forEach { att ->
                        AssistChip(
                            onClick = { viewModel.removeAttachment(att.id) },
                            label = {
                                Text(
                                    "${att.displayName} (${att.sizeBytes / 1024}KB)",
                                    maxLines = 1
                                )
                            },
                            trailingIcon = {
                                Icon(Icons.Filled.Close, contentDescription = "Remove attachment", modifier = Modifier.size(16.dp))
                            }
                        )
                    }
                }
            }

            // Composer Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IconButton(
                    onClick = {
                        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    modifier = Modifier.testTag("attach_image_button")
                ) {
                    Icon(Icons.Filled.Image, contentDescription = "Attach image")
                }
                IconButton(
                    onClick = {
                        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                        if (granted) {
                            val (uri, file) = NexusDeviceBridge.createCameraPhotoUri(context)
                            pendingCameraFile = file
                            cameraLauncher.launch(uri)
                        } else {
                            camPermLauncher.launch(Manifest.permission.CAMERA)
                        }
                    },
                    modifier = Modifier.testTag("capture_camera_button")
                ) {
                    Icon(Icons.Filled.CameraAlt, contentDescription = "Capture photo with camera")
                }
                IconButton(
                    onClick = {
                        docPicker.launch(arrayOf("application/pdf", "text/*", "audio/*", "video/*"))
                    },
                    modifier = Modifier.testTag("attach_file_button")
                ) {
                    Icon(Icons.Filled.AttachFile, contentDescription = "Attach PDF, document, audio, or video")
                }
                IconButton(
                    onClick = {
                        val granted = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        if (granted) {
                            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak your prompt")
                            }
                            runCatching { speechLauncher.launch(intent) }
                        } else {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    modifier = Modifier.testTag("voice_input_button")
                ) {
                    Icon(Icons.Filled.Mic, contentDescription = "Voice input")
                }

                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = { Text("Ask NEXUS AI (${activeMode.shortLabel})...") },
                    maxLines = 4,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("user_prompt_input")
                )

                if (isGenerating) {
                    IconButton(
                        onClick = { viewModel.cancelGeneration() },
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.error)
                            .testTag("stop_generation_button")
                    ) {
                        Icon(Icons.Filled.Stop, contentDescription = "Stop generating", tint = Color.White)
                    }
                } else {
                    IconButton(
                        onClick = sendCurrentPrompt,
                        enabled = inputText.isNotBlank() || pendingAttachments.isNotEmpty(),
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(
                                if (inputText.isNotBlank() || pendingAttachments.isNotEmpty())
                                    MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surfaceVariant
                            )
                            .testTag("send_message_button")
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Send message",
                            tint = if (inputText.isNotBlank() || pendingAttachments.isNotEmpty())
                                MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Wide Screen Persistent Inspector Pane
        if (isWideScreen) {
            Box(
                modifier = Modifier
                    .width(380.dp)
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            ) {
                InspectorPanelContent(
                    session = session,
                    messages = messages,
                    rules = rules,
                    systemPrompt = systemPromptDraft,
                    budget = viewModel.computeActiveContextBudget(systemPromptDraft, messages),
                    onAddRule = { kws, rep -> viewModel.addKeywordRule(kws, rep) },
                    onToggleRule = { id, en -> viewModel.toggleKeywordRule(id, en) },
                    onDeleteRule = { id -> viewModel.deleteKeywordRule(id) }
                )
            }
        }
    }

    // Sessions Drawer Bottom Sheet
    if (showSessionsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSessionsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            val allSessions = (sessionsState as? UiState.Success)?.data.orEmpty()
            val filtered = allSessions.filter {
                searchQuery.isBlank() || it.title.contains(searchQuery, ignoreCase = true)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Conversations", style = MaterialTheme.typography.titleLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        IconButton(onClick = {
                            val title = (session?.title ?: "ai_lab_chat").replace(Regex("[^a-zA-Z0-9_-]"), "_")
                            exportLauncher.launch("$title.json")
                        }) {
                            Icon(Icons.Filled.Download, contentDescription = "Export session JSON")
                        }
                        IconButton(onClick = { importLauncher.launch(arrayOf("application/json")) }) {
                            Icon(Icons.Filled.Upload, contentDescription = "Import session JSON")
                        }
                        Button(onClick = {
                            viewModel.createNewSession(mode = activeMode)
                            showSessionsSheet = false
                        }) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("New")
                        }
                    }
                }
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { viewModel.setSessionSearchQuery(it) },
                    placeholder = { Text("Search sessions...") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyColumn(
                    modifier = Modifier.heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filtered, key = { it.id }) { s ->
                        val isSel = s.id == session?.id
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = if (isSel) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.selectSession(s.id)
                                    showSessionsSheet = false
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(s.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${BotMode.fromId(s.mode).shortLabel} · ${s.messageCount} msgs · ${s.totalTokens} tok",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (allSessions.size > 1) {
                                    IconButton(onClick = { viewModel.deleteSession(s.id) }) {
                                        Icon(Icons.Filled.Delete, contentDescription = "Delete session")
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // Inspector Sheet (Phone)
    if (showInspectorSheet) {
        ModalBottomSheet(
            onDismissRequest = { showInspectorSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Box(modifier = Modifier.heightIn(min = 420.dp, max = 640.dp)) {
                InspectorPanelContent(
                    session = session,
                    messages = messages,
                    rules = rules,
                    systemPrompt = systemPromptDraft,
                    budget = viewModel.computeActiveContextBudget(systemPromptDraft, messages),
                    onAddRule = { kws, rep -> viewModel.addKeywordRule(kws, rep) },
                    onToggleRule = { id, en -> viewModel.toggleKeywordRule(id, en) },
                    onDeleteRule = { id -> viewModel.deleteKeywordRule(id) }
                )
            }
        }
    }

    // Parameters Sheet
    if (showParamsSheet && session != null) {
        var temp by remember(session.id) { mutableFloatStateOf(session.temperature.toFloat()) }
        var maxTok by remember(session.id) { mutableFloatStateOf(session.maxTokens.toFloat()) }
        var memOn by remember(session.id) { mutableStateOf(session.memoryEnabled) }

        ModalBottomSheet(onDismissRequest = { showParamsSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Engine Parameters", style = MaterialTheme.typography.titleLarge)
                Text("Creativity (Temperature): ${String.format(java.util.Locale.US, "%.2f", temp)}")
                Slider(value = temp, onValueChange = { temp = it }, valueRange = 0f..2f)

                Text("Max Output Tokens: ${maxTok.toInt()}")
                Slider(value = maxTok, onValueChange = { maxTok = it }, valueRange = 256f..8192f)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Inject Approved Memories", style = MaterialTheme.typography.titleSmall)
                        Text("Retrieves relevant user-approved facts across sessions.", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = memOn, onCheckedChange = { memOn = it })
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            viewModel.summarizeActiveChatNow()
                            showParamsSheet = false
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Summarize Chat")
                    }
                    Button(
                        onClick = {
                            viewModel.updateSessionConfig(
                                temperature = temp.toDouble(),
                                maxTokens = maxTok.toLong(),
                                memoryEnabled = memOn
                            )
                            showParamsSheet = false
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Save Settings")
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
        }
    }

    // Edit Message Dialog
    if (editingMessage != null) {
        AlertDialog(
            onDismissRequest = { editingMessage = null },
            title = { Text("Edit & Resend Prompt") },
            text = {
                OutlinedTextField(
                    value = editDraft,
                    onValueChange = { editDraft = it },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    val target = editingMessage!!
                    editingMessage = null
                    viewModel.editAndResendUserMessage(target, editDraft)
                }) {
                    Text("Resend")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingMessage = null }) { Text("Cancel") }
            }
        )
    }

    // Offline Full-Text Vault Search Dialog
    if (showVaultSearchDialog) {
        AlertDialog(
            onDismissRequest = { showVaultSearchDialog = false },
            title = { Text("Search Offline Vault") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = vaultSearchQuery,
                        onValueChange = {
                            vaultSearchQuery = it
                            viewModel.searchOfflineVault(it)
                        },
                        placeholder = { Text("Search chats, memories, KB, projects, media...") },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("vault_search_input")
                    )
                    if (vaultSearchQuery.isBlank()) {
                        Text(
                            "100% local full-text search across cached Firestore sessions, messages, memories, knowledge docs, projects, and media.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else if (offlineHits.isEmpty()) {
                        Text(
                            "No local matches for \"$vaultSearchQuery\".",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.heightIn(max = 320.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(offlineHits, key = { "${it.kind.name}_${it.itemId}" }) { hit ->
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            if (hit.kind == OfflineSearchKind.SESSION && hit.sessionId != null) {
                                                viewModel.selectSession(hit.sessionId)
                                                showVaultSearchDialog = false
                                            }
                                        }
                                ) {
                                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            "${hit.kind.label}: ${hit.title}",
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = lab.cyan
                                        )
                                        Text(hit.snippet, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        if (hit.meta.isNotBlank()) {
                                            Text(hit.meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showVaultSearchDialog = false }) { Text("Close") }
            }
        )
    }
}

@Composable
private fun EmptyChatCard(
    mode: BotMode,
    onSelectPrompt: (String) -> Unit
) {
    val lab = LocalLabColors.current
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f), RoundedCornerShape(18.dp))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Active Engine: ${mode.label}",
                style = MaterialTheme.typography.titleMedium,
                color = lab.cyan
            )
            Text(
                text = mode.description + " Try sending \"Hello!\" or \"My name is Sam\" in Rule-Based mode, then switch to Gemini LLM, RAG, or Agent mode to compare.",
                style = MaterialTheme.typography.bodyMedium
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(onClick = { onSelectPrompt("Hello!") }, label = { Text("Hello!") })
                AssistChip(onClick = { onSelectPrompt("What is AI?") }, label = { Text("What is AI?") })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChatMessageBubble(
    message: ChatMessage,
    onSpeak: () -> Unit,
    onStopSpeak: () -> Unit,
    onRegenerate: () -> Unit,
    onEdit: () -> Unit,
    onPinMemory: () -> Unit
) {
    val lab = LocalLabColors.current
    val clipboard = LocalClipboardManager.current
    val uriHandler = LocalUriHandler.current
    val isUser = message.role == "user"
    var showTrace by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (isUser) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surface
            ),
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (isUser) 18.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 18.dp
            ),
            modifier = Modifier
                .widthIn(max = 640.dp)
                .border(
                    1.dp,
                    MaterialTheme.colorScheme.outline.copy(alpha = if (isUser) 0.25f else 0.45f),
                    RoundedCornerShape(18.dp)
                )
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (!isUser && message.sourceBadge.isNotBlank()) {
                    val badgeColor = when (message.sourceBadge) {
                        "RULE_MATCH" -> lab.amber
                        "WEB_VERIFIED", "RAG_GROUNDED" -> lab.emerald
                        "AGENT_TOOLS" -> lab.indigo
                        "ERROR" -> lab.coral
                        else -> lab.cyan
                    }
                    Text(
                        text = message.sourceBadge.replace('_', ' '),
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeColor,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(badgeColor.copy(alpha = 0.14f))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }

                if (message.attachmentNames.isNotEmpty()) {
                    Text(
                        text = "Attachments: ${message.attachmentNames.joinToString(", ")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = lab.cyan
                    )
                }

                if (isUser) {
                    Text(
                        text = message.text,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                } else {
                    MarkdownText(
                        markdown = message.text,
                        textColor = MaterialTheme.colorScheme.onSurface
                    )
                }

                // Citations
                if (message.citations.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        message.citations.forEach { cit ->
                            val idx = cit["index"] ?: "?"
                            val title = cit["title"] ?: "Source"
                            val url = cit["url"] ?: ""
                            AssistChip(
                                onClick = {
                                    if (url.startsWith("https://") || url.startsWith("http://")) {
                                        runCatching { uriHandler.openUri(url) }
                                    }
                                },
                                label = { Text("[$idx] ${title.take(24)}", style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }

                // Agent Steps Accordion
                if (message.agentSteps.isNotEmpty()) {
                    TextButton(
                        onClick = { showTrace = !showTrace },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                    ) {
                        Text(
                            text = if (showTrace) "Hide Agent Execution (${message.agentSteps.size} steps)"
                            else "Inspect Agent Execution (${message.agentSteps.size} steps)",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                    AnimatedVisibility(visible = showTrace) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            message.agentSteps.forEach { st ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                                        .padding(8.dp)
                                ) {
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = "${st["step"]} · [${st["tool"]}] · ${st["status"]} (${st["durationMs"]}ms)",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = lab.indigo
                                        )
                                        Text(
                                            text = st["output"].orEmpty(),
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = JetBrainsMonoFamily
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Metadata + Action Buttons
        Row(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            if (message.meta.isNotBlank()) {
                Text(
                    text = message.meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f, fill = false),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(
                onClick = { clipboard.setText(AnnotatedString(message.text)) },
                modifier = Modifier.minimumInteractiveComponentSize().size(40.dp)
            ) {
                Icon(Icons.Filled.ContentCopy, contentDescription = "Copy", modifier = Modifier.size(16.dp))
            }
            val msgCtx = LocalContext.current
            IconButton(
                onClick = { NexusDeviceBridge.shareText(msgCtx, "NEXUS AI Message", message.text) },
                modifier = Modifier.minimumInteractiveComponentSize().size(40.dp)
            ) {
                Icon(Icons.Filled.Share, contentDescription = "Share message", modifier = Modifier.size(16.dp))
            }
            if (isUser) {
                IconButton(onClick = onEdit, modifier = Modifier.minimumInteractiveComponentSize().size(40.dp)) {
                    Icon(Icons.Filled.Edit, contentDescription = "Edit and resend", modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = onPinMemory, modifier = Modifier.minimumInteractiveComponentSize().size(40.dp)) {
                    Icon(Icons.Filled.BookmarkAdd, contentDescription = "Save to memory", modifier = Modifier.size(16.dp))
                }
            } else {
                IconButton(onClick = onSpeak, modifier = Modifier.minimumInteractiveComponentSize().size(40.dp)) {
                    Icon(Icons.Filled.VolumeUp, contentDescription = "Read aloud", modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = onRegenerate, modifier = Modifier.minimumInteractiveComponentSize().size(40.dp)) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Regenerate", modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
private fun StreamingAssistantBubble(
    text: String,
    steps: List<AgentStepTrace>,
    mode: BotMode
) {
    val lab = LocalLabColors.current
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, lab.cyan.copy(alpha = 0.5f), RoundedCornerShape(18.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = lab.cyan)
                Text("Streaming ${mode.shortLabel}...", style = MaterialTheme.typography.labelMedium, color = lab.cyan)
            }
            if (steps.isNotEmpty()) {
                steps.forEach { s ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("${s.stepNumber}. ${s.title} (${s.toolName})", style = MaterialTheme.typography.bodySmall)
                        Text(
                            s.status.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = when (s.status) {
                                "done" -> lab.emerald
                                "recovered" -> lab.amber
                                "failed" -> lab.coral
                                else -> lab.cyan
                            }
                        )
                    }
                }
            }
            if (text.isNotBlank()) {
                MarkdownText(markdown = "$text ▍")
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun InspectorPanelContent(
    session: ChatSession?,
    messages: List<ChatMessage>,
    rules: List<KeywordRuleDoc>,
    systemPrompt: String,
    budget: com.example.data.model.ContextBudget,
    onAddRule: (String, String) -> Unit,
    onToggleRule: (String, Boolean) -> Unit,
    onDeleteRule: (String) -> Unit
) {
    val lab = LocalLabColors.current
    var tabIndex by remember { mutableIntStateOf(0) }
    var newRuleKeywords by remember { mutableStateOf("") }
    var newRuleReply by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tabIndex) {
            Tab(selected = tabIndex == 0, onClick = { tabIndex = 0 }, text = { Text("Context & Tokens") })
            Tab(selected = tabIndex == 1, onClick = { tabIndex = 1 }, text = { Text("Annotated Code") })
        }

        if (tabIndex == 0) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                ContextBudgetBar(budget = budget)

                val totalChars = (if (session?.mode == BotMode.RULE.id) 0 else systemPrompt.length) +
                    messages.sumOf { it.text.length }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatBox("Turns", messages.size.toString(), Modifier.weight(1f))
                    StatBox("Chars", totalChars.toString(), Modifier.weight(1f))
                    StatBox("Est. Tok", TokenizerEngine.estimateTokens("x".repeat(totalChars)).toString(), Modifier.weight(1f))
                }

                Text("Live Payload Sent to Model", style = MaterialTheme.typography.titleSmall)
                val payloadJson = remember(session?.mode, systemPrompt, messages) {
                    JSONObject().apply {
                        put("mode", session?.mode ?: "rule")
                        put("model", session?.modelId ?: "gemini-4-hydrogen")
                        put(
                            "system_instruction",
                            if (session?.mode == BotMode.RULE.id) "(ignored in Rule-Based mode)" else systemPrompt
                        )
                        put("turn_count", messages.size)
                        put("last_user", messages.lastOrNull { it.role == "user" }?.text?.take(100) ?: "")
                    }.toString(2)
                }
                SyntaxHighlightedCodeBlock(code = payloadJson, language = "json")

                Text("Keyword Rules (Rule-Based Mode)", style = MaterialTheme.typography.titleSmall)
                val displayedRules = rules.ifEmpty { RuleBasedEngine.defaultRules }
                displayedRules.forEach { r ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                            .padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                r.keywords.joinToString(", "),
                                style = MaterialTheme.typography.labelSmall,
                                color = lab.cyan
                            )
                            Text(r.reply, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        if (!r.id.startsWith("default_")) {
                            Switch(checked = r.enabled, onCheckedChange = { onToggleRule(r.id, it) })
                            IconButton(onClick = { onDeleteRule(r.id) }) {
                                Icon(Icons.Filled.Delete, contentDescription = "Delete rule", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }

                // Add custom keyword rule
                OutlinedTextField(
                    value = newRuleKeywords,
                    onValueChange = { newRuleKeywords = it },
                    label = { Text("Keywords (comma-separated)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = newRuleReply,
                    onValueChange = { newRuleReply = it },
                    label = { Text("Rule reply") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        onAddRule(newRuleKeywords, newRuleReply)
                        newRuleKeywords = ""
                        newRuleReply = ""
                    },
                    enabled = newRuleKeywords.isNotBlank() && newRuleReply.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Add Keyword Rule")
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Rule-Based vs. Live Firebase AI Logic", style = MaterialTheme.typography.titleSmall)
                SyntaxHighlightedCodeBlock(
                    code = RuleBasedEngine.ANNOTATED_CODE_SNIPPET,
                    language = "kotlin"
                )
            }
        }
    }
}

@Composable
private fun StatBox(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun readUriToAttachment(
    context: android.content.Context,
    uri: Uri,
    fallbackMime: String?
): PendingAttachment? = NexusDeviceBridge.readUriBounded(
    context = context,
    uri = uri,
    fallbackMime = fallbackMime,
    maxBytes = 20L * 1024L * 1024L
)
