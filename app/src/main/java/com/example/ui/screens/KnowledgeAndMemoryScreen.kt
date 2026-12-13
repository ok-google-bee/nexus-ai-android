package com.example.ui.screens

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ai.RagAndWebEngine
import com.example.data.model.KnowledgeDocument
import com.example.data.model.KnowledgeSourceType
import com.example.data.model.MemoryCategory
import com.example.data.model.MemoryEntry
import com.example.data.model.ReliabilityTier
import com.example.data.model.UiState
import com.example.ui.LabViewModel
import com.example.ui.theme.LocalLabColors

@Composable
fun KnowledgeAndMemoryScreen(
    viewModel: LabViewModel,
    modifier: Modifier = Modifier
) {
    var tabIndex by remember { mutableIntStateOf(0) }

    Column(modifier = modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tabIndex) {
            Tab(
                selected = tabIndex == 0,
                onClick = { tabIndex = 0 },
                text = { Text("Persistent Memory") },
                icon = { Icon(Icons.Filled.Memory, contentDescription = null, modifier = Modifier.size(18.dp)) }
            )
            Tab(
                selected = tabIndex == 1,
                onClick = { tabIndex = 1 },
                text = { Text("RAG & Web Research") },
                icon = { Icon(Icons.Filled.MenuBook, contentDescription = null, modifier = Modifier.size(18.dp)) }
            )
        }

        if (tabIndex == 0) {
            MemoryManagerTab(viewModel = viewModel, modifier = Modifier.weight(1f))
        } else {
            KnowledgeAndWebTab(viewModel = viewModel, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun MemoryManagerTab(
    viewModel: LabViewModel,
    modifier: Modifier = Modifier
) {
    val lab = LocalLabColors.current
    val activeSession by viewModel.activeSession.collectAsStateWithLifecycle()
    val memoriesState by viewModel.memoriesState.collectAsStateWithLifecycle()
    val memories = (memoriesState as? UiState.Success)?.data.orEmpty()

    var selectedCatFilter by remember { mutableStateOf<MemoryCategory?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    var editingMemory by remember { mutableStateOf<MemoryEntry?>(null) }

    val filtered = memories.filter { selectedCatFilter == null || it.category == selectedCatFilter?.id }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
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
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Session Memory Injection", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Transparent, user-approved facts retrieved by relevance.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = activeSession?.memoryEnabled ?: true,
                            onCheckedChange = { viewModel.updateSessionConfig(memoryEnabled = it) },
                            modifier = Modifier.testTag("memory_enabled_switch")
                        )
                    }
                    if (!activeSession?.summary.isNullOrBlank()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                                .padding(10.dp)
                        ) {
                            Column {
                                Text("Rolling Session Summary", style = MaterialTheme.typography.labelSmall, color = lab.amber)
                                Spacer(Modifier.height(4.dp))
                                Text(activeSession?.summary.orEmpty(), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { showAddDialog = true },
                            modifier = Modifier.weight(1f).testTag("add_memory_button")
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Add Memory")
                        }
                        OutlinedButton(
                            onClick = { viewModel.summarizeActiveChatNow() },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Summarize Chat")
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = selectedCatFilter == null,
                    onClick = { selectedCatFilter = null },
                    label = { Text("All (${memories.size})") }
                )
                MemoryCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = selectedCatFilter == cat,
                        onClick = { selectedCatFilter = cat },
                        label = { Text(cat.label) }
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No saved memories yet. Chat in Gemini mode (e.g. \"My name is Sam\") to receive memory proposals, or tap Add Memory.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        }

        items(filtered, key = { it.id }) { mem ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = MemoryCategory.fromId(mem.category).label.uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                color = lab.emerald
                            )
                            Text(
                                text = if (mem.approved) "ACTIVE" else "PAUSED",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (mem.approved) lab.cyan else lab.mutedText
                            )
                            Text(
                                text = "used ${mem.usageCount}x",
                                style = MaterialTheme.typography.labelSmall,
                                color = lab.mutedText
                            )
                        }
                        Text(mem.content, style = MaterialTheme.typography.bodyMedium)
                    }
                    Switch(
                        checked = mem.approved,
                        onCheckedChange = { checked ->
                            viewModel.updateMemoryEntry(mem.id, mem.content, MemoryCategory.fromId(mem.category), checked)
                        }
                    )
                    IconButton(onClick = { editingMemory = mem }) {
                        Icon(Icons.Filled.Edit, contentDescription = "Edit memory")
                    }
                    IconButton(onClick = { viewModel.deleteMemoryEntry(mem.id) }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete memory")
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        MemoryEditDialog(
            initialContent = "",
            initialCategory = MemoryCategory.FACT,
            onDismiss = { showAddDialog = false },
            onSave = { content, cat ->
                viewModel.addManualMemory(content, cat)
                showAddDialog = false
            }
        )
    }

    if (editingMemory != null) {
        val target = editingMemory!!
        MemoryEditDialog(
            initialContent = target.content,
            initialCategory = MemoryCategory.fromId(target.category),
            onDismiss = { editingMemory = null },
            onSave = { content, cat ->
                viewModel.updateMemoryEntry(target.id, content, cat, target.approved)
                editingMemory = null
            }
        )
    }
}

@Composable
private fun KnowledgeAndWebTab(
    viewModel: LabViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val lab = LocalLabColors.current
    val docsState by viewModel.knowledgeDocsState.collectAsStateWithLifecycle()
    val webResults by viewModel.webSearchResults.collectAsStateWithLifecycle()
    val isSearchingWeb by viewModel.isSearchingWeb.collectAsStateWithLifecycle()
    val docs = (docsState as? UiState.Success)?.data.orEmpty()

    var webQuery by remember { mutableStateOf("") }
    var semanticTestQuery by remember { mutableStateOf("") }
    var showAddDocDialog by remember { mutableStateOf(false) }

    val textFileImporter = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val att = com.example.android.NexusDeviceBridge.readUriBounded(
                context = context,
                uri = uri,
                fallbackMime = "text/plain",
                maxBytes = 2L * 1024L * 1024L
            )
            if (att != null) {
                val content = String(att.bytes, Charsets.UTF_8).take(45_000)
                if (content.isNotBlank()) {
                    viewModel.addKnowledgeDocument(
                        title = att.displayName,
                        content = content,
                        sourceType = KnowledgeSourceType.IMPORTED_FILE,
                        reliability = ReliabilityTier.USER_KNOWLEDGE
                    )
                }
            }
        }
    }

    val semanticPreview = remember(semanticTestQuery, docs) {
        if (semanticTestQuery.isBlank()) emptyList()
        else RagAndWebEngine.retrieveKnowledgeChunks(semanticTestQuery, docs, topK = 3)
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Live Web Research (Wikipedia + arXiv)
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
                        Icon(Icons.Filled.Public, contentDescription = null, tint = lab.cyan)
                        Text("Live Web Research (Wikipedia & arXiv)", style = MaterialTheme.typography.titleMedium)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = webQuery,
                            onValueChange = { webQuery = it },
                            placeholder = { Text("Search Wikipedia & arXiv papers...") },
                            singleLine = true,
                            modifier = Modifier.weight(1f).testTag("web_research_input")
                        )
                        Button(
                            onClick = { viewModel.searchWebForKnowledge(webQuery) },
                            enabled = webQuery.isNotBlank() && !isSearchingWeb,
                            modifier = Modifier.height(54.dp).testTag("web_research_button")
                        ) {
                            if (isSearchingWeb) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Icon(Icons.Filled.Search, contentDescription = "Search web")
                        }
                    }

                    webResults.forEach { src ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                                .padding(10.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = src.reliability.label.uppercase(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = lab.emerald
                                    )
                                    Row {
                                        TextButton(onClick = {
                                            if (src.url.startsWith("https://")) runCatching { uriHandler.openUri(src.url) }
                                        }) {
                                            Text("Open")
                                        }
                                        IconButton(onClick = { viewModel.saveWebSourceToKnowledgeBase(src) }) {
                                            Icon(Icons.Filled.BookmarkAdd, contentDescription = "Save to Knowledge Base", tint = lab.cyan)
                                        }
                                    }
                                }
                                Text(src.title, style = MaterialTheme.typography.titleSmall)
                                Text(src.snippet, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }

        // Knowledge Base Management + Semantic Retrieval Test
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Knowledge Base (RAG Store · ${docs.size} docs)", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { showAddDocDialog = true },
                            modifier = Modifier.weight(1f).testTag("add_kb_doc_button")
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Add Note")
                        }
                        OutlinedButton(
                            onClick = { textFileImporter.launch(arrayOf("text/plain", "text/markdown", "text/*")) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Import Text")
                        }
                    }

                    OutlinedTextField(
                        value = semanticTestQuery,
                        onValueChange = { semanticTestQuery = it },
                        label = { Text("Test TF-IDF Semantic Retrieval") },
                        placeholder = { Text("Type a query to inspect top matching chunks...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (semanticPreview.isNotEmpty()) {
                        semanticPreview.forEach { chunk ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(lab.indigo.copy(alpha = 0.12f))
                                    .padding(10.dp)
                            ) {
                                Column {
                                    Text(
                                        "${chunk.docTitle} · similarity=${String.format(java.util.Locale.US, "%.2f", chunk.score)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = lab.indigo
                                    )
                                    Text(chunk.text, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }

        items(docs, key = { it.id }) { doc ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "${ReliabilityTier.fromId(doc.reliability).label} · ${doc.chunkCount} chunk(s)",
                            style = MaterialTheme.typography.labelSmall,
                            color = lab.cyan
                        )
                        Text(doc.title, style = MaterialTheme.typography.titleSmall)
                        Text(doc.content, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { viewModel.deleteKnowledgeDocument(doc.id) }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete document")
                    }
                }
            }
        }
    }

    if (showAddDocDialog) {
        var title by remember { mutableStateOf("") }
        var body by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddDocDialog = false },
            title = { Text("Add Knowledge Base Document") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = body,
                        onValueChange = { body = it },
                        label = { Text("Content") },
                        minLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.addKnowledgeDocument(title, body, KnowledgeSourceType.USER_NOTE)
                        showAddDocDialog = false
                    },
                    enabled = title.isNotBlank() && body.isNotBlank()
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddDocDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun MemoryEditDialog(
    initialContent: String,
    initialCategory: MemoryCategory,
    onDismiss: () -> Unit,
    onSave: (String, MemoryCategory) -> Unit
) {
    var content by remember { mutableStateOf(initialContent) }
    var category by remember { mutableStateOf(initialCategory) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initialContent.isBlank()) "Add Persistent Memory" else "Edit Memory") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("Fact, preference, or instruction") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MemoryCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = { category = cat },
                            label = { Text(cat.label) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(content, category) },
                enabled = content.isNotBlank()
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
