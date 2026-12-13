package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.android.NexusDeviceBridge
import com.example.data.model.IntegrationCheckStatus
import com.example.data.model.UiState
import com.example.ui.LabViewModel
import com.example.ui.theme.LocalLabColors

@Composable
fun ProjectsAndSyncScreen(
    viewModel: LabViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lab = LocalLabColors.current
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val projectsState by viewModel.projectsState.collectAsStateWithLifecycle()
    val offlineQueue by viewModel.studio.offlineQueue.collectAsStateWithLifecycle()
    val syncConflicts by viewModel.studio.syncConflicts.collectAsStateWithLifecycle()
    val isSyncing by viewModel.studio.isSyncing.collectAsStateWithLifecycle()
    val syncReport by viewModel.studio.lastSyncReport.collectAsStateWithLifecycle()
    val readiness by viewModel.studio.backendReadiness.collectAsStateWithLifecycle()
    val integrationState by viewModel.studio.integrationSuiteState.collectAsStateWithLifecycle()
    val connectivity by viewModel.connectivityStatus.collectAsStateWithLifecycle()

    val projects = (projectsState as? UiState.Success)?.data.orEmpty()

    var projName by remember { mutableStateOf("") }
    var projDesc by remember { mutableStateOf("") }
    var projTags by remember { mutableStateOf("android, nexus") }
    val pendingFiles = remember { mutableStateListOf<Map<String, Any>>() }
    var syncUrlDraft by remember(prefs.crossPlatformSyncUrl) { mutableStateOf(prefs.crossPlatformSyncUrl) }

    val attachFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                val resolver = context.contentResolver
                val mime = resolver.getType(uri) ?: "application/octet-stream"
                var name = "file"
                var size = 0L
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val nIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sIdx = c.getColumnIndex(OpenableColumns.SIZE)
                        if (nIdx >= 0) name = c.getString(nIdx) ?: name
                        if (sIdx >= 0) size = c.getLong(sIdx)
                    }
                }
                pendingFiles.add(
                    mapOf(
                        "name" to name.take(120),
                        "mimeType" to mime.take(80),
                        "sizeBytes" to size.coerceAtLeast(0L)
                    )
                )
            }
        }
    }

    val exportBundleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            val bundle = viewModel.exportFullEcosystemBundleJson()
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(bundle.toByteArray()) }
            }
        }
    }

    val importBundleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val att = NexusDeviceBridge.readUriBounded(
                context = context,
                uri = uri,
                fallbackMime = "application/json",
                maxBytes = 2L * 1024L * 1024L
            )
            if (att != null) {
                viewModel.studio.importEcosystemBundle(String(att.bytes, Charsets.UTF_8))
            }
        }
    }

    val notifPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        viewModel.setNotificationsEnabled(granted)
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Create Project Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.Folder, contentDescription = null, tint = lab.cyan)
                        Text("NEXUS Projects & File Metadata", style = MaterialTheme.typography.titleMedium)
                    }
                    OutlinedTextField(
                        value = projName,
                        onValueChange = { projName = it },
                        label = { Text("Project Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("project_name_input")
                    )
                    OutlinedTextField(
                        value = projDesc,
                        onValueChange = { projDesc = it },
                        label = { Text("Notes / Architecture Summary") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = projTags,
                        onValueChange = { projTags = it },
                        label = { Text("Tags (comma-separated)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (pendingFiles.isNotEmpty()) {
                        Text(
                            "Attached files: ${pendingFiles.joinToString { it["name"].toString() }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = lab.emerald
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { attachFileLauncher.launch(arrayOf("*/*")) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.AttachFile, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Attach File")
                        }
                        Button(
                            onClick = {
                                viewModel.studio.createProject(projName, projDesc, projTags, pendingFiles.toList())
                                projName = ""
                                projDesc = ""
                                pendingFiles.clear()
                            },
                            enabled = projName.isNotBlank(),
                            modifier = Modifier.weight(1f).testTag("create_project_button")
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Save Project")
                        }
                    }
                }
            }
        }

        // 2. Ecosystem Bundle JSON v1.0 Export/Import
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Cross-Platform JSON v1.0 Bundle (Web + Windows Compatible)", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Export or import NEXUS ecosystem bundles containing conversations, approved memories, projects, and studio media metadata.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { exportBundleLauncher.launch("nexus_ecosystem_v1.json") },
                            modifier = Modifier.weight(1f).testTag("export_ecosystem_button")
                        ) {
                            Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Export")
                        }
                        OutlinedButton(
                            onClick = { importBundleLauncher.launch(arrayOf("application/json")) },
                            modifier = Modifier.weight(1f).testTag("import_ecosystem_button")
                        ) {
                            Icon(Icons.Filled.Upload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Import")
                        }
                        OutlinedButton(
                            onClick = {
                                NexusDeviceBridge.shareText(
                                    context,
                                    "NEXUS AI Ecosystem Bundle",
                                    viewModel.exportFullEcosystemBundleJson()
                                )
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Share")
                        }
                    }
                }
            }
        }

        // 3. Cross-Platform HTTPS Sync + Offline Queue + WorkManager
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.CloudSync, contentDescription = null, tint = lab.indigo)
                        Text("Optional Sync Server & WorkManager", style = MaterialTheme.typography.titleMedium)
                    }
                    val netColor = if (connectivity.isOnline) lab.emerald else lab.amber
                    Text(
                        text = if (connectivity.isOnline) {
                            "Network: ${connectivity.transportLabel}${if (connectivity.isMetered) " (Metered)" else ""} · Auto-retry armed"
                        } else {
                            "Offline Mode · ${offlineQueue.size} queued operation(s) will auto-sync on reconnect"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = netColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(netColor.copy(alpha = 0.12f))
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                    OutlinedTextField(
                        value = syncUrlDraft,
                        onValueChange = { syncUrlDraft = it },
                        label = { Text("HTTPS NEXUS Sync Server URL (Optional)") },
                        placeholder = { Text("https://sync.example.com") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("sync_url_input")
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { viewModel.studio.saveSyncEndpointUrl(syncUrlDraft) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Save Endpoint")
                        }
                        Button(
                            onClick = { viewModel.studio.runManualSyncNow() },
                            enabled = !isSyncing,
                            modifier = Modifier.weight(1f).testTag("run_sync_now_button")
                        ) {
                            if (isSyncing) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            } else {
                                Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Sync Now (${offlineQueue.size})")
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Periodic Background Sync (WorkManager)", style = MaterialTheme.typography.titleSmall)
                            Text("Runs every 6h on unmetered/connected network.", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(
                            checked = prefs.autoBackgroundSync,
                            onCheckedChange = { enabled ->
                                viewModel.setAutoBackgroundSync(enabled)
                                if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                                    if (!granted) notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            }
                        )
                    }
                    Text(
                        "Status: $syncReport · Offline Queue: ${offlineQueue.size} op(s)",
                        style = MaterialTheme.typography.bodySmall,
                        color = lab.cyan
                    )
                    if (prefs.lastSyncWatermarkIso.isNotBlank()) {
                        Text(
                            "Watermark: ${prefs.lastSyncWatermarkIso}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    readiness?.let { r ->
                        val rColor = if (r.isEnabled) lab.emerald else lab.amber
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(rColor.copy(alpha = 0.1f))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                "Readiness Gate: ${if (r.isEnabled) "ENABLED" else "DISABLED (Standalone Active)"} · Health=${r.healthOk} · Auth=${r.authOk}",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = rColor
                            )
                            r.missingConfigurations.forEach { miss ->
                                Text("• Missing: $miss", style = MaterialTheme.typography.bodySmall, color = rColor)
                            }
                        }
                    }
                }
            }
        }

        // 4. Stage 3 Live Integration Test Mode
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.Science, contentDescription = null, tint = lab.emerald)
                        Text("Stage 3 Integration Test Mode", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        "Verifies real live endpoints (/health, /providers, /sync/pull, /sync/push, /media, SHA-256, 409 conflicts, and offline queue recovery) without fabricating success.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = { viewModel.studio.runStage3IntegrationTestSuite() },
                        enabled = !integrationState.isRunning,
                        modifier = Modifier.fillMaxWidth().testTag("run_integration_suite_button")
                    ) {
                        if (integrationState.isRunning) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            Spacer(Modifier.width(8.dp))
                            Text("Running Live Stage 3 Suite...")
                        } else {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Run Stage 3 Integration Test Suite")
                        }
                    }

                    if (integrationState.checks.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            integrationState.checks.forEach { chk ->
                                val statusColor = when (chk.status) {
                                    IntegrationCheckStatus.PASSED -> lab.emerald
                                    IntegrationCheckStatus.FAILED -> lab.coral
                                    IntegrationCheckStatus.BLOCKED -> lab.amber
                                    IntegrationCheckStatus.RUNNING -> lab.cyan
                                    IntegrationCheckStatus.PENDING -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                val icon = when (chk.status) {
                                    IntegrationCheckStatus.PASSED -> Icons.Filled.CheckCircle
                                    IntegrationCheckStatus.FAILED -> Icons.Filled.Error
                                    IntegrationCheckStatus.BLOCKED -> Icons.Filled.Warning
                                    IntegrationCheckStatus.RUNNING -> Icons.Filled.Sync
                                    IntegrationCheckStatus.PENDING -> Icons.Filled.HourglassTop
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(statusColor.copy(alpha = 0.08f))
                                        .padding(8.dp),
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(icon, contentDescription = chk.status.label, tint = statusColor, modifier = Modifier.size(16.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(chk.name, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold))
                                            Text(
                                                "${chk.status.label}${if (chk.latencyMs > 0) " (${chk.latencyMs}ms)" else ""}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = statusColor
                                            )
                                        }
                                        if (chk.details.isNotBlank()) {
                                            Text(chk.details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        if (!chk.missingConfig.isNullOrBlank()) {
                                            Text("Missing Config: ${chk.missingConfig}", style = MaterialTheme.typography.labelSmall, color = lab.amber)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Sync Conflicts Resolver (3-Way: Keep Local / Accept Remote / Fork Copy)
        if (syncConflicts.isNotEmpty()) {
            items(syncConflicts, key = { "${it.recordType}_${it.recordId}" }) { conflict ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = lab.amber.copy(alpha = 0.14f)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Filled.Warning, contentDescription = null, tint = lab.amber)
                            Text("Sync Conflict (${conflict.recordType}): ${conflict.title}", style = MaterialTheme.typography.titleSmall)
                        }
                        Text(
                            "Local v${conflict.localVersion} vs Remote v${conflict.remoteVersion}: ${conflict.remoteSummary}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(
                                onClick = { viewModel.studio.resolveConflict(conflict, keepLocal = true) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Keep Local")
                            }
                            OutlinedButton(
                                onClick = { viewModel.studio.resolveConflict(conflict, keepLocal = false) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Accept Remote")
                            }
                            OutlinedButton(
                                onClick = { viewModel.studio.resolveConflict(conflict, keepLocal = false, forkCopy = true) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Fork Copy")
                            }
                        }
                    }
                }
            }
        }

        // Projects List
        item {
            Text("Saved Projects (${projects.size})", style = MaterialTheme.typography.titleSmall)
        }
        if (projects.isEmpty()) {
            item {
                Text(
                    "No projects created yet. Add one above to manage files and cross-platform sync.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(projects, key = { it.id }) { proj ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(proj.name, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
                                Text(
                                    "v${proj.syncVersion} · ${proj.syncStatus} · ${proj.files.size} file(s)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = lab.cyan
                                )
                            }
                            IconButton(onClick = { viewModel.studio.deleteProject(proj) }) {
                                Icon(Icons.Filled.Delete, contentDescription = "Delete project")
                            }
                        }
                        if (proj.description.isNotBlank()) {
                            Text(proj.description, style = MaterialTheme.typography.bodySmall)
                        }
                        if (proj.tags.isNotEmpty()) {
                            Text(
                                proj.tags.joinToString(" · ") { "#$it" },
                                style = MaterialTheme.typography.labelSmall,
                                color = lab.emerald
                            )
                        }
                    }
                }
            }
        }
    }
}
