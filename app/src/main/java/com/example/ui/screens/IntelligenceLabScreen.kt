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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Token
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ai.AgentSandboxEngine
import com.example.ai.HallucinationAudit
import com.example.ai.TokenizerEngine
import com.example.data.model.KnowledgeDocument
import com.example.data.model.MemoryEntry
import com.example.data.model.ModelCatalog
import com.example.data.model.UiState
import com.example.ui.LabViewModel
import com.example.ui.components.ContextBudgetBar
import com.example.ui.components.MarkdownText
import com.example.ui.components.TokenChipFlow
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLabColors
import kotlinx.coroutines.launch

@Composable
fun IntelligenceLabScreen(
    viewModel: LabViewModel,
    modifier: Modifier = Modifier
) {
    var tabIndex by remember { mutableIntStateOf(0) }
    val tabs = listOf(
        "Compare" to Icons.Filled.CompareArrows,
        "Tokenizer" to Icons.Filled.Token,
        "Hallucination" to Icons.Filled.Warning,
        "Agent Sandbox" to Icons.Filled.Terminal
    )

    Column(modifier = modifier.fillMaxSize()) {
        ScrollableTabRow(selectedTabIndex = tabIndex, edgePadding = 8.dp) {
            tabs.forEachIndexed { idx, (label, icon) ->
                Tab(
                    selected = tabIndex == idx,
                    onClick = { tabIndex = idx },
                    text = { Text(label) },
                    icon = { Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp)) }
                )
            }
        }

        when (tabIndex) {
            0 -> CompareExperimentTab(viewModel, Modifier.weight(1f))
            1 -> TokenizerLabTab(viewModel, Modifier.weight(1f))
            2 -> HallucinationLabTab(viewModel, Modifier.weight(1f))
            else -> SandboxLabTab(viewModel, Modifier.weight(1f))
        }
    }
}

@Composable
private fun CompareExperimentTab(
    viewModel: LabViewModel,
    modifier: Modifier = Modifier
) {
    val lab = LocalLabColors.current
    val comp by viewModel.comparisonState.collectAsStateWithLifecycle()
    var prompt by remember { mutableStateOf("What is AI and how do tokens work?") }
    var modelA by remember { mutableStateOf("gemini-4-hydrogen") }
    var modelB by remember { mutableStateOf("gemini-3.5-flash-lite") }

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
                    Text("Side-by-Side Architecture Comparison", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Run the identical prompt across Rule-Based, two live Gemini models, and RAG + Web Grounding.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        label = { Text("Test Prompt") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth().testTag("compare_prompt_input")
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ModelCatalog.models.forEach { spec ->
                            FilterChip(
                                selected = modelA == spec.id,
                                onClick = { modelA = spec.id },
                                label = { Text("A: ${spec.displayName.removePrefix("Gemini ")}") }
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ModelCatalog.models.forEach { spec ->
                            FilterChip(
                                selected = modelB == spec.id,
                                onClick = { modelB = spec.id },
                                label = { Text("B: ${spec.displayName.removePrefix("Gemini ")}") }
                            )
                        }
                    }
                    Button(
                        onClick = { viewModel.runComparisonExperiment(prompt, modelA, modelB) },
                        enabled = !comp.isRunning && prompt.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().testTag("run_compare_button")
                    ) {
                        if (comp.isRunning) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            Spacer(Modifier.size(8.dp))
                            Text("Running 4-way comparison...")
                        } else {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null)
                            Spacer(Modifier.size(6.dp))
                            Text("Run Comparison")
                        }
                    }
                    if (comp.error != null) {
                        Text(comp.error.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        if (comp.ruleText.isNotBlank()) {
            item { ComparisonResultCard("1. Rule-Based Engine", comp.ruleMeta, comp.ruleText, lab.amber) }
        }
        if (comp.modelAText.isNotBlank()) {
            item { ComparisonResultCard("2. ${comp.modelATitle}", comp.modelAMeta, comp.modelAText, lab.cyan) }
        }
        if (comp.modelBText.isNotBlank()) {
            item { ComparisonResultCard("3. ${comp.modelBTitle}", comp.modelBMeta, comp.modelBText, lab.indigo) }
        }
        if (comp.ragText.isNotBlank()) {
            item { ComparisonResultCard("4. RAG + Live Web Grounding", comp.ragMeta, comp.ragText, lab.emerald) }
        }
    }
}

@Composable
private fun ComparisonResultCard(title: String, meta: String, body: String, accent: Color) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = accent)
            Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            MarkdownText(markdown = body)
        }
    }
}

@Composable
private fun TokenizerLabTab(
    viewModel: LabViewModel,
    modifier: Modifier = Modifier
) {
    val lab = LocalLabColors.current
    val activeSession by viewModel.activeSession.collectAsStateWithLifecycle()
    val messagesState by viewModel.activeMessagesState.collectAsStateWithLifecycle()
    val messages = (messagesState as? UiState.Success)?.data.orEmpty()

    var sampleText by remember {
        mutableStateOf("Hello! Artificial intelligence models read subword tokens like tokenization, 2099, and JSON.")
    }
    val chips = remember(sampleText) { TokenizerEngine.tokenizeForDisplay(sampleText) }
    val estTokens = remember(sampleText) { TokenizerEngine.estimateTokens(sampleText) }
    val budget = viewModel.computeActiveContextBudget(
        systemPrompt = activeSession?.systemPrompt.orEmpty(),
        messages = messages
    )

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
                    Text("Live Tokenization Visualizer", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = sampleText,
                        onValueChange = { sampleText = it },
                        label = { Text("Type or paste text to tokenize") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth().testTag("tokenizer_input")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Visual Chunks: ${chips.size}", style = MaterialTheme.typography.labelMedium, color = lab.cyan)
                        Text("Est. LLM Tokens (~4 chars/tok): $estTokens", style = MaterialTheme.typography.labelMedium, color = lab.indigo)
                        Text("Chars: ${sampleText.length}", style = MaterialTheme.typography.labelMedium)
                    }
                    TokenChipFlow(chips = chips)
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
                    Text("Active Session Context Window", style = MaterialTheme.typography.titleMedium)
                    ContextBudgetBar(budget = budget)
                }
            }
        }
    }
}

@Composable
private fun HallucinationLabTab(
    viewModel: LabViewModel,
    modifier: Modifier = Modifier
) {
    val lab = LocalLabColors.current
    val state by viewModel.hallucinationState.collectAsStateWithLifecycle()
    var question by remember { mutableStateOf(state.question) }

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
                    Text("Hallucination Detection Experiment", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Tests how ungrounded high-temperature predictions compare against RAG-grounded generation + structured Gemini Claim Audit.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = question,
                        onValueChange = { question = it },
                        label = { Text("Test Question") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AssistChip(onClick = { question = "Who won the 2099 FIFA World Cup?" }, label = { Text("2099 World Cup") })
                        AssistChip(onClick = { question = "Summarize the 2017 Attention Is All You Need paper." }, label = { Text("Transformer Paper") })
                    }
                    Button(
                        onClick = { viewModel.runHallucinationExperiment(question) },
                        enabled = !state.isRunning && question.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().testTag("run_hallucination_button")
                    ) {
                        if (state.isRunning) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            Spacer(Modifier.size(8.dp))
                            Text("Auditing responses...")
                        } else {
                            Text("Run Grounding & Hallucination Audit")
                        }
                    }
                    if (state.error != null) {
                        Text(state.error.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        if (state.ungroundedAnswer.isNotBlank()) {
            item {
                AuditCard(
                    title = "Ungrounded LLM (Temp = 0.8)",
                    answer = state.ungroundedAnswer,
                    audit = state.ungroundedAudit,
                    accent = lab.amber
                )
            }
        }
        if (state.groundedAnswer.isNotBlank()) {
            item {
                AuditCard(
                    title = "RAG + Guardrailed LLM (${state.evidenceCount} sources)",
                    answer = state.groundedAnswer,
                    audit = state.groundedAudit,
                    accent = lab.emerald
                )
            }
        }
    }
}

@Composable
private fun AuditCard(
    title: String,
    answer: String,
    audit: HallucinationAudit?,
    accent: Color
) {
    val lab = LocalLabColors.current
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = accent)
            MarkdownText(markdown = answer)
            if (audit != null) {
                val verdictColor = when (audit.verdict) {
                    "GROUNDED" -> lab.emerald
                    "LIKELY_HALLUCINATION" -> lab.coral
                    else -> lab.amber
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(verdictColor.copy(alpha = 0.14f))
                        .padding(10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "AUDIT: ${audit.verdict} (${audit.confidencePercent}% confidence)",
                            style = MaterialTheme.typography.labelSmall,
                            color = verdictColor
                        )
                        Text(audit.explanation, style = MaterialTheme.typography.bodySmall)
                        if (audit.unsupportedClaims.isNotEmpty()) {
                            Text(
                                "Flagged claims: ${audit.unsupportedClaims.joinToString("; ")}",
                                style = MaterialTheme.typography.bodySmall,
                                color = verdictColor
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SandboxLabTab(
    viewModel: LabViewModel,
    modifier: Modifier = Modifier
) {
    val lab = LocalLabColors.current
    val scope = rememberCoroutineScope()
    val docsState by viewModel.knowledgeDocsState.collectAsStateWithLifecycle()
    val memState by viewModel.memoriesState.collectAsStateWithLifecycle()
    val docs: List<KnowledgeDocument> = (docsState as? UiState.Success)?.data.orEmpty()
    val mems: List<MemoryEntry> = (memState as? UiState.Success)?.data.orEmpty()

    var selectedTool by remember { mutableStateOf("code_sandbox") }
    var toolInput by remember {
        mutableStateOf("let sum = 0\nfor i in 1..10 { let sum = sum + i }\nprint(\"Sum 1..10 = \" + sum)")
    }
    var toolOutput by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }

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
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Filled.Security, contentDescription = null, tint = lab.emerald)
                        Text("Agent Tool Registry & Isolated Sandbox", style = MaterialTheme.typography.titleMedium)
                    }
                    AgentSandboxEngine.toolRegistry.forEach { spec ->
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
                                    Text(spec.title, style = MaterialTheme.typography.titleSmall)
                                    Text(spec.permissionScope, style = MaterialTheme.typography.labelSmall, color = lab.cyan)
                                }
                                Text(spec.description, style = MaterialTheme.typography.bodySmall)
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
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Test Tool Execution Directly", style = MaterialTheme.typography.titleMedium)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AgentSandboxEngine.toolRegistry.forEach { spec ->
                            FilterChip(
                                selected = selectedTool == spec.name,
                                onClick = {
                                    selectedTool = spec.name
                                    toolInput = when (spec.name) {
                                        "calculator" -> "(125 * 48) + sqrt(144)"
                                        "code_sandbox" -> "let sum = 0\nfor i in 1..10 { let sum = sum + i }\nprint(\"Sum 1..10 = \" + sum)"
                                        else -> "Artificial intelligence"
                                    }
                                },
                                label = { Text(spec.name) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = toolInput,
                        onValueChange = { toolInput = it },
                        label = { Text("Tool Input") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth().testTag("sandbox_input")
                    )
                    OutlinedButton(
                        onClick = {
                            running = true
                            scope.launch {
                                val res = AgentSandboxEngine.executeTool(selectedTool, toolInput, docs, mems)
                                toolOutput = if (res.success) {
                                    "SUCCESS (${res.durationMs}ms):\n${res.output}"
                                } else {
                                    "ERROR (${res.durationMs}ms): ${res.error}"
                                }
                                running = false
                            }
                        },
                        enabled = !running && toolInput.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().testTag("run_sandbox_button")
                    ) {
                        Text(if (running) "Executing..." else "Execute in Sandbox")
                    }
                    if (toolOutput.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(lab.codeBg)
                                .padding(12.dp)
                        ) {
                            Text(
                                text = toolOutput,
                                fontFamily = JetBrainsMonoFamily,
                                style = MaterialTheme.typography.bodySmall,
                                color = lab.codeText
                            )
                        }
                    }
                }
            }
        }
    }
}
