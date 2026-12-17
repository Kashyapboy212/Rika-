package app.shilex.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shilex.android.R
import app.shilex.android.assistant.AssistantViewModel
import app.shilex.android.assistant.UiState
import app.shilex.android.local.ActivityLog
import app.shilex.android.local.LocalPhase
import app.shilex.android.task.Task
import kotlinx.coroutines.delay

private const val SPLASH_DURATION_MS = 1_100L

private enum class Tab(val label: String, val icon: ImageVector) {
    Home("Home", Icons.Filled.Home),
    Tools("Tools", Icons.Filled.Build),
    Automations("Automations", Icons.Filled.Star),
    Activity("Activity", Icons.AutoMirrored.Filled.List),
    Settings("Settings", Icons.Filled.Settings),
}

@Composable
fun ShilexApp(assistant: AssistantViewModel) {
    val state by assistant.state.collectAsStateWithLifecycle()
    val localPhase by assistant.localPhase.collectAsStateWithLifecycle()
    val activity by assistant.activity.collectAsStateWithLifecycle()
    val wakeWord by assistant.wakeWord.collectAsStateWithLifecycle()
    val level by assistant.level.collectAsStateWithLifecycle()
    val task by assistant.task.collectAsStateWithLifecycle()
    var onboarded by rememberSaveable { mutableStateOf(assistant.onboarded) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var showSplash by rememberSaveable { mutableStateOf(true) }

    LaunchedEffect(showSplash) {
        if (showSplash) {
            delay(SPLASH_DURATION_MS)
            showSplash = false
        }
    }

    ShilexTheme {
        Surface(color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground) {
            Box(Modifier.fillMaxSize()) {
                Content(assistant, state, localPhase, level, task, activity, wakeWord, onboarded, { onboarded = true }, tab) { tab = it }
                AnimatedVisibility(
                    visible = showSplash,
                    exit = fadeOut(animationSpec = tween(durationMillis = 250)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(colorResource(R.color.splash_background))
                            .testTag("rika_splash_screen")
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { showSplash = false },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            painter = painterResource(R.drawable.rika_ai_logo),
                            contentDescription = stringResource(R.string.splash_logo_description),
                            modifier = Modifier
                                .sizeIn(maxWidth = 280.dp, maxHeight = 280.dp)
                                .fillMaxWidth(0.72f)
                                .aspectRatio(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Content(
    assistant: AssistantViewModel,
    state: UiState,
    localPhase: LocalPhase,
    level: Float,
    task: Task?,
    activity: List<ActivityLog.Entry>,
    wakeWord: Boolean,
    onboarded: Boolean,
    onOnboarded: () -> Unit,
    tab: Int,
    setTab: (Int) -> Unit,
) {
    // No Gemini key is fine: voice navigation and local commands work without one.
    if (!onboarded || (assistant.addingKey && !state.hasKey)) {
        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
            Onboarding(assistant, state.hasKey) {
                assistant.onboarded = true
                assistant.addingKey = false
                onOnboarded()
            }
        }
        return
    }
    var showPermissionManager by rememberSaveable { mutableStateOf(false) }
    var permissionManagerAutoScanned by rememberSaveable { mutableStateOf(false) }
    if (showPermissionManager) {
        SmartPermissionScreen(
            assistant = assistant,
            autoScannedFromAccessibility = permissionManagerAutoScanned,
            onClose = {
                showPermissionManager = false
                permissionManagerAutoScanned = false
            },
        )
        return
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 0.dp) {
                Tab.entries.forEach {
                    NavigationBarItem(
                        selected = tab == it.ordinal,
                        onClick = { setTab(it.ordinal) },
                        icon = { Icon(it.icon, contentDescription = null) },
                        label = { Text(it.label) },
                        colors = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primaryContainer),
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            val screenAssist by assistant.screenAssistant.collectAsStateWithLifecycle()
            when (Tab.entries[tab]) {
                Tab.Home -> HomeScreen(
                    state = state,
                    localPhase = localPhase,
                    level = level,
                    task = task,
                    activity = activity,
                    wakeOn = assistant.wakeWordAvailable && wakeWord,
                    screenAssist = screenAssist,
                    onStart = assistant::start,
                    onStop = assistant::stop,
                    onStopAllTasks = { assistant.stopAllTasks("Stop Task button") },
                    onInterrupt = assistant::interrupt,
                    onMicDenied = assistant::micUnavailable,
                    onPermissionAnswered = assistant::permissionAnswered,
                    onQuick = assistant::quick,
                    onStartScreenAssist = { assistant.startScreenAssistant() },
                    onPauseScreenAssist = assistant::pauseScreenAssistant,
                    onResumeScreenAssist = assistant::resumeScreenAssistant,
                    onStopScreenAssist = assistant::stopScreenAssistant,
                    onAnalyzeScreen = { assistant.analyzeCurrentScreen(speakResult = false) },
                    onPerformScreenStep = assistant::performSuggestedScreenStep,
                    onOpenTools = { setTab(Tab.Tools.ordinal) },
                    onSeeActivity = { setTab(Tab.Activity.ordinal) },
                    favourites = remember(activity.size) { assistant.favourites() },
                )
                Tab.Tools -> ToolsScreen(assistant)
                Tab.Automations -> AutomationsScreen()
                Tab.Activity -> ActivityScreen(
                    activity,
                    assistant::clearActivity,
                    quiet = state.phase == app.shilex.android.assistant.Phase.Off && localPhase == LocalPhase.Idle && task == null,
                )
                Tab.Settings -> SettingsScreen(assistant) { autoScanned ->
                    permissionManagerAutoScanned = autoScanned
                    showPermissionManager = true
                }
            }
        }
    }
}
