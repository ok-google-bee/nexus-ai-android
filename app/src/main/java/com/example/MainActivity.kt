package com.example

import android.os.Bundle
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Science
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.ai.GeminiAiService
import com.example.android.NexusCrashHandler
import com.example.android.NexusNotificationHelper
import com.example.data.firestore.LabRepository
import com.example.data.prefs.SettingsRepository
import com.example.firebase.configureAppCheck
import com.example.ui.LabViewModel
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.BenchmarkAndSettingsScreen
import com.example.ui.screens.ChatWorkspaceScreen
import com.example.ui.screens.IntelligenceLabScreen
import com.example.ui.screens.KnowledgeAndMemoryScreen
import com.example.ui.screens.MultimodalStudioScreen
import com.example.ui.screens.ProjectsAndSyncScreen
import com.example.ui.theme.AiLabTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import java.util.Locale

private enum class LabDestination(val label: String, val icon: ImageVector, val tag: String) {
    WORKSPACE("Chat", Icons.Filled.Chat, "nav_workspace"),
    STUDIO("Studio", Icons.Filled.AutoAwesome, "nav_studio"),
    PROJECTS("Projects", Icons.Filled.Folder, "nav_projects"),
    LAB_KB("Lab & KB", Icons.Filled.Science, "nav_lab"),
    HUB("Hub", Icons.Filled.Assessment, "nav_benchmarks")
}

class MainActivity : ComponentActivity() {
    private var tts: TextToSpeech? = null
    private var ttsReady: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        NexusCrashHandler.install(this)
        configureAppCheck(this, intent)
        NexusNotificationHelper.ensureChannel(this)

        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.US
                ttsReady = true
            }
        }

        enableEdgeToEdge()
        setContent {
            val settingsRepo = remember { SettingsRepository(applicationContext) }
            val prefs by settingsRepo.preferences.collectAsStateWithLifecycle(
                initialValue = com.example.data.prefs.LabPreferences()
            )

            LaunchedEffect(prefs.voiceSpeed, prefs.voicePitch, ttsReady) {
                if (ttsReady) {
                    tts?.setSpeechRate(prefs.voiceSpeed)
                    tts?.setPitch(prefs.voicePitch)
                }
            }

            AiLabTheme(darkTheme = prefs.darkTheme) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    AppRoot(
                        settingsRepository = settingsRepo,
                        onSpeakText = { text ->
                            if (ttsReady) {
                                tts?.setSpeechRate(prefs.voiceSpeed)
                                tts?.setPitch(prefs.voicePitch)
                                tts?.speak(text.take(2500), TextToSpeech.QUEUE_FLUSH, null, "nexus_tts")
                            }
                        },
                        onStopSpeaking = { tts?.stop() }
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}

@Composable
private fun AppRoot(
    settingsRepository: SettingsRepository,
    onSpeakText: (String) -> Unit,
    onStopSpeaking: () -> Unit
) {
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }
    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    val user = currentUser
    if (user == null) {
        AuthScreen(onAuthSuccess = { currentUser = Firebase.auth.currentUser })
    } else {
        key(user.uid) {
            AuthenticatedLabShell(
                currentUserId = user.uid,
                settingsRepository = settingsRepository,
                onSpeakText = onSpeakText,
                onStopSpeaking = onStopSpeaking
            )
        }
    }
}

@Composable
private fun AuthenticatedLabShell(
    currentUserId: String,
    settingsRepository: SettingsRepository,
    onSpeakText: (String) -> Unit,
    onStopSpeaking: () -> Unit
) {
    val viewModel: LabViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) { "APPLICATION_KEY missing" }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                LabRepository.configureOfflineCache(db)
                LabViewModel(
                    context = app.applicationContext,
                    repository = LabRepository(db),
                    settingsRepository = settingsRepository,
                    aiService = GeminiAiService(),
                    currentUserId = currentUserId
                )
            }
        }
    )

    var selectedIndex by rememberSaveable { mutableIntStateOf(0) }
    val snackbarHostState = remember { SnackbarHostState() }
    val banner by viewModel.statusBanner.collectAsStateWithLifecycle()

    LaunchedEffect(banner) {
        val msg = banner
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.dismissBanner()
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWideScreen = maxWidth >= 840.dp
        val destinations = LabDestination.entries

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!isWideScreen) {
                    NavigationBar {
                        destinations.forEachIndexed { idx, dest ->
                            NavigationBarItem(
                                selected = selectedIndex == idx,
                                onClick = { selectedIndex = idx },
                                icon = { Icon(dest.icon, contentDescription = dest.label) },
                                label = { Text(dest.label, maxLines = 1) },
                                modifier = Modifier.testTag(dest.tag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (isWideScreen) {
                    NavigationRail {
                        destinations.forEachIndexed { idx, dest ->
                            NavigationRailItem(
                                selected = selectedIndex == idx,
                                onClick = { selectedIndex = idx },
                                icon = { Icon(dest.icon, contentDescription = dest.label) },
                                label = { Text(dest.label) },
                                modifier = Modifier.testTag(dest.tag)
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                    when (destinations[selectedIndex]) {
                        LabDestination.WORKSPACE -> ChatWorkspaceScreen(
                            viewModel = viewModel,
                            isWideScreen = isWideScreen,
                            onSpeakText = onSpeakText,
                            onStopSpeaking = onStopSpeaking
                        )
                        LabDestination.STUDIO -> MultimodalStudioScreen(
                            viewModel = viewModel,
                            onSpeakText = onSpeakText,
                            onStopSpeaking = onStopSpeaking
                        )
                        LabDestination.PROJECTS -> ProjectsAndSyncScreen(viewModel = viewModel)
                        LabDestination.LAB_KB -> LabAndKnowledgeHost(viewModel = viewModel)
                        LabDestination.HUB -> BenchmarkAndSettingsScreen(viewModel = viewModel)
                    }
                }
            }
        }
    }
}

@Composable
private fun LabAndKnowledgeHost(viewModel: LabViewModel) {
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    Column(modifier = Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tabIndex) {
            Tab(
                selected = tabIndex == 0,
                onClick = { tabIndex = 0 },
                text = { Text("Intelligence Lab") },
                icon = { Icon(Icons.Filled.Science, contentDescription = null, modifier = Modifier.size(18.dp)) }
            )
            Tab(
                selected = tabIndex == 1,
                onClick = { tabIndex = 1 },
                text = { Text("Memory & Knowledge") },
                icon = { Icon(Icons.Filled.Memory, contentDescription = null, modifier = Modifier.size(18.dp)) }
            )
        }
        if (tabIndex == 0) {
            IntelligenceLabScreen(viewModel = viewModel, modifier = Modifier.weight(1f))
        } else {
            KnowledgeAndMemoryScreen(viewModel = viewModel, modifier = Modifier.weight(1f))
        }
    }
}
