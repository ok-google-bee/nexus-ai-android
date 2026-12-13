package com.example.ui.screens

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.ai.BenchmarkEngine
import com.example.android.NexusCrashHandler
import com.example.android.NexusDeviceBridge
import com.example.auth.signOut
import com.example.data.model.BotMode
import com.example.data.model.ModelCatalog
import com.example.data.model.UiState
import com.example.ui.LabViewModel
import com.example.ui.components.BenchmarkComparisonChart
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLabColors
import com.google.firebase.Firebase
import com.google.firebase.auth.auth

@Composable
fun BenchmarkAndSettingsScreen(
    viewModel: LabViewModel,
    modifier: Modifier = Modifier
) {
    var tabIndex by remember { mutableIntStateOf(0) }

    Column(modifier = modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tabIndex) {
            Tab(
                selected = tabIndex == 0,
                onClick = { tabIndex = 0 },
                text = { Text("Benchmarks") },
                icon = { Icon(Icons.Filled.Assessment, contentDescription = null, modifier = Modifier.size(18.dp)) }
            )
            Tab(
                selected = tabIndex == 1,
                onClick = { tabIndex = 1 },
                text = { Text("Connections") },
                icon = { Icon(Icons.Filled.Hub, contentDescription = null, modifier = Modifier.size(18.dp)) }
            )
            Tab(
                selected = tabIndex == 2,
                onClick = { tabIndex = 2 },
                text = { Text("Settings") },
                icon = { Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(18.dp)) }
            )
        }

        when (tabIndex) {
            0 -> BenchmarksTab(viewModel = viewModel, modifier = Modifier.weight(1f))
            1 -> ConnectionCenterScreen(viewModel = viewModel, modifier = Modifier.weight(1f))
            else -> SettingsTab(viewModel = viewModel, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun BenchmarksTab(
    viewModel: LabViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lab = LocalLabColors.current
    val live by viewModel.benchmarkLiveState.collectAsStateWithLifecycle()
    val runsState by viewModel.benchmarksState.collectAsStateWithLifecycle()
    val runs = (runsState as? UiState.Success)?.data.orEmpty()

    var selectedMode by remember { mutableStateOf(BotMode.LLM) }
    var selectedModel by remember { mutableStateOf("gemini-4-hydrogen") }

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
                    Text("Live Evaluation Benchmark Suite", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Executes 5 real test cases (Factual Accuracy, Math/Coding, Hallucination Guard, Token Literacy, Sum Loop) and measures genuine latency, token consumption, and pass rate.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        BotMode.entries.forEach { m ->
                            FilterChip(
                                selected = selectedMode == m,
                                onClick = { selectedMode = m },
                                label = { Text(m.shortLabel) }
                            )
                        }
                    }
                    if (selectedMode != BotMode.RULE) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ModelCatalog.models.forEach { spec ->
                                FilterChip(
                                    selected = selectedModel == spec.id,
                                    onClick = { selectedModel = spec.id },
                                    label = { Text(spec.displayName.removePrefix("Gemini ")) }
                                )
                            }
                        }
                    }
                    Button(
                        onClick = { viewModel.runBenchmarkSuite(selectedMode, selectedModel) },
                        enabled = !live.isRunning,
                        modifier = Modifier.fillMaxWidth().testTag("run_benchmark_button")
                    ) {
                        if (live.isRunning) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            Spacer(Modifier.width(8.dp))
                            Text("Running ${live.completedCases}/${live.totalCases}...")
                        } else {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Run Benchmark Suite")
                        }
                    }

                    if (live.isRunning && live.totalCases > 0) {
                        LinearProgressIndicator(
                            progress = { live.completedCases.toFloat() / live.totalCases },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (live.error != null) {
                        Text(live.error.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        if (live.liveResults.isNotEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Latest Case Results", style = MaterialTheme.typography.titleSmall)
                        live.liveResults.forEach { r ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = if (r.passed) Icons.Filled.CheckCircle else Icons.Filled.Error,
                                    contentDescription = if (r.passed) "Passed" else "Failed",
                                    tint = if (r.passed) lab.emerald else lab.coral,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(r.title, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold))
                                    Text("${r.latencyMs}ms · ${r.tokens} tok · ${r.actualPreview}", style = MaterialTheme.typography.bodySmall, maxLines = 2)
                                }
                            }
                        }
                    }
                }
            }
        }

        if (runs.isNotEmpty()) {
            item {
                BenchmarkComparisonChart(runs = runs)
            }
            item {
                OutlinedButton(
                    onClick = {
                        val md = BenchmarkEngine.buildComparisonMarkdown(runs)
                        NexusDeviceBridge.shareText(context, "NEXUS Benchmark Report", md)
                    },
                    modifier = Modifier.fillMaxWidth().testTag("export_benchmark_report_button")
                ) {
                    Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Export Markdown Benchmark Report")
                }
            }
            items(runs, key = { it.id }) { run ->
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
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("${run.mode.uppercase()} · ${run.modelId}", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${run.passedCases}/${run.totalCases} Passed",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (run.passedCases == run.totalCases) lab.emerald else lab.amber
                            )
                        }
                        Text(
                            "Avg Latency: ${run.avgLatencyMs}ms · Tokens: ${run.totalTokens} · Tool Success: ${(run.toolSuccessRate * 100).toInt()}% · Coding: ${(run.codingScore * 100).toInt()}%",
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
private fun SettingsTab(
    viewModel: LabViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val lab = LocalLabColors.current
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val user = Firebase.auth.currentUser
    var showPrivacyDialog by remember { mutableStateOf(false) }
    var crashReport by remember { mutableStateOf(NexusCrashHandler.readLatestCrashReport(context)) }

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
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Appearance & Voice", style = MaterialTheme.typography.titleMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Dark Theme (Obsidian Lab)", style = MaterialTheme.typography.titleSmall)
                            Text("Switch between dark obsidian and light alabaster workspace.", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(
                            checked = prefs.darkTheme,
                            onCheckedChange = { viewModel.setDarkTheme(it) },
                            modifier = Modifier.testTag("dark_theme_switch")
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Auto-Read AI Replies (TTS)", style = MaterialTheme.typography.titleSmall)
                            Text("Automatically speak completed assistant messages.", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(
                            checked = prefs.ttsAutoRead,
                            onCheckedChange = { viewModel.setTtsAutoRead(it) }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Task & Sync Notifications", style = MaterialTheme.typography.titleSmall)
                            Text("Notify when background sync or video storyboards complete.", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(
                            checked = prefs.notificationsEnabled,
                            onCheckedChange = { viewModel.setNotificationsEnabled(it) }
                        )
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
                    Text("Model Capability Matrix", style = MaterialTheme.typography.titleMedium)
                    ModelCatalog.models.forEach { spec ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                                .padding(10.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(spec.displayName, style = MaterialTheme.typography.titleSmall)
                                    Text("${spec.latencyTier} · ${spec.contextWindowTokens / 1000}K", style = MaterialTheme.typography.labelSmall, color = lab.cyan)
                                }
                                Text(spec.tagline, style = MaterialTheme.typography.bodySmall)
                            }
                        }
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
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.Shield, contentDescription = null, tint = lab.emerald)
                        Text("Security & Account", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        "• Zero client API keys: Gemini inference runs via Firebase AI Logic + App Check attestation.\n" +
                            "• Per-user Firestore isolation enforced by zero-trust security rules.\n" +
                            "• Bounded tool sandbox (no OS execution) & HTTPS-allowlisted research endpoints.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "Signed in as ${user?.email ?: user?.displayName ?: "Authenticated User"}",
                        style = MaterialTheme.typography.labelMedium,
                        color = lab.cyan
                    )
                    OutlinedButton(
                        onClick = { signOut(credentialManager = credentialManager, scope = scope) },
                        modifier = Modifier.fillMaxWidth().testTag("sign_out_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Sign Out")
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
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.BugReport, contentDescription = null, tint = lab.cyan)
                        Text("Release Diagnostics & Privacy", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        "NEXUS AI Android v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.labelMedium,
                        color = lab.cyan
                    )
                    OutlinedButton(
                        onClick = { showPrivacyDialog = true },
                        modifier = Modifier.fillMaxWidth().testTag("view_privacy_policy_button")
                    ) {
                        Icon(Icons.Filled.PrivacyTip, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Privacy & Data Handling Policy")
                    }
                    if (crashReport != null) {
                        Text(
                            "Latest Sanitized Crash Report (Tokens/Paths Redacted):",
                            style = MaterialTheme.typography.labelMedium,
                            color = lab.amber
                        )
                        Text(
                            text = crashReport.orEmpty().take(1200),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = JetBrainsMonoFamily,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                .padding(8.dp)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    NexusDeviceBridge.shareText(context, "NEXUS Sanitized Crash Report", crashReport.orEmpty())
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Share Log")
                            }
                            OutlinedButton(
                                onClick = {
                                    NexusCrashHandler.clearCrashReport(context)
                                    crashReport = null
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Clear Log")
                            }
                        }
                    } else {
                        Text(
                            "Sanitized Crash Log: Clean (no uncaught crashes recorded).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    if (showPrivacyDialog) {
        AlertDialog(
            onDismissRequest = { showPrivacyDialog = false },
            title = { Text("Privacy & Data Handling") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("• Account Isolation: Google Sign-In + Firestore rules restrict every chat, memory, document, project, and benchmark strictly to your UID.", style = MaterialTheme.typography.bodySmall)
                    Text("• Per-Account Local Queues: Offline sync queues are stored in per-user files and never shared across accounts.", style = MaterialTheme.typography.bodySmall)
                    Text("• On-Device vs. Cloud: Rule Engine, Tokenizer, Sandbox, BM25/TF-IDF local search, WAV DSP, Bitmap filters, and Video keyframes run 100% locally. Cloud Gemini runs via Firebase AI Logic + App Check.", style = MaterialTheme.typography.bodySmall)
                    Text("• Zero Broad Storage Permissions: Media uses Android Photo Picker & Document Picker; backups & crash logs redact secrets, emails, and device paths.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = { showPrivacyDialog = false }) { Text("Close") }
            }
        )
    }
}
