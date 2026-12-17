package app.shilex.android.ui

import android.content.Intent
import android.provider.Settings as AndroidSettings
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shilex.android.agent.AgentActionType
import app.shilex.android.agent.AgentExecutionState
import app.shilex.android.agent.AgentStage
import app.shilex.android.agent.StepStatus
import app.shilex.android.assistant.AssistantViewModel
import app.shilex.android.control.ControlService
import app.shilex.android.screen.AssistStatus
import app.shilex.android.screen.CaptureState
import app.shilex.android.screen.ScreenAssistantState
import app.shilex.android.tools.InstalledApp

/**
 * Dedicated TOOLS hub & Screen Control cockpit:
 * - Screen Understanding (MediaProjection controls, live status, elements, guidance)
 * - Phone Control (App launcher, Back/Home/Scroll, Type text, Read screen)
 * - Task Planner (SEE -> THINK -> PLAN -> CONFIRM -> ACT -> VERIFY workflow & Emergency Stop)
 * - AI Actions (Quick visual screen actions using the active AI provider)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolsScreen(assistant: AssistantViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val screenAssist by assistant.screenAssistant.collectAsStateWithLifecycle()
    val captureState by assistant.captureState.collectAsStateWithLifecycle()
    val agentState by assistant.agentState.collectAsStateWithLifecycle()
    val activeProvider by assistant.activeProvider.collectAsStateWithLifecycle()
    val providerStates by assistant.providerStates.collectAsStateWithLifecycle()

    var accessibilityConnected by remember { mutableStateOf(ControlService.instance != null) }
    var installedApps by remember { mutableStateOf<List<InstalledApp>>(emptyList()) }
    var screenQuestion by rememberSaveable { mutableStateOf("") }
    var taskGoal by rememberSaveable { mutableStateOf("") }
    var appToOpen by rememberSaveable { mutableStateOf("") }
    var textToType by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(Unit) {
        assistant.refreshForegroundApp()
        installedApps = assistant.loadInstalledApps()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                accessibilityConnected = ControlService.instance != null
                assistant.refreshForegroundApp()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val activeUi = providerStates[activeProvider]
    val activeModelLabel = "${activeProvider.shortName} · ${activeUi?.selectedModel ?: ""}".trim(' ', '·')

    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("tools_screen_list"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Tools & Screen Control", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "Active Brain: $activeModelLabel",
                        style = MaterialTheme.typography.bodySmall,
                        color = Accent,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Button(
                    onClick = { assistant.stopAllTasks("Emergency Stop button") },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = StatusMissing,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("tools_emergency_stop_button"),
                ) {
                    Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Emergency Stop")
                }
            }
        }

        // 1. LIVE SCREEN CONTROL STATUS PANEL
        item {
            ScreenControlStatusCard(
                screenAssist = screenAssist,
                captureActive = captureState is CaptureState.Active,
                accessibilityConnected = accessibilityConnected,
                agentState = agentState,
                onStartUnderstanding = { assistant.startScreenAssistant(speakIntro = false) },
                onStopUnderstanding = assistant::stopScreenAssistant,
                onOpenAccessibilitySettings = {
                    context.startActivity(
                        Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                },
            )
        }

        // 2. SCREEN UNDERSTANDING SECTION
        item {
            Section("Screen Understanding") {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(
                            onClick = { assistant.analyzeCurrentScreen(question = screenQuestion, speakResult = true) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("tools_analyze_screen_button"),
                        ) {
                            Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Analyze Screen")
                        }
                        OutlinedButton(
                            onClick = {
                                if (screenAssist.status == AssistStatus.Paused) assistant.resumeScreenAssistant()
                                else assistant.pauseScreenAssistant()
                            },
                            enabled = screenAssist.isRunning,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("tools_pause_resume_button"),
                        ) {
                            Text(if (screenAssist.status == AssistStatus.Paused) "Resume" else "Pause")
                        }
                    }

                    OutlinedTextField(
                        value = screenQuestion,
                        onValueChange = { screenQuestion = it },
                        label = { Text("Ask about what's on screen") },
                        placeholder = { Text("e.g. Screen par kya hai? / Explain this error") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("tools_screen_question_input"),
                    )

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Button(
                            onClick = {
                                val q = screenQuestion.ifBlank { "What is currently on my phone screen and what should I do next?" }
                                assistant.analyzeCurrentScreen(question = q, speakResult = true)
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("tools_ask_screen_button"),
                        ) {
                            Text("Ask AI About Screen")
                        }
                    }

                    screenAssist.errorMessage?.let { err ->
                        Text(err, style = MaterialTheme.typography.bodySmall, color = StatusMissing)
                    }

                    screenAssist.lastAnalysis?.let { analysis ->
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text(
                            "${analysis.appGuess}${if (analysis.screenTitle.isNotBlank()) " — ${analysis.screenTitle}" else ""}",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(analysis.summary, style = MaterialTheme.typography.bodyMedium)
                        if (analysis.answer.isNotBlank()) {
                            Text("Answer: ${analysis.answer}", style = MaterialTheme.typography.bodyMedium, color = Accent)
                        }
                        if (analysis.changeSummary.isNotBlank()) {
                            Text("Screen change: ${analysis.changeSummary}", style = MaterialTheme.typography.bodySmall, color = Muted)
                        }
                        if (analysis.userGuidance.isNotBlank()) {
                            Text("Guidance: ${analysis.userGuidance}", style = MaterialTheme.typography.bodySmall, color = Accent)
                        }
                        if (analysis.keyElements.isNotEmpty()) {
                            Text("Detected UI Elements", style = MaterialTheme.typography.labelLarge)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                analysis.keyElements.take(8).forEach { el ->
                                    Pill("[${el.role}] ${el.label}", Accent, dot = false)
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. TASK PLANNER (SEE -> THINK -> PLAN -> CONFIRM -> ACT -> VERIFY)
        item {
            TaskPlannerSection(
                agentState = agentState,
                taskGoal = taskGoal,
                onGoalChange = { taskGoal = it },
                onExecuteGoal = { assistant.executeAgentTask(taskGoal) },
                onConfirm = assistant::approveAgentAction,
            )
        }

        // 4. PHONE CONTROL
        item {
            Section("Phone Control") {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 10.dp).testTag("tools_phone_control_section"),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        if (accessibilityConnected) {
                            "Accessibility connected: tap, scroll, back, home, open apps, and type are active."
                        } else {
                            "Enable RIKA Accessibility Service above to allow phone navigation and control."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (accessibilityConnected) StatusGranted else StatusOptional,
                    )

                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = appToOpen,
                            onValueChange = { appToOpen = it },
                            label = { Text("App name to open") },
                            placeholder = { Text("YouTube, Settings, Chrome…") },
                            singleLine = true,
                            modifier = Modifier.weight(1f).testTag("tools_open_app_input"),
                        )
                        FilledTonalButton(
                            enabled = appToOpen.isNotBlank(),
                            onClick = { assistant.performDirectPhoneControl(AgentActionType.OPEN_APP, target = appToOpen) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("tools_open_app_button"),
                        ) {
                            Text("Open")
                        }
                    }

                    val quickAppSuggestions = remember(installedApps) {
                        val preferred = listOf("YouTube", "Chrome", "WhatsApp", "Camera", "Clock", "Calculator", "Settings")
                        preferred.filter { name ->
                            name == "Settings" || installedApps.any { it.label.contains(name, ignoreCase = true) }
                        }.take(5)
                    }
                    if (quickAppSuggestions.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            quickAppSuggestions.forEach { appName ->
                                OutlinedButton(
                                    onClick = { assistant.performDirectPhoneControl(AgentActionType.OPEN_APP, target = appName) },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text(appName)
                                }
                            }
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { assistant.performDirectPhoneControl(AgentActionType.PRESS_BACK) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("tools_nav_back_button"),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Back")
                        }
                        OutlinedButton(
                            onClick = { assistant.performDirectPhoneControl(AgentActionType.PRESS_HOME) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("tools_nav_home_button"),
                        ) {
                            Icon(Icons.Filled.Home, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Home")
                        }
                        OutlinedButton(
                            onClick = { assistant.performDirectPhoneControl(AgentActionType.SCROLL_UP) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("tools_scroll_up_button"),
                        ) {
                            Icon(Icons.Filled.KeyboardArrowUp, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Scroll Up")
                        }
                        OutlinedButton(
                            onClick = { assistant.performDirectPhoneControl(AgentActionType.SCROLL_DOWN) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("tools_scroll_down_button"),
                        ) {
                            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Scroll Down")
                        }
                    }

                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = textToType,
                            onValueChange = { textToType = it },
                            label = { Text("Type into active field") },
                            placeholder = { Text("Search query or text…") },
                            singleLine = true,
                            modifier = Modifier.weight(1f).testTag("tools_type_input"),
                        )
                        FilledTonalButton(
                            enabled = textToType.isNotBlank(),
                            onClick = { assistant.performDirectPhoneControl(AgentActionType.TYPE_TEXT, text = textToType) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("tools_type_button"),
                        ) {
                            Text("Type")
                        }
                    }
                }
            }
        }

        // 5. AI ACTIONS
        item {
            Section("AI Actions") {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp).testTag("tools_ai_actions_section"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(
                        onClick = {
                            assistant.analyzeCurrentScreen(
                                question = "Describe what is on my screen clearly and tell me my best options.",
                                speakResult = true,
                            )
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("tools_ai_describe_screen"),
                    ) {
                        Text("Describe Screen")
                    }
                    FilledTonalButton(
                        onClick = {
                            assistant.analyzeCurrentScreen(
                                question = "Summarize this page concisely in bullet points.",
                                speakResult = true,
                            )
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("tools_ai_summarize_page"),
                    ) {
                        Text("Summarize Page")
                    }
                    FilledTonalButton(
                        onClick = {
                            assistant.analyzeCurrentScreen(
                                question = "Explain the main text or message visible on this screen simply.",
                                speakResult = true,
                            )
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("tools_ai_explain_text"),
                    ) {
                        Text("Explain Screen Text")
                    }
                    OutlinedButton(
                        onClick = assistant::performSuggestedScreenStep,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("tools_ai_run_suggested"),
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Run Suggested Step")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScreenControlStatusCard(
    screenAssist: ScreenAssistantState,
    captureActive: Boolean,
    accessibilityConnected: Boolean,
    agentState: AgentExecutionState,
    onStartUnderstanding: () -> Unit,
    onStopUnderstanding: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Surface, MaterialTheme.shapes.medium)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
            .padding(16.dp)
            .animateContentSize()
            .testTag("screen_control_status_card"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Screen Control", style = MaterialTheme.typography.titleMedium)

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Pill(
                text = if (captureActive) "Capture: Active" else "Capture: Off",
                color = if (captureActive) StatusGranted else Muted,
                modifier = Modifier.testTag("status_screen_capture_pill"),
            )
            Pill(
                text = if (accessibilityConnected) "Accessibility: Ready" else "Accessibility: Off",
                color = if (accessibilityConnected) StatusGranted else StatusMissing,
                modifier = Modifier.testTag("status_accessibility_pill"),
            )
            val aiLabel = when (screenAssist.status) {
                AssistStatus.Capturing -> "Capturing"
                AssistStatus.Analyzing -> "Analyzing"
                AssistStatus.Acting -> "Acting"
                AssistStatus.Ready -> "Ready"
                AssistStatus.Paused -> "Paused"
                AssistStatus.RequestingConsent -> "Consent…"
                AssistStatus.Error -> "Needs setup"
                AssistStatus.Off -> "Idle"
            }
            Pill(
                text = "AI Analysis: $aiLabel",
                color = if (screenAssist.status == AssistStatus.Error) StatusMissing else Accent,
                modifier = Modifier.testTag("status_ai_analysis_pill"),
            )
        }

        val currentApp = agentState.currentAppName.ifBlank {
            screenAssist.lastAnalysis?.appGuess.orEmpty().ifBlank { "Open another app or tap Analyze" }
        }
        val currentAction = agentState.currentAction.ifBlank {
            screenAssist.lastActionNote.ifBlank { "Waiting for command" }
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Current App: $currentApp", style = MaterialTheme.typography.bodySmall, color = Muted)
            Text("Current Action: $currentAction", style = MaterialTheme.typography.bodySmall)
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = onStartUnderstanding,
                modifier = Modifier.heightIn(min = 48.dp).testTag("tools_start_screen_understanding"),
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Start Screen Understanding")
            }
            OutlinedButton(
                onClick = onStopUnderstanding,
                modifier = Modifier.heightIn(min = 48.dp).testTag("tools_stop_screen_understanding"),
            ) {
                Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp), tint = StatusMissing)
                Spacer(Modifier.width(6.dp))
                Text("Stop Screen Understanding", color = StatusMissing)
            }
            if (!accessibilityConnected) {
                OutlinedButton(
                    onClick = onOpenAccessibilitySettings,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("tools_enable_accessibility_button"),
                ) {
                    Text("Enable Accessibility")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskPlannerSection(
    agentState: AgentExecutionState,
    taskGoal: String,
    onGoalChange: (String) -> Unit,
    onExecuteGoal: () -> Unit,
    onConfirm: (Boolean) -> Unit,
) {
    val pipelineStages = listOf(
        AgentStage.See,
        AgentStage.Think,
        AgentStage.Plan,
        AgentStage.Confirm,
        AgentStage.Act,
        AgentStage.Verify,
    )

    Section("Task Planner") {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 10.dp).testTag("tools_task_planner_section"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedTextField(
                value = taskGoal,
                onValueChange = onGoalChange,
                label = { Text("Multi-step phone goal") },
                placeholder = { Text("e.g. Open YouTube and scroll down") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("tools_task_goal_input"),
            )
            Button(
                enabled = taskGoal.isNotBlank(),
                onClick = onExecuteGoal,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("tools_run_agent_goal_button"),
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Plan & Run Task")
            }

            // Visual SEE -> THINK -> PLAN -> CONFIRM -> ACT -> VERIFY workflow indicator
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                pipelineStages.forEach { st ->
                    val active = agentState.stage == st
                    val passed = agentState.stage == AgentStage.Completed ||
                        (agentState.stage.stepNumber > st.stepNumber && agentState.stage.stepNumber > 0)
                    val color = when {
                        active -> Accent
                        passed -> StatusGranted
                        else -> Muted
                    }
                    Pill(st.label, color, dot = active || passed)
                }
            }

            if (agentState.isBusy || agentState.steps.isNotEmpty() || agentState.stage == AgentStage.Completed) {
                LinearProgressIndicator(
                    progress = { agentState.progressFraction },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)),
                    color = when (agentState.stage) {
                        AgentStage.Stopped, AgentStage.Failed -> StatusMissing
                        AgentStage.Completed -> StatusGranted
                        else -> Accent
                    },
                )
            }

            Text(
                agentState.statusMessage,
                style = MaterialTheme.typography.bodySmall,
                color = when (agentState.stage) {
                    AgentStage.Failed, AgentStage.Stopped -> StatusMissing
                    AgentStage.Completed -> StatusGranted
                    else -> Accent
                },
            )

            agentState.pendingConfirmation?.let { pending ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.small)
                        .padding(12.dp)
                        .testTag("tools_confirm_dialog_card"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Filled.Warning, contentDescription = null, tint = StatusOptional, modifier = Modifier.size(18.dp))
                        Text("Confirm Sensitive Action", style = MaterialTheme.typography.titleSmall)
                    }
                    Text(pending.title, style = MaterialTheme.typography.titleMedium)
                    Text(pending.reason, style = MaterialTheme.typography.bodySmall, color = Muted)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onConfirm(true) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("tools_confirm_allow_button"),
                        ) {
                            Text("Allow Step")
                        }
                        OutlinedButton(
                            onClick = { onConfirm(false) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("tools_confirm_cancel_button"),
                        ) {
                            Text("Cancel")
                        }
                    }
                }
            }

            if (agentState.steps.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    agentState.steps.forEachIndexed { idx, step ->
                        val stepColor = when (step.status) {
                            StepStatus.Completed -> StatusGranted
                            StepStatus.Running, StepStatus.WaitingConfirmation -> Accent
                            StepStatus.Failed, StepStatus.Blocked -> StatusMissing
                            StepStatus.Skipped -> StatusOptional
                            StepStatus.Pending -> Muted
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                Modifier.size(20.dp).background(stepColor.copy(alpha = 0.16f), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (step.status == StepStatus.Completed) {
                                    Icon(Icons.Filled.Check, contentDescription = null, tint = stepColor, modifier = Modifier.size(13.dp))
                                } else {
                                    Text("${idx + 1}", style = MaterialTheme.typography.labelSmall, color = stepColor)
                                }
                            }
                            Column(Modifier.weight(1f)) {
                                Text(step.title, style = MaterialTheme.typography.bodyMedium)
                                if (step.resultNote.isNotBlank()) {
                                    Text(step.resultNote, style = MaterialTheme.typography.bodySmall, color = Muted)
                                }
                            }
                            Pill(step.status.name, stepColor, dot = false)
                        }
                    }
                }
            }

            if (agentState.finalAnswer.isNotBlank() && agentState.stage == AgentStage.Completed) {
                Text(agentState.finalAnswer, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
