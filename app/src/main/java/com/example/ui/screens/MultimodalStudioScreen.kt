package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ai.LocalImageFilter
import com.example.ai.LocalImageMetadata
import com.example.ai.LocalMediaProcessor
import com.example.android.NexusDeviceBridge
import com.example.data.model.AssistantPersona
import com.example.data.model.ModelCatalog
import com.example.data.model.PendingAttachment
import com.example.data.model.StudioTab
import com.example.data.model.UiState
import com.example.ui.ImageStudioUiState
import com.example.ui.LabViewModel
import com.example.ui.VideoStudioUiState
import com.example.ui.components.MarkdownText
import com.example.ui.theme.LocalLabColors
import java.io.File
import java.util.UUID

@Composable
fun MultimodalStudioScreen(
    viewModel: LabViewModel,
    onSpeakText: (String) -> Unit,
    onStopSpeaking: () -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedTab by remember { mutableStateOf(StudioTab.IMAGE) }

    Column(modifier = modifier.fillMaxSize()) {
        ScrollableTabRow(
            selectedTabIndex = selectedTab.ordinal,
            edgePadding = 12.dp
        ) {
            StudioTab.entries.forEach { tab ->
                val icon = when (tab) {
                    StudioTab.IMAGE -> Icons.Filled.Image
                    StudioTab.VIDEO -> Icons.Filled.Movie
                    StudioTab.MUSIC -> Icons.Filled.MusicNote
                    StudioTab.VOICE -> Icons.Filled.RecordVoiceOver
                }
                Tab(
                    selected = selectedTab == tab,
                    onClick = { selectedTab = tab },
                    text = { Text(tab.label) },
                    icon = { Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.testTag("studio_tab_${tab.name.lowercase()}")
                )
            }
        }

        when (selectedTab) {
            StudioTab.IMAGE -> ImageStudioTab(viewModel = viewModel, modifier = Modifier.weight(1f))
            StudioTab.VIDEO -> VideoStudioTab(viewModel = viewModel, modifier = Modifier.weight(1f))
            StudioTab.MUSIC -> MusicAudioStudioTab(viewModel = viewModel, modifier = Modifier.weight(1f))
            StudioTab.VOICE -> VoiceStudioTab(
                viewModel = viewModel,
                onSpeakText = onSpeakText,
                onStopSpeaking = onStopSpeaking,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun ImageStudioTab(
    viewModel: LabViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lab = LocalLabColors.current
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val studioState by viewModel.studio.imageStudioState.collectAsStateWithLifecycle()
    val understandText by viewModel.studio.imageUnderstandText.collectAsStateWithLifecycle()
    val understandLoading by viewModel.studio.imageUnderstandLoading.collectAsStateWithLifecycle()
    val selectedModelId by viewModel.studio.selectedImageModelId.collectAsStateWithLifecycle()
    val mediaItemsState by viewModel.mediaItemsState.collectAsStateWithLifecycle()
    val imageHistory = (mediaItemsState as? UiState.Success)?.data.orEmpty().filter { it.mediaType == "image" }

    var prompt by remember { mutableStateOf("") }
    var referenceAttachment by remember { mutableStateOf<PendingAttachment?>(null) }
    var referenceBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var imageMetadata by remember { mutableStateOf<LocalImageMetadata?>(null) }
    var selectedFilter by remember { mutableStateOf(LocalImageFilter.ORIGINAL) }
    var cropSquare by remember { mutableStateOf(false) }
    var resize1024 by remember { mutableStateOf(false) }
    var pendingCameraFile by remember { mutableStateOf<File?>(null) }

    val processedBitmap = remember(referenceBitmap, selectedFilter, cropSquare, resize1024) {
        val base = referenceBitmap ?: return@remember null
        var working = if (cropSquare) LocalMediaProcessor.cropCenterSquare(base) else base
        if (resize1024) working = LocalMediaProcessor.resizeMaxDim(working, 1024)
        LocalMediaProcessor.applyFilter(working, selectedFilter)
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            readStudioUri(context, uri, "image/*")?.let { att ->
                referenceAttachment = att
                referenceBitmap = LocalMediaProcessor.decodeSampledBitmap(att.bytes, 1280)
                imageMetadata = LocalMediaProcessor.inspectImageMetadata(att.bytes, att.mimeType)
                selectedFilter = LocalImageFilter.ORIGINAL
                cropSquare = false
                resize1024 = false
            }
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val file = pendingCameraFile
        if (ok && file != null && file.exists() && file.length() <= 20_000_000L) {
            val bytes = file.readBytes()
            val bmp = LocalMediaProcessor.decodeSampledBitmap(bytes, 1280)
            referenceBitmap = bmp
            imageMetadata = LocalMediaProcessor.inspectImageMetadata(bytes, "image/jpeg")
            selectedFilter = LocalImageFilter.ORIGINAL
            cropSquare = false
            resize1024 = false
            referenceAttachment = PendingAttachment(
                id = UUID.randomUUID().toString(),
                displayName = file.name,
                mimeType = "image/jpeg",
                sizeBytes = bytes.size.toLong(),
                bytes = bytes
            )
        }
    }

    val camPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            val (uri, file) = NexusDeviceBridge.createCameraPhotoUri(context)
            pendingCameraFile = file
            cameraLauncher.launch(uri)
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("NEXUS Image Studio", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "On-Device Bitmap DSP & Metadata Inspector (100% offline) + Cloud Gemini Vision / Nano Banana Synthesis (Blaze & Free-Only OFF).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            modifier = Modifier.weight(1f).testTag("studio_pick_image_button")
                        ) {
                            Icon(Icons.Filled.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Gallery")
                        }
                        OutlinedButton(
                            onClick = {
                                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                                if (granted) {
                                    val (uri, file) = NexusDeviceBridge.createCameraPhotoUri(context)
                                    pendingCameraFile = file
                                    cameraLauncher.launch(uri)
                                } else {
                                    camPermissionLauncher.launch(Manifest.permission.CAMERA)
                                }
                            },
                            modifier = Modifier.weight(1f).testTag("studio_camera_button")
                        ) {
                            Icon(Icons.Filled.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Camera")
                        }
                    }

                    val previewBmp = processedBitmap
                    if (previewBmp != null) {
                        Image(
                            bitmap = previewBmp.asImageBitmap(),
                            contentDescription = "On-device processed image preview",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(200.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                        )
                        imageMetadata?.let { meta ->
                            Text(
                                "On-Device Inspector: ${meta.width}x${meta.height} · ${meta.megapixels} · ${meta.sizeKb}KB · ${meta.mimeType}",
                                style = MaterialTheme.typography.labelSmall,
                                color = lab.cyan
                            )
                        }
                        Text("On-Device Bitmap DSP Filters (Works Offline)", style = MaterialTheme.typography.labelMedium, color = lab.emerald)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            LocalImageFilter.entries.forEach { f ->
                                FilterChip(
                                    selected = selectedFilter == f,
                                    onClick = { selectedFilter = f },
                                    label = { Text(f.label) }
                                )
                            }
                            FilterChip(
                                selected = cropSquare,
                                onClick = { cropSquare = !cropSquare },
                                leadingIcon = { Icon(Icons.Filled.Crop, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                label = { Text("Crop 1:1") }
                            )
                            FilterChip(
                                selected = resize1024,
                                onClick = { resize1024 = !resize1024 },
                                label = { Text("Max 1024px") }
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    viewModel.studio.saveEditedBitmapToPrivateLibrary(
                                        bitmap = previewBmp,
                                        title = referenceAttachment?.displayName ?: "local_edit",
                                        filterLabel = selectedFilter.label
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Save Edit")
                            }
                            OutlinedButton(
                                onClick = {
                                    viewModel.studio.exportBitmapToGallery(
                                        previewBmp,
                                        (referenceAttachment?.displayName ?: "nexus_edit").substringBeforeLast('.')
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Gallery")
                            }
                            OutlinedButton(
                                onClick = {
                                    referenceAttachment = null
                                    referenceBitmap = null
                                    imageMetadata = null
                                },
                                modifier = Modifier.weight(0.75f)
                            ) {
                                Text("Clear")
                            }
                        }
                    }

                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        label = { Text("Cloud Prompt (describe analysis or Nano Banana edit)") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth().testTag("studio_image_prompt_input")
                    )

                    Text("Cloud Nano Banana Model", style = MaterialTheme.typography.labelMedium, color = lab.cyan)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ModelCatalog.imageModels.forEach { spec ->
                            FilterChip(
                                selected = selectedModelId == spec.id,
                                onClick = { viewModel.studio.selectStudioImageModel(spec.id) },
                                label = { Text(spec.displayName) }
                            )
                        }
                    }

                    if (prefs.freeTierOnly) {
                        Text(
                            "Free-Only Safeguard is ON: On-device editor & Vision Understanding are active; Nano Banana synthesis is guarded until disabled in Connection Center.",
                            style = MaterialTheme.typography.bodySmall,
                            color = lab.amber
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val att = referenceAttachment
                                if (att != null) viewModel.studio.analyzeStudioImage(prompt, att)
                            },
                            enabled = referenceAttachment != null && !understandLoading,
                            modifier = Modifier.weight(1f).testTag("studio_analyze_image_button")
                        ) {
                            Text(if (understandLoading) "Analyzing..." else "Understand")
                        }
                        Button(
                            onClick = {
                                viewModel.studio.generateOrEditStudioImage(prompt, processedBitmap ?: referenceBitmap)
                            },
                            enabled = studioState !is ImageStudioUiState.Loading && prompt.isNotBlank(),
                            modifier = Modifier.weight(1f).testTag("studio_generate_image_button")
                        ) {
                            Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (referenceBitmap != null) "Edit Image" else "Generate")
                        }
                    }
                }
            }
        }

        if (understandText.isNotBlank()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Vision Analysis", style = MaterialTheme.typography.titleSmall, color = lab.emerald)
                        MarkdownText(markdown = understandText)
                    }
                }
            }
        }

        item {
            when (val st = studioState) {
                is ImageStudioUiState.Idle -> {}
                is ImageStudioUiState.Loading -> {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator()
                            Text("Generating image with Nano Banana (may take 30-60s)...")
                        }
                    }
                }
                is ImageStudioUiState.Error -> {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.14f)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = st.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
                is ImageStudioUiState.Success -> {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "${st.modelUsed} · ${st.latencyMs}ms",
                                style = MaterialTheme.typography.labelMedium,
                                color = lab.emerald
                            )
                            Image(
                                bitmap = st.bitmap.asImageBitmap(),
                                contentDescription = "Generated studio image",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(260.dp)
                                    .clip(RoundedCornerShape(12.dp))
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { viewModel.studio.exportBitmapToGallery(st.bitmap, prompt.ifBlank { "nexus_studio" }) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Save Gallery")
                                }
                                OutlinedButton(
                                    onClick = {
                                        NexusDeviceBridge.shareFile(context, File(st.localFilePath), "image/png", "NEXUS Studio Image")
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Share")
                                }
                            }
                        }
                    }
                }
            }
        }

        if (imageHistory.isNotEmpty()) {
            item {
                Text("Studio Image History", style = MaterialTheme.typography.titleSmall)
            }
            items(imageHistory, key = { it.id }) { item ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.title, style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${item.providerId} · ${item.syncStatus}${if (item.storageRef.startsWith("nexus://")) " · synced" else ""}",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        val f = File(item.localPath)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (f.exists() && !item.storageRef.startsWith("nexus://")) {
                                OutlinedButton(onClick = { viewModel.studio.uploadSyncedMediaItem(item) }) {
                                    Text("Upload")
                                }
                            } else if (!f.exists() && item.storageRef.startsWith("nexus://")) {
                                OutlinedButton(onClick = { viewModel.studio.downloadSyncedMediaItem(item) }) {
                                    Text("Download")
                                }
                            }
                            if (f.exists()) {
                                OutlinedButton(onClick = { NexusDeviceBridge.shareFile(context, f, item.mimeType, item.title) }) {
                                    Text("Share")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoStudioTab(
    viewModel: LabViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lab = LocalLabColors.current
    val videoState by viewModel.studio.videoStudioState.collectAsStateWithLifecycle()
    val localPreview by viewModel.studio.localVideoPreview.collectAsStateWithLifecycle()
    val mediaItemsState by viewModel.mediaItemsState.collectAsStateWithLifecycle()
    val videoHistory = (mediaItemsState as? UiState.Success)?.data.orEmpty().filter { it.mediaType == "video" }

    var selectedVideo by remember { mutableStateOf<PendingAttachment?>(null) }
    var focusPrompt by remember { mutableStateOf("Summarize events, transcribe speech, and build a scene storyboard.") }

    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            selectedVideo = readStudioUri(context, uri, "video/mp4")
            viewModel.studio.inspectVideoLocally(uri)
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("NEXUS Video Studio", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "On-device MediaMetadataRetriever extracts local keyframes & resolution offline; optional Cloud Gemini builds transcripts & scene storyboards (up to 20MB).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = { videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) },
                        modifier = Modifier.fillMaxWidth().testTag("studio_pick_video_button")
                    ) {
                        Icon(Icons.Filled.Movie, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(selectedVideo?.let { "${it.displayName} (${it.sizeBytes / 1024}KB)" } ?: "Pick Video Clip (Photo Picker)")
                    }
                    localPreview?.let { preview ->
                        Text(
                            "On-Device Frame Inspector: ${preview.width}x${preview.height} · ${String.format(java.util.Locale.US, "%.1fs", preview.durationMs / 1000.0)} · ${preview.keyframes.size} keyframes",
                            style = MaterialTheme.typography.labelSmall,
                            color = lab.emerald
                        )
                        if (preview.keyframes.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(preview.keyframes.size) { idx ->
                                    Image(
                                        bitmap = preview.keyframes[idx].asImageBitmap(),
                                        contentDescription = "Local video keyframe ${idx + 1}",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .width(120.dp)
                                            .height(74.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(MaterialTheme.colorScheme.surfaceVariant)
                                    )
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = focusPrompt,
                        onValueChange = { focusPrompt = it },
                        label = { Text("Cloud Analysis & Storyboard Focus") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            selectedVideo?.let { viewModel.studio.analyzeVideoAttachment(it, focusPrompt) }
                        },
                        enabled = selectedVideo != null && videoState !is VideoStudioUiState.Loading,
                        modifier = Modifier.fillMaxWidth().testTag("studio_analyze_video_button")
                    ) {
                        Text(if (videoState is VideoStudioUiState.Loading) "Analyzing Video..." else "Analyze Video & Build Storyboard (Cloud)")
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = lab.amber.copy(alpha = 0.12f)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(modifier = Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Info, contentDescription = null, tint = lab.amber)
                    Text(
                        "Transparency Notice: Cloud video synthesis is not supported in Firebase AI Logic. Local keyframe inspection works offline; cloud video understanding runs when online.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        item {
            when (val st = videoState) {
                is VideoStudioUiState.Idle -> {}
                is VideoStudioUiState.Loading -> CircularProgressIndicator()
                is VideoStudioUiState.Error -> Text(st.message, color = MaterialTheme.colorScheme.error)
                is VideoStudioUiState.Success -> {
                    val rep = st.report
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Executive Summary (${rep.latencyMs}ms)", style = MaterialTheme.typography.titleSmall, color = lab.cyan)
                                Text(rep.summary, style = MaterialTheme.typography.bodyMedium)
                                if (rep.transcript.isNotBlank()) {
                                    Text("Transcript", style = MaterialTheme.typography.titleSmall, color = lab.emerald)
                                    Text(rep.transcript, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                        Text("Storyboard Scenes (${rep.scenes.size})", style = MaterialTheme.typography.titleSmall)
                        rep.scenes.forEach { sc ->
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(sc.timestampRange, style = MaterialTheme.typography.labelMedium, color = lab.indigo)
                                    Text(sc.visualSummary, style = MaterialTheme.typography.bodySmall)
                                    if (sc.transcriptSnippet.isNotBlank()) {
                                        Text("\"${sc.transcriptSnippet}\"", style = MaterialTheme.typography.bodySmall, color = lab.mutedText)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (videoHistory.isNotEmpty()) {
            item {
                Text("Analyzed Video Library (${videoHistory.size})", style = MaterialTheme.typography.titleSmall)
            }
            items(videoHistory, key = { it.id }) { item ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(item.title, style = MaterialTheme.typography.titleSmall)
                        Text(
                            "${item.providerId} · ${item.syncStatus}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MusicAudioStudioTab(
    viewModel: LabViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lab = LocalLabColors.current
    val state by viewModel.studio.musicAudioState.collectAsStateWithLifecycle()
    val mediaItemsState by viewModel.mediaItemsState.collectAsStateWithLifecycle()
    val audioHistory = (mediaItemsState as? UiState.Success)?.data.orEmpty().filter { it.mediaType == "audio" }

    var gainSlider by remember { mutableFloatStateOf(1.2f) }
    var fadeInMs by remember { mutableFloatStateOf(200f) }
    var fadeOutMs by remember { mutableFloatStateOf(300f) }
    var uploadedAudio by remember { mutableStateOf<PendingAttachment?>(null) }
    var musicConcept by remember { mutableStateOf("") }
    var musicGenre by remember { mutableStateOf("Synthwave") }
    var musicMood by remember { mutableStateOf("Uplifting") }
    var musicBpm by remember { mutableIntStateOf(118) }

    val micPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.studio.startWavRecording()
    }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) uploadedAudio = readStudioUri(context, uri, "audio/*")
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("On-Device WAV Recorder & PCM DSP Editor", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                if (state.isRecording) {
                                    viewModel.studio.stopWavRecording()
                                } else {
                                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                    if (granted) viewModel.studio.startWavRecording()
                                    else micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (state.isRecording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                            ),
                            modifier = Modifier.weight(1f).testTag("studio_wav_record_button")
                        ) {
                            Icon(if (state.isRecording) Icons.Filled.Stop else Icons.Filled.Mic, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(if (state.isRecording) "Stop Rec" else "Record WAV")
                        }
                        val recPath = state.recordedFilePath
                        OutlinedButton(
                            onClick = {
                                if (state.playingFilePath != null) viewModel.studio.stopAudioPlayback()
                                else if (recPath != null) viewModel.studio.playAudioPath(recPath)
                            },
                            enabled = recPath != null && !state.isRecording,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(if (state.playingFilePath != null) Icons.Filled.Stop else Icons.Filled.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(if (state.playingFilePath != null) "Stop Play" else "Play WAV")
                        }
                    }

                    if (state.recordedFilePath != null) {
                        Text(
                            "Active WAV: ${File(state.recordedFilePath!!).name} (${state.recordedDurationMs}ms)",
                            style = MaterialTheme.typography.labelMedium,
                            color = lab.emerald
                        )
                        if (state.waveformBars.isNotEmpty()) {
                            val barColor = lab.cyan
                            val peakColor = lab.emerald
                            Canvas(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(56.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                            ) {
                                val bars = state.waveformBars
                                val count = bars.size.coerceAtLeast(1)
                                val slotW = size.width / count.toFloat()
                                val barW = (slotW * 0.65f).coerceAtLeast(2f)
                                bars.forEachIndexed { idx, amp ->
                                    val clamped = amp.coerceIn(0.05f, 1f)
                                    val barH = size.height * clamped
                                    val top = (size.height - barH) / 2f
                                    drawRoundRect(
                                        color = if (clamped > 0.85f) peakColor else barColor,
                                        topLeft = Offset(idx * slotW, top),
                                        size = Size(barW, barH),
                                        cornerRadius = CornerRadius(3f, 3f)
                                    )
                                }
                            }
                        }
                        state.audioStats?.let { st ->
                            Text(
                                "${st.sampleRateHz}Hz PCM · Peak ${String.format(java.util.Locale.US, "%.1f", st.peakDbfs)} dBFS · RMS ${String.format(java.util.Locale.US, "%.1f", st.rmsDbfs)} dBFS · Clips: ${st.clippedSamples}",
                                style = MaterialTheme.typography.labelSmall,
                                color = lab.cyan
                            )
                        }
                        Text("Gain Multiplier: ${String.format(java.util.Locale.US, "%.2fx", gainSlider)}", style = MaterialTheme.typography.bodySmall)
                        Slider(value = gainSlider, onValueChange = { gainSlider = it }, valueRange = 0.2f..2.5f)
                        Text("Fade In: ${fadeInMs.toInt()}ms · Fade Out: ${fadeOutMs.toInt()}ms", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Slider(value = fadeInMs, onValueChange = { fadeInMs = it }, valueRange = 0f..1500f, modifier = Modifier.weight(1f))
                            Slider(value = fadeOutMs, onValueChange = { fadeOutMs = it }, valueRange = 0f..1500f, modifier = Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = { viewModel.studio.applyAudioAutoNormalize() },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Auto-Norm", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = { viewModel.studio.applyAudioTrimSilence() },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Trim Silence", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = { viewModel.studio.applyAudioReverse() },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Filled.Replay, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Reverse", maxLines = 1)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    viewModel.studio.applyAudioEdit(0L, 0L, gainSlider, fadeInMs.toLong(), fadeOutMs.toLong())
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Apply Gain/Fade")
                            }
                            OutlinedButton(
                                onClick = {
                                    NexusDeviceBridge.shareFile(context, File(state.recordedFilePath!!), "audio/wav", "NEXUS Recording")
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Share WAV")
                            }
                        }
                    }

                    if (state.error != null) {
                        Text(state.error.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Audio Transcription & Music Analysis", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { audioPicker.launch(arrayOf("audio/*")) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.AudioFile, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(uploadedAudio?.displayName ?: "Pick Audio")
                        }
                        Button(
                            onClick = {
                                val up = uploadedAudio
                                val rec = state.recordedFilePath?.let { File(it) }
                                when {
                                    up != null -> viewModel.studio.analyzeAudioBytes(up.bytes, up.mimeType, up.displayName, "")
                                    rec != null && rec.exists() && rec.length() <= 20_000_000L ->
                                        viewModel.studio.analyzeAudioBytes(rec.readBytes(), "audio/wav", rec.name, "")
                                }
                            },
                            enabled = !state.isAnalyzing && (uploadedAudio != null || state.recordedFilePath != null),
                            modifier = Modifier.weight(1f).testTag("studio_analyze_audio_button")
                        ) {
                            Text(if (state.isAnalyzing) "Analyzing..." else "Analyze Audio")
                        }
                    }
                    state.analysisReport?.let { rep ->
                        Text("Mood/Style: ${rep.moodAndStyle} · ${rep.estimatedBpmAndKey}", style = MaterialTheme.typography.labelMedium, color = lab.cyan)
                        Text("Instrumentation: ${rep.instrumentation}", style = MaterialTheme.typography.bodySmall)
                        Text("Transcript: ${rep.transcript}", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Music Prompt & Arrangement Builder", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Cloud music waveform generation is unavailable in Firebase AI Logic; generate DAW-ready prompts, chord specs, and mix timelines here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = musicConcept,
                        onValueChange = { musicConcept = it },
                        label = { Text("Musical idea or scene (e.g. Cyberpunk rain chase)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = musicGenre, onValueChange = { musicGenre = it }, label = { Text("Genre") }, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = musicMood, onValueChange = { musicMood = it }, label = { Text("Mood") }, modifier = Modifier.weight(1f))
                    }
                    Text("Target BPM: $musicBpm", style = MaterialTheme.typography.bodySmall)
                    Slider(value = musicBpm.toFloat(), onValueChange = { musicBpm = it.toInt() }, valueRange = 60f..180f)
                    Button(
                        onClick = { viewModel.studio.generateMusicPromptSheet(musicConcept, musicGenre, musicMood, musicBpm) },
                        enabled = !state.musicPromptLoading && musicConcept.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.GraphicEq, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (state.musicPromptLoading) "Composing Sheet..." else "Build Production Prompt Sheet")
                    }
                    if (state.musicPromptSheet.isNotBlank()) {
                        MarkdownText(markdown = state.musicPromptSheet)
                    }
                }
            }
        }

        if (audioHistory.isNotEmpty()) {
            item {
                Text("Offline Saved Audio Library (${audioHistory.size})", style = MaterialTheme.typography.titleSmall)
            }
            items(audioHistory, key = { it.id }) { item ->
                val f = File(item.localPath)
                if (item.localPath.isNotBlank() && f.exists()) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(item.title, style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${item.durationMs}ms · ${item.providerId} · ${item.prompt}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        if (state.playingFilePath == item.localPath) viewModel.studio.stopAudioPlayback()
                                        else viewModel.studio.playAudioPath(item.localPath)
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(if (state.playingFilePath == item.localPath) "Stop" else "Play")
                                }
                                OutlinedButton(
                                    onClick = { viewModel.studio.loadExistingWavFile(item.localPath) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Load DSP")
                                }
                                OutlinedButton(
                                    onClick = { NexusDeviceBridge.shareFile(context, f, item.mimeType, item.title) },
                                    modifier = Modifier.weight(0.9f)
                                ) {
                                    Text("Share")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceStudioTab(
    viewModel: LabViewModel,
    onSpeakText: (String) -> Unit,
    onStopSpeaking: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lab = LocalLabColors.current
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val voiceState by viewModel.studio.voiceStudioState.collectAsStateWithLifecycle()
    val connectivity by viewModel.connectivityStatus.collectAsStateWithLifecycle()
    var selectedPersona by remember { mutableStateOf(AssistantPersona.TUTOR) }

    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                viewModel.studio.processVoiceTurn(spoken, selectedPersona.systemPrompt) { reply ->
                    onSpeakText(reply)
                }
            }
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to NEXUS AI (${selectedPersona.label})")
            }
            runCatching { speechLauncher.launch(intent) }
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("NEXUS Voice Studio", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = if (connectivity.isOnline) "Cloud + Offline Fallback" else "Offline Rule Fallback",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (connectivity.isOnline) lab.emerald else lab.amber
                        )
                    }
                    Text("Persona for Voice Loop", style = MaterialTheme.typography.labelMedium, color = lab.cyan)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AssistantPersona.entries.forEach { p ->
                            FilterChip(
                                selected = selectedPersona == p,
                                onClick = { selectedPersona = p },
                                label = { Text(p.label) }
                            )
                        }
                    }
                    Text("Quick Spoken Test Commands (Works Online & Offline)", style = MaterialTheme.typography.labelMedium, color = lab.emerald)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("What is AI?", "Calculate 25 * 48", "Help").forEach { cmd ->
                            OutlinedButton(
                                onClick = {
                                    viewModel.studio.processVoiceTurn(cmd, selectedPersona.systemPrompt) { reply ->
                                        onSpeakText(reply)
                                    }
                                },
                                enabled = !voiceState.isProcessing
                            ) {
                                Text(cmd)
                            }
                        }
                    }
                    Text("TTS Speed: ${String.format(java.util.Locale.US, "%.2fx", prefs.voiceSpeed)}", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = prefs.voiceSpeed,
                        onValueChange = { viewModel.setVoiceParams(it, prefs.voicePitch) },
                        valueRange = 0.6f..1.8f
                    )
                    Text("TTS Pitch: ${String.format(java.util.Locale.US, "%.2fx", prefs.voicePitch)}", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = prefs.voicePitch,
                        onValueChange = { viewModel.setVoiceParams(prefs.voiceSpeed, it) },
                        valueRange = 0.7f..1.5f
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Hands-Free Continuous Voice Prompt", style = MaterialTheme.typography.titleSmall)
                            Text("Keep mic ready for rapid conversational turns.", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(
                            checked = voiceState.handsFreeLoopEnabled,
                            onCheckedChange = { viewModel.studio.toggleVoiceLoop(it) }
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                if (granted) {
                                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                        putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to NEXUS AI")
                                    }
                                    runCatching { speechLauncher.launch(intent) }
                                } else {
                                    micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                            enabled = !voiceState.isProcessing,
                            modifier = Modifier.weight(1f).testTag("voice_studio_speak_button")
                        ) {
                            Icon(Icons.Filled.Mic, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(if (voiceState.isProcessing) "Thinking..." else "Speak to NEXUS")
                        }
                        OutlinedButton(
                            onClick = onStopSpeaking,
                            modifier = Modifier.weight(0.6f)
                        ) {
                            Icon(Icons.Filled.Stop, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Mute")
                        }
                    }
                }
            }
        }

        if (voiceState.lastUserTranscript.isNotBlank() || voiceState.lastAssistantReply.isNotBlank()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("You said:", style = MaterialTheme.typography.labelMedium, color = lab.cyan)
                        Text(voiceState.lastUserTranscript, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "${if (voiceState.isOfflineFallback) "On-Device Rule Reply" else "NEXUS Cloud Reply"} (${voiceState.lastLatencyMs}ms):",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (voiceState.isOfflineFallback) lab.amber else lab.emerald
                        )
                        MarkdownText(markdown = voiceState.lastAssistantReply)
                    }
                }
            }
        }
        if (voiceState.error != null) {
            item {
                Text(voiceState.error.orEmpty(), color = lab.amber, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (voiceState.history.size > 1) {
            item {
                Text("Recent Voice Session Turns (${voiceState.history.size})", style = MaterialTheme.typography.titleSmall)
            }
            items(voiceState.history) { (q, a) ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("You: $q", style = MaterialTheme.typography.labelMedium, color = lab.cyan)
                        Text(a, style = MaterialTheme.typography.bodySmall, maxLines = 3)
                    }
                }
            }
        }
    }
}

private fun readStudioUri(context: Context, uri: Uri, fallbackMime: String): PendingAttachment? =
    NexusDeviceBridge.readUriBounded(
        context = context,
        uri = uri,
        fallbackMime = fallbackMime,
        maxBytes = 20L * 1024L * 1024L
    )
