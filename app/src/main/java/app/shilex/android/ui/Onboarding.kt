package app.shilex.android.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.shilex.android.Branding
import app.shilex.android.R
import app.shilex.android.assistant.AssistantViewModel
import app.shilex.android.assistant.Phase
import app.shilex.android.assistant.VoiceService
import app.shilex.android.wake.WakePhrase
import kotlinx.coroutines.delay

private enum class Step { Welcome, Key, Accessibility, Permissions, Verify, Ready }

private data class SetupSnapshot(
    val accessibility: AccessibilityState,
    val microphone: Boolean,
    val notifications: Boolean,
    val batteryUnrestricted: Boolean,
)

private const val CONNECT_RECHECK_ATTEMPTS = 4
private const val CONNECT_RECHECK_DELAY_MS = 500L

/**
 * First-launch onboarding sequence:
 * 1. Welcome, 2. Gemini API key, 3. Accessibility permission,
 * 4. Remaining required permissions, 5. Final setup verification, 6. RIKA ready.
 */
@Composable
fun Onboarding(assistant: AssistantViewModel, hasKey: Boolean, onFinished: () -> Unit) {
    val keyOnlyMode = assistant.onboarded && assistant.addingKey
    var index by rememberSaveable { mutableIntStateOf(if (keyOnlyMode) Step.Key.ordinal else 0) }
    var returnToVerify by rememberSaveable { mutableStateOf(false) }
    val step = Step.entries[index]

    val goNext: () -> Unit = {
        when {
            keyOnlyMode -> assistant.addingKey = false
            returnToVerify -> {
                returnToVerify = false
                index = Step.Verify.ordinal
            }
            index < Step.entries.lastIndex -> index++
            else -> onFinished()
        }
    }
    val goBack: () -> Unit = {
        when {
            keyOnlyMode -> assistant.addingKey = false
            returnToVerify -> {
                returnToVerify = false
                index = Step.Verify.ordinal
            }
            index > 0 -> index--
        }
    }
    val jumpFromVerify: (Step) -> Unit = { target ->
        returnToVerify = true
        index = target.ordinal
    }

    BackHandler(enabled = keyOnlyMode || index > 0, onBack = goBack)

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp)
                .padding(horizontal = 24.dp),
        ) {
            if (!keyOnlyMode) {
                Progress(index, Modifier.padding(top = 20.dp, bottom = 4.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        stringResource(R.string.onboarding_step_counter, index + 1, Step.entries.size),
                        style = MaterialTheme.typography.labelMedium,
                        color = Muted,
                    )
                    if (index > 0) {
                        TextButton(
                            onClick = goBack,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("onboarding_back_button"),
                        ) {
                            Text(stringResource(R.string.onboarding_back))
                        }
                    }
                }
            }
            AnimatedContent(step, label = "onboarding_step", modifier = Modifier.weight(1f)) { shown ->
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(top = if (keyOnlyMode) 28.dp else 12.dp, bottom = 24.dp),
                ) {
                    when (shown) {
                        Step.Welcome -> WelcomeStep(goNext)
                        Step.Key -> KeyStep(assistant, hasKey, keyOnlyMode, goNext)
                        Step.Accessibility -> AccessibilityStep(goNext)
                        Step.Permissions -> PermissionsStep(assistant, goNext)
                        Step.Verify -> VerificationStep(assistant, hasKey, jumpFromVerify, goNext)
                        Step.Ready -> ReadyStep(onFinished)
                    }
                }
            }
        }
    }
}

@Composable
private fun WelcomeStep(onNext: () -> Unit) {
    Page(
        title = Branding.ASSISTANT_NAME,
        detail = stringResource(R.string.onboarding_welcome_detail),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 28.dp),
            contentAlignment = Alignment.Center,
        ) {
            Orb(Phase.Listening, Modifier.size(180.dp))
        }
        Text(
            stringResource(R.string.onboarding_welcome_note),
            style = MaterialTheme.typography.bodyMedium,
            color = Muted,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp),
        )
        Primary(
            label = stringResource(R.string.onboarding_get_started),
            onClick = onNext,
            tag = "onboarding_get_started_button",
        )
    }
}

@Composable
private fun KeyStep(
    assistant: AssistantViewModel,
    hasKey: Boolean,
    keyOnlyMode: Boolean,
    onNext: () -> Unit,
) {
    Page(
        title = stringResource(R.string.onboarding_key_title),
        detail = stringResource(R.string.onboarding_key_detail, Branding.ASSISTANT_NAME),
    ) {
        if (hasKey) {
            Text(
                stringResource(R.string.onboarding_key_saved),
                color = Accent,
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(20.dp))
            Primary(
                label = stringResource(R.string.onboarding_continue),
                onClick = onNext,
                tag = "onboarding_key_continue_button",
            )
        } else {
            KeyForm(onSave = { key -> assistant.saveKey(key).also { if (it == null) onNext() } })
            Spacer(Modifier.height(8.dp))
            TextButton(
                onClick = {
                    if (keyOnlyMode) assistant.addingKey = false else onNext()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("onboarding_skip_key_button"),
            ) {
                Text(
                    stringResource(
                        if (keyOnlyMode) R.string.onboarding_cancel else R.string.onboarding_key_skip,
                    ),
                )
            }
        }
    }
}

@Composable
private fun AccessibilityStep(onNext: () -> Unit) {
    val context = LocalContext.current
    var state by remember { mutableStateOf(readAccessibilityState(context)) }
    var recheckTick by remember { mutableIntStateOf(0) }

    val refresh: () -> Unit = {
        state = readAccessibilityState(context)
        recheckTick++
    }

    LifecycleResumeEffect(Unit) {
        refresh()
        onPauseOrDispose { }
    }

    LaunchedEffect(state, recheckTick) {
        if (state == AccessibilityState.Connecting) {
            repeat(CONNECT_RECHECK_ATTEMPTS) {
                delay(CONNECT_RECHECK_DELAY_MS)
                val updated = readAccessibilityState(context)
                state = updated
                if (updated != AccessibilityState.Connecting) return@LaunchedEffect
            }
        }
    }

    val serviceLabel = stringResource(R.string.control_label)
    val (statusDetail, pillLabel, pillColor) = when (state) {
        AccessibilityState.Active -> Triple(
            stringResource(R.string.onboarding_accessibility_status_active),
            stringResource(R.string.onboarding_accessibility_pill_active),
            Accent,
        )
        AccessibilityState.Connecting -> Triple(
            stringResource(R.string.onboarding_accessibility_status_connecting),
            stringResource(R.string.onboarding_accessibility_pill_connecting),
            Warning,
        )
        AccessibilityState.Off -> Triple(
            stringResource(R.string.onboarding_accessibility_status_off),
            stringResource(R.string.onboarding_accessibility_pill_off),
            Warning,
        )
    }

    Page(
        title = stringResource(R.string.onboarding_accessibility_title),
        detail = stringResource(R.string.onboarding_accessibility_detail, Branding.ASSISTANT_NAME),
    ) {
        Section(stringResource(R.string.onboarding_accessibility_status_section)) {
            InfoRow(serviceLabel, statusDetail) {
                Pill(pillLabel, pillColor, dot = false)
            }
        }
        Spacer(Modifier.height(16.dp))
        Section(stringResource(R.string.onboarding_accessibility_why_section, Branding.ASSISTANT_NAME)) {
            Text(
                accessibilityDisclosure(),
                style = MaterialTheme.typography.bodyMedium,
                color = Muted,
                modifier = Modifier.padding(vertical = 10.dp),
            )
        }
        if (state != AccessibilityState.Active) {
            Spacer(Modifier.height(16.dp))
            Section(stringResource(R.string.onboarding_accessibility_steps_section)) {
                GuideLine(1, stringResource(R.string.onboarding_accessibility_step_1))
                GuideLine(2, stringResource(R.string.onboarding_accessibility_step_2))
                GuideLine(3, stringResource(R.string.onboarding_accessibility_step_3, Branding.ASSISTANT_NAME, serviceLabel))
                GuideLine(4, stringResource(R.string.onboarding_accessibility_step_4, Branding.ASSISTANT_NAME))
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Text(
                    stringResource(R.string.onboarding_accessibility_restricted_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = Muted,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            Spacer(Modifier.height(20.dp))
            Primary(
                label = stringResource(R.string.onboarding_accessibility_enable_button),
                onClick = { openAccessibilitySettings(context) },
                tag = "onboarding_enable_accessibility_button",
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { openAppInfoSettings(context) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("onboarding_app_info_button"),
                ) {
                    Text(stringResource(R.string.onboarding_accessibility_app_info))
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(
                    onClick = refresh,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("onboarding_check_accessibility_button"),
                ) {
                    Text(stringResource(R.string.onboarding_check_status))
                }
                TextButton(
                    onClick = onNext,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("onboarding_skip_accessibility_button"),
                ) {
                    Text(stringResource(R.string.onboarding_skip_for_now), color = Muted)
                }
            }
        } else {
            Spacer(Modifier.height(24.dp))
            Primary(
                label = stringResource(R.string.onboarding_continue),
                onClick = onNext,
                tag = "onboarding_accessibility_continue_button",
            )
            Spacer(Modifier.height(6.dp))
            TextButton(
                onClick = { openAccessibilitySettings(context) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("onboarding_open_accessibility_settings_button"),
            ) {
                Text(stringResource(R.string.onboarding_accessibility_open_settings), color = Muted)
            }
        }
    }
}

@Composable
private fun PermissionsStep(assistant: AssistantViewModel, onNext: () -> Unit) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    var snapshot by remember { mutableStateOf(readSetupSnapshot(context, assistant)) }
    var askedMic by rememberSaveable { mutableStateOf(false) }
    var askedNotifications by rememberSaveable { mutableStateOf(false) }
    var wakeOn by remember { mutableStateOf(assistant.wakeWordOn) }

    val refresh: () -> Unit = {
        snapshot = readSetupSnapshot(context, assistant)
        wakeOn = assistant.wakeWordOn
    }

    val requestMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        askedMic = true
        if (granted && VoiceService.wakeWordWanted(context)) {
            VoiceService.start(context)
        }
        refresh()
    }

    val requestNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        askedNotifications = true
        refresh()
    }

    LifecycleResumeEffect(Unit) {
        refresh()
        onPauseOrDispose { }
    }

    Page(
        title = stringResource(R.string.onboarding_permissions_title),
        detail = stringResource(R.string.onboarding_permissions_detail, Branding.ASSISTANT_NAME),
    ) {
        Section(stringResource(R.string.onboarding_permissions_section)) {
            InfoRow(
                title = stringResource(R.string.onboarding_perm_mic_title),
                detail = stringResource(R.string.onboarding_perm_mic_detail, WakePhrase.PHRASE),
            ) {
                if (snapshot.microphone) {
                    Pill(stringResource(R.string.onboarding_pill_allowed), Accent, dot = false)
                } else {
                    ActionLink(
                        label = stringResource(R.string.onboarding_allow),
                        tag = "onboarding_allow_mic_button",
                    ) {
                        val permanentlyDenied = askedMic && activity != null &&
                            !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO)
                        if (permanentlyDenied) {
                            openAppInfoSettings(context)
                        } else {
                            requestMic.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }
                }
            }
            RowDivider()
            InfoRow(
                title = stringResource(R.string.onboarding_perm_notifications_title),
                detail = stringResource(R.string.onboarding_perm_notifications_detail),
            ) {
                if (snapshot.notifications) {
                    Pill(stringResource(R.string.onboarding_pill_allowed), Accent, dot = false)
                } else {
                    ActionLink(
                        label = stringResource(R.string.onboarding_allow),
                        tag = "onboarding_allow_notifications_button",
                    ) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            val permanentlyDenied = askedNotifications && activity != null &&
                                !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.POST_NOTIFICATIONS)
                            if (permanentlyDenied) {
                                openNotificationSettings(context)
                            } else {
                                requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        } else {
                            openNotificationSettings(context)
                        }
                    }
                }
            }
            RowDivider()
            InfoRow(
                title = stringResource(R.string.onboarding_perm_battery_title),
                detail = stringResource(R.string.onboarding_perm_battery_detail, Branding.ASSISTANT_NAME),
            ) {
                if (snapshot.batteryUnrestricted) {
                    Pill(stringResource(R.string.onboarding_pill_unrestricted), Accent, dot = false)
                } else {
                    ActionLink(
                        label = stringResource(R.string.onboarding_open),
                        tag = "onboarding_battery_settings_button",
                    ) {
                        openBatteryOptimizationSettings(context)
                    }
                }
            }
        }

        if (assistant.wakeWordAvailable && snapshot.microphone) {
            Spacer(Modifier.height(16.dp))
            Section(stringResource(R.string.onboarding_hands_free_section)) {
                SwitchRow(
                    title = stringResource(R.string.onboarding_wake_word_title),
                    detail = stringResource(R.string.onboarding_wake_word_detail, WakePhrase.PHRASE),
                    checked = wakeOn,
                ) { enabled ->
                    wakeOn = enabled
                    assistant.setWakeWord(enabled)
                }
                if (assistant.voiceSamplesAvailable) {
                    VoiceSetupRow(
                        assistant.voiceSaved,
                        assistant::recordVoiceSample,
                        assistant::saveVoice,
                        assistant::forgetVoice,
                    )
                }
            }
        }

        Spacer(Modifier.height(24.dp))
        Primary(
            label = stringResource(R.string.onboarding_continue),
            onClick = onNext,
            tag = "onboarding_permissions_continue_button",
        )
    }
}

@Composable
private fun VerificationStep(
    assistant: AssistantViewModel,
    hasKey: Boolean,
    onJumpTo: (Step) -> Unit,
    onNext: () -> Unit,
) {
    val context = LocalContext.current
    var snapshot by remember { mutableStateOf(readSetupSnapshot(context, assistant)) }
    var recheckTick by remember { mutableIntStateOf(0) }

    val refresh: () -> Unit = {
        snapshot = readSetupSnapshot(context, assistant)
        recheckTick++
    }

    LifecycleResumeEffect(Unit) {
        refresh()
        onPauseOrDispose { }
    }

    LaunchedEffect(snapshot.accessibility, recheckTick) {
        if (snapshot.accessibility == AccessibilityState.Connecting) {
            repeat(CONNECT_RECHECK_ATTEMPTS) {
                delay(CONNECT_RECHECK_DELAY_MS)
                val updated = readSetupSnapshot(context, assistant)
                snapshot = updated
                if (updated.accessibility != AccessibilityState.Connecting) return@LaunchedEffect
            }
        }
    }

    val accessibilityActive = snapshot.accessibility == AccessibilityState.Active
    val allReady = hasKey && accessibilityActive && snapshot.microphone &&
        snapshot.notifications && snapshot.batteryUnrestricted
    val coreReady = accessibilityActive && snapshot.microphone && snapshot.notifications

    Page(
        title = stringResource(R.string.onboarding_verify_title),
        detail = stringResource(R.string.onboarding_verify_detail),
    ) {
        Section(stringResource(R.string.onboarding_verify_section)) {
            InfoRow(
                title = stringResource(R.string.onboarding_verify_key_title),
                detail = stringResource(
                    if (hasKey) R.string.onboarding_verify_key_on else R.string.onboarding_verify_key_off,
                ),
            ) {
                if (hasKey) {
                    Pill(stringResource(R.string.onboarding_pill_connected), Accent, dot = false)
                } else {
                    ActionLink(stringResource(R.string.onboarding_add), "onboarding_verify_key_button") {
                        onJumpTo(Step.Key)
                    }
                }
            }
            RowDivider()
            InfoRow(
                title = stringResource(R.string.onboarding_verify_accessibility_title),
                detail = when (snapshot.accessibility) {
                    AccessibilityState.Active -> stringResource(R.string.onboarding_verify_accessibility_on)
                    AccessibilityState.Connecting -> stringResource(R.string.onboarding_verify_accessibility_connecting)
                    AccessibilityState.Off -> stringResource(R.string.onboarding_verify_accessibility_off, Branding.ASSISTANT_NAME)
                },
            ) {
                when (snapshot.accessibility) {
                    AccessibilityState.Active ->
                        Pill(stringResource(R.string.onboarding_accessibility_pill_active), Accent, dot = false)
                    AccessibilityState.Connecting ->
                        Pill(stringResource(R.string.onboarding_accessibility_pill_connecting), Warning, dot = false)
                    AccessibilityState.Off ->
                        ActionLink(stringResource(R.string.onboarding_enable), "onboarding_verify_accessibility_button") {
                            onJumpTo(Step.Accessibility)
                        }
                }
            }
            RowDivider()
            InfoRow(
                title = stringResource(R.string.onboarding_perm_mic_title),
                detail = if (snapshot.microphone) {
                    stringResource(R.string.onboarding_verify_mic_on)
                } else {
                    stringResource(R.string.onboarding_verify_mic_off, Branding.ASSISTANT_NAME)
                },
            ) {
                if (snapshot.microphone) {
                    Pill(stringResource(R.string.onboarding_pill_allowed), Accent, dot = false)
                } else {
                    ActionLink(stringResource(R.string.onboarding_allow), "onboarding_verify_mic_button") {
                        onJumpTo(Step.Permissions)
                    }
                }
            }
            RowDivider()
            InfoRow(
                title = stringResource(R.string.onboarding_perm_notifications_title),
                detail = stringResource(
                    if (snapshot.notifications) R.string.onboarding_verify_notifications_on else R.string.onboarding_verify_notifications_off,
                ),
            ) {
                if (snapshot.notifications) {
                    Pill(stringResource(R.string.onboarding_pill_allowed), Accent, dot = false)
                } else {
                    ActionLink(stringResource(R.string.onboarding_allow), "onboarding_verify_notifications_button") {
                        onJumpTo(Step.Permissions)
                    }
                }
            }
            RowDivider()
            InfoRow(
                title = stringResource(R.string.onboarding_perm_battery_title),
                detail = stringResource(
                    if (snapshot.batteryUnrestricted) R.string.onboarding_verify_battery_on else R.string.onboarding_verify_battery_off,
                ),
            ) {
                if (snapshot.batteryUnrestricted) {
                    Pill(stringResource(R.string.onboarding_pill_unrestricted), Accent, dot = false)
                } else {
                    ActionLink(stringResource(R.string.onboarding_open), "onboarding_verify_battery_button") {
                        openBatteryOptimizationSettings(context)
                    }
                }
            }
        }

        Text(
            text = stringResource(
                when {
                    allReady -> R.string.onboarding_verify_summary_all
                    coreReady -> R.string.onboarding_verify_summary_core
                    else -> R.string.onboarding_verify_summary_missing
                },
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = if (allReady) Accent else Muted,
            modifier = Modifier.padding(top = 14.dp),
        )

        Spacer(Modifier.height(20.dp))
        Primary(
            label = stringResource(R.string.onboarding_continue),
            onClick = onNext,
            tag = "onboarding_verify_continue_button",
        )
        Spacer(Modifier.height(6.dp))
        TextButton(
            onClick = refresh,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("onboarding_recheck_button"),
        ) {
            Text(stringResource(R.string.onboarding_check_again))
        }
    }
}

@Composable
private fun ReadyStep(onFinished: () -> Unit) {
    Page(
        title = stringResource(R.string.onboarding_ready_title, Branding.ASSISTANT_NAME),
        detail = stringResource(R.string.onboarding_ready_detail, WakePhrase.PHRASE),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Orb(Phase.Listening, Modifier.size(156.dp))
        }
        Section(stringResource(R.string.onboarding_ready_examples_section)) {
            ExampleCommand(stringResource(R.string.onboarding_ready_example_time, WakePhrase.PHRASE))
            RowDivider()
            ExampleCommand(stringResource(R.string.onboarding_ready_example_flashlight, WakePhrase.PHRASE))
            RowDivider()
            ExampleCommand(stringResource(R.string.onboarding_ready_example_settings, WakePhrase.PHRASE))
        }
        Spacer(Modifier.height(24.dp))
        Primary(
            label = stringResource(R.string.onboarding_ready_start, Branding.ASSISTANT_NAME),
            onClick = onFinished,
            tag = "onboarding_finish_button",
        )
    }
}

@Composable
private fun GuideLine(number: Int, text: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .padding(top = 1.dp)
                .size(22.dp)
                .background(Accent.copy(alpha = 0.16f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(number.toString(), style = MaterialTheme.typography.labelSmall, color = Accent)
        }
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun ExampleCommand(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(vertical = 10.dp),
    )
}

@Composable
private fun ActionLink(label: String, tag: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag(tag),
    ) {
        Text(label)
    }
}

@Composable
private fun RowDivider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
}

@Composable
private fun Page(title: String, detail: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title, style = MaterialTheme.typography.displaySmall)
    Text(
        detail,
        style = MaterialTheme.typography.bodyLarge,
        color = Muted,
        modifier = Modifier.padding(top = 8.dp, bottom = 20.dp),
    )
    Column(content = content)
}

@Composable
private fun Primary(label: String, onClick: () -> Unit, tag: String) {
    Button(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .testTag(tag),
    ) {
        Text(label)
    }
}

@Composable
private fun Progress(index: Int, modifier: Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Step.entries.forEach { entry ->
            Box(
                Modifier
                    .weight(1f)
                    .height(4.dp)
                    .background(
                        if (entry.ordinal <= index) Accent else MaterialTheme.colorScheme.outlineVariant,
                        RoundedCornerShape(2.dp),
                    ),
            )
        }
    }
}

private fun readSetupSnapshot(context: Context, assistant: AssistantViewModel): SetupSnapshot {
    val micGranted = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.RECORD_AUDIO,
    ) == PackageManager.PERMISSION_GRANTED
    val notificationsEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
    val notificationsGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        notificationsEnabled && ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    } else {
        notificationsEnabled
    }
    return SetupSnapshot(
        accessibility = readAccessibilityState(context),
        microphone = micGranted,
        notifications = notificationsGranted,
        batteryUnrestricted = assistant.batteryExempt,
    )
}

private fun openNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }.onFailure { openAppInfoSettings(context) }
}

private fun openBatteryOptimizationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }.onFailure { openAppInfoSettings(context) }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
