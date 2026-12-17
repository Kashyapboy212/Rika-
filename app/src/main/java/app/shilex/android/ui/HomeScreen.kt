package app.shilex.android.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shilex.android.Branding
import app.shilex.android.assistant.Line
import app.shilex.android.assistant.Phase
import app.shilex.android.assistant.UiState
import app.shilex.android.assistant.VoiceService
import app.shilex.android.learn.HabitKeys
import app.shilex.android.local.ActivityLog
import app.shilex.android.local.LocalCommand
import app.shilex.android.local.LocalPhase
import app.shilex.android.local.MediaKey
import app.shilex.android.screen.AssistStatus
import app.shilex.android.screen.ScreenAssistantState
import app.shilex.android.task.Task
import app.shilex.android.task.TaskState
import app.shilex.android.wake.WakePhrase
import app.shilex.android.wake.WakeState

/** What the assistant is doing, in words and a colour, from the session, local turn, and screen assistant. */
private data class Status(val title: String, val hint: String, val badge: String, val orb: Phase, val live: Boolean)

private fun status(
    state: UiState,
    local: LocalPhase,
    wake: WakeState,
    session: Boolean,
    screenAssist: ScreenAssistantState,
): Status = when {
    screenAssist.status == AssistStatus.Capturing || screenAssist.status == AssistStatus.Analyzing ->
        Status("Analyzing screen", "Understanding visible layout and next steps…", "Vision AI", Phase.Connecting, true)
    screenAssist.status == AssistStatus.Acting ->
        Status("Acting on screen", screenAssist.lastActionNote.ifBlank { "Executing verified step…" }, "Agent active", Phase.Connecting, true)
    local == LocalPhase.Listening -> Status("Listening", "Say a command. Simple ones run on this phone.", "On phone", Phase.Listening, true)
    local == LocalPhase.Doing -> Status("Working", "Doing it on this phone.", "On phone", Phase.Connecting, true)
    local == LocalPhase.Speaking -> Status("Speaking", "Tap the orb to interrupt.", "On phone", Phase.Speaking, true)
    state.phase == Phase.Connecting -> Status("Thinking", "Connecting to Gemini…", "Gemini", Phase.Connecting, true)
    state.phase == Phase.Listening -> Status("Listening", "Talk any time, in your language.", "Gemini", Phase.Listening, true)
    state.phase == Phase.Speaking -> Status("Speaking", "Tap the orb to cut in.", "Gemini", Phase.Speaking, true)
    screenAssist.status == AssistStatus.Ready -> Status(
        "Screen Assist",
        screenAssist.lastAnalysis?.userGuidance?.ifBlank { screenAssist.lastAnalysis.summary }
            ?: "Screen understanding ready. Open another app and tap Analyze or use your voice.",
        "Screen ready",
        Phase.Off,
        false,
    )
    session && state.problem == null -> Status(
        "Active",
        "The screen stays on. Say \"${WakePhrase.PHRASE}\" for the next command, or \"${WakePhrase.PHRASE} off\" to finish.",
        "${Branding.ASSISTANT_NAME} active",
        Phase.Off,
        false,
    )
    else -> Status(
        "Standby",
        state.problem ?: when (wake) {
            WakeState.Listening -> "Say \"${WakePhrase.PHRASE}\", or tap the mic."
            WakeState.MicBusy -> "Another app is using the microphone, so \"${WakePhrase.PHRASE}\" can't be heard right now."
            WakeState.Starting -> "Starting to listen for \"${WakePhrase.PHRASE}\"…"
            WakeState.Off -> "Tap the mic to talk."
        },
        when (wake) {
            WakeState.Listening -> "Listening for \"${WakePhrase.PHRASE}\""
            WakeState.MicBusy -> "Mic busy"
            WakeState.Starting -> "Starting"
            WakeState.Off -> "Mic off"
        },
        Phase.Off,
        false,
    )
}

@Composable
fun HomeScreen(
    state: UiState,
    localPhase: LocalPhase,
    level: Float,
    task: Task?,
    activity: List<ActivityLog.Entry>,
    wakeOn: Boolean,
    screenAssist: ScreenAssistantState,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onStopAllTasks: () -> Unit,
    onInterrupt: () -> Unit,
    onMicDenied: () -> Unit,
    onPermissionAnswered: (Boolean) -> Unit,
    onQuick: (LocalCommand) -> String,
    onStartScreenAssist: () -> Unit,
    onPauseScreenAssist: () -> Unit,
    onResumeScreenAssist: () -> Unit,
    onStopScreenAssist: () -> Unit,
    onAnalyzeScreen: () -> Unit,
    onPerformScreenStep: () -> Unit,
    onOpenTools: () -> Unit = {},
    onSeeActivity: () -> Unit,
    favourites: List<LocalCommand> = emptyList(),
) {
    val context = LocalContext.current
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) onStart() else onMicDenied()
    }
    val askForTool = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), onPermissionAnswered)
    LaunchedEffect(state.permissionNeeded) {
        state.permissionNeeded?.let(askForTool::launch)
    }
    val startListening = {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted) onStart() else askMic.launch(Manifest.permission.RECORD_AUDIO)
    }
    val wake by VoiceService.wakeState.collectAsStateWithLifecycle()
    val session by app.shilex.android.control.ControlSession.active.collectAsStateWithLifecycle()
    val now = status(state, localPhase, wake, session, screenAssist)
    val problem = state.problem != null && !now.live
    val anyWorkRunning = now.live ||
        screenAssist.isRunning ||
        (task != null && task.state in setOf(
            TaskState.Understanding,
            TaskState.Planning,
            TaskState.AnalyzingScreen,
            TaskState.Executing,
            TaskState.Verifying,
            TaskState.AwaitingConfirmation,
        ))

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(Branding.ASSISTANT_NAME, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            if (screenAssist.isRunning) {
                val screenBadgeColor = when (screenAssist.status) {
                    AssistStatus.Paused -> StatusOptional
                    AssistStatus.Error -> StatusMissing
                    else -> StatusGranted
                }
                Pill("Screen", screenBadgeColor, modifier = Modifier.testTag("home_screen_status_pill"))
            }
            Pill(now.badge, if (now.live) Accent else Muted, modifier = Modifier.testTag("home_ai_activity_pill"))
        }

        if (wake == WakeState.Off && !session && !screenAssist.isRunning) MicOffCard()

        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            Orb(
                phase = now.orb,
                level = level,
                modifier = Modifier
                    .size(200.dp)
                    .semantics { contentDescription = "${Branding.ASSISTANT_NAME}: ${now.title}" }
                    .clickable(remember { MutableInteractionSource() }, indication = null) {
                        when {
                            localPhase == LocalPhase.Speaking -> onInterrupt()
                            state.phase == Phase.Off -> if (localPhase == LocalPhase.Idle) startListening()
                            state.phase == Phase.Speaking -> onInterrupt()
                            else -> Unit
                        }
                    },
            )
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AnimatedContent(now.title, label = "status", modifier = Modifier.weight(1f)) { title ->
                Text(title, style = MaterialTheme.typography.displaySmall)
            }
            if (anyWorkRunning) {
                OutlinedButton(
                    onClick = onStopAllTasks,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusMissing),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("emergency_stop_task_button"),
                ) {
                    Text("Stop Task")
                }
            }
        }
        Text(
            now.hint,
            style = MaterialTheme.typography.bodyMedium,
            color = if (problem) Warning else Muted,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp),
        )

        ScreenAssistantCard(
            state = screenAssist,
            onStart = onStartScreenAssist,
            onPause = onPauseScreenAssist,
            onResume = onResumeScreenAssist,
            onStop = onStopScreenAssist,
            onAnalyze = onAnalyzeScreen,
            onPerformStep = onPerformScreenStep,
            onOpenTools = onOpenTools,
            modifier = Modifier.padding(bottom = 12.dp),
        )

        // The task in progress, or one that just finished (2 minutes).
        val recentTask = task?.takeIf { now.live || System.currentTimeMillis() - it.at < TASK_SHOWN_MS }
        recentTask?.let {
            TaskCard(
                task = it,
                modifier = Modifier.padding(bottom = 12.dp),
                onStopTask = onStopAllTasks,
            )
        }

        if (state.phase != Phase.Off && state.lines.isNotEmpty()) {
            Conversation(state.lines, Modifier.fillMaxWidth().weight(1f))
        } else {
            QuickActions(onQuick, favourites)
            Spacer(Modifier.height(14.dp))
            Recent(activity.take(2), onSeeActivity)
        }

        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            val live = now.live
            TypeField(Modifier.weight(1f))
            FilledIconButton(
                onClick = { if (live) onStop() else startListening() },
                modifier = Modifier.size(64.dp),
                colors = if (live) {
                    IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface)
                } else {
                    IconButtonDefaults.filledIconButtonColors()
                },
            ) {
                Icon(if (live) Icons.Filled.Close else MicIcon, contentDescription = if (live) "Stop" else "Talk", modifier = Modifier.size(30.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScreenAssistantCard(
    state: ScreenAssistantState,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onAnalyze: () -> Unit,
    onPerformStep: () -> Unit,
    onOpenTools: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (pillLabel, pillColor) = when (state.status) {
        AssistStatus.Off -> "Off" to Muted
        AssistStatus.RequestingConsent -> "Approve…" to StatusOptional
        AssistStatus.Ready -> "Active" to StatusGranted
        AssistStatus.Capturing, AssistStatus.Analyzing -> "Analyzing…" to Accent
        AssistStatus.Acting -> "Acting…" to Accent
        AssistStatus.Paused -> "Paused" to StatusOptional
        AssistStatus.Error -> "Needs setup" to StatusMissing
    }
    Column(
        modifier
            .fillMaxWidth()
            .background(Surface, MaterialTheme.shapes.medium)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
            .padding(14.dp)
            .animateContentSize()
            .testTag("home_screen_assistant_card"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Live Screen Assistant", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Pill(pillLabel, pillColor)
        }
        val summaryLine = state.errorMessage
            ?: state.lastAnalysis?.let { analysis ->
                buildString {
                    append(analysis.appGuess)
                    if (analysis.screenTitle.isNotBlank()) append(" · ").append(analysis.screenTitle)
                    append(": ").append(analysis.summary)
                    if (analysis.changeSummary.isNotBlank()) append("\nChange: ").append(analysis.changeSummary)
                    if (analysis.suggestedNextStep.isNotBlank()) append("\nNext: ").append(analysis.suggestedNextStep)
                }
            }
            ?: state.lastActionNote.ifBlank { null }
            ?: "Analyze apps visually, explain buttons, track screen changes, and guide actions step by step."
        Text(
            summaryLine,
            style = MaterialTheme.typography.bodySmall,
            color = if (state.errorMessage != null) Warning else Muted,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (!state.isRunning || state.status == AssistStatus.Error) {
                FilledTonalButton(
                    onClick = onStart,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("screen_assist_start_button"),
                ) {
                    Text("Start Screen Assist")
                }
                OutlinedButton(
                    onClick = onAnalyze,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("screen_assist_analyze_once_button"),
                ) {
                    Text("Analyze Screen")
                }
            } else {
                FilledTonalButton(
                    enabled = state.status != AssistStatus.Paused,
                    onClick = onAnalyze,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("screen_assist_analyze_button"),
                ) {
                    Text("Analyze")
                }
                if (state.lastAnalysis != null && state.status == AssistStatus.Ready) {
                    OutlinedButton(
                        onClick = onPerformStep,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("screen_assist_step_button"),
                    ) {
                        Text("Run Next Step")
                    }
                }
                OutlinedButton(
                    onClick = if (state.status == AssistStatus.Paused) onResume else onPause,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("screen_assist_pause_button"),
                ) {
                    Text(if (state.status == AssistStatus.Paused) "Resume" else "Pause")
                }
                TextButton(
                    onClick = onStop,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("screen_assist_stop_button"),
                ) {
                    Text("Stop", color = StatusMissing)
                }
            }
            TextButton(
                onClick = onOpenTools,
                modifier = Modifier.heightIn(min = 48.dp).testTag("home_open_screen_control_button"),
            ) {
                Text("Screen Control", color = Accent)
            }
        }
    }
}

/** One-tap phone actions; they run here, with no network. */
@Composable
private fun QuickActions(onQuick: (LocalCommand) -> String, favourites: List<LocalCommand>) {
    var torchOn by remember { mutableStateOf(false) }
    var answer by remember { mutableStateOf<String?>(null) }
    val learned = favourites.mapNotNull { command -> HabitKeys.key(command)?.let { HabitKeys.describe(it).replaceFirstChar(Char::uppercase) to { command } } }
    val defaults = listOf(
        (if (torchOn) "Torch off" else "Torch") to {
            torchOn = !torchOn
            LocalCommand.Torch(torchOn)
        },
        "Battery" to { LocalCommand.Battery },
        "Time" to { LocalCommand.Time },
        "Pause" to { LocalCommand.Media(MediaKey.Pause) },
    )
    val actions = (learned + defaults.filter { d -> learned.none { it.first.startsWith(d.first, ignoreCase = true) } }).take(4)
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            actions.forEach { (label, command) ->
                Box(
                    Modifier
                        .weight(1f)
                        .background(Surface, MaterialTheme.shapes.small)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small)
                        .clickable { answer = onQuick(command()) }
                        .padding(vertical = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
            }
        }
        answer?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Muted, modifier = Modifier.padding(top = 8.dp, start = 4.dp)) }
    }
}

@Composable
private fun Recent(entries: List<ActivityLog.Entry>, onSeeAll: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("RECENT", style = MaterialTheme.typography.titleSmall, color = Muted, modifier = Modifier.weight(1f).padding(start = 4.dp))
        TextButton(onClick = onSeeAll) { Text("See all") }
    }
    if (entries.isEmpty()) {
        Text("Nothing yet. What you ask shows up here.", style = MaterialTheme.typography.bodySmall, color = Muted, modifier = Modifier.padding(start = 4.dp))
    }
    entries.forEach { ActivityRow(it) }
}

@Composable
private fun Conversation(lines: List<Line>, modifier: Modifier) {
    val list = rememberLazyListState()
    LaunchedEffect(lines.size, lines.lastOrNull()?.text) {
        if (lines.isNotEmpty()) list.animateScrollToItem(lines.lastIndex)
    }
    LazyColumn(modifier, state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(lines, key = { it.id }) { line ->
            Box(Modifier.fillMaxWidth(), contentAlignment = if (line.fromUser) Alignment.CenterEnd else Alignment.CenterStart) {
                Text(
                    line.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (line.fromUser) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .background(if (line.fromUser) Accent else Surface, RoundedCornerShape(16.dp))
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                )
            }
        }
    }
}

private const val TASK_SHOWN_MS = 2 * 60_000L
