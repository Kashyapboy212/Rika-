package app.shilex.android.ui

import android.app.Activity
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shilex.android.Branding
import app.shilex.android.R
import app.shilex.android.assistant.AssistantViewModel
import app.shilex.android.assistant.VoiceService
import app.shilex.android.screen.ScreenCaptureManager
import app.shilex.android.wake.WakePhrase
import kotlinx.coroutines.delay

private const val SPM_CONNECT_ATTEMPTS = 4
private const val SPM_CONNECT_DELAY_MS = 500L

/** Standalone Smart Permission Manager launched from Settings or after enabling Accessibility. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartPermissionScreen(
    assistant: AssistantViewModel,
    autoScannedFromAccessibility: Boolean,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    var externalRescanTick by remember { mutableIntStateOf(0) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.spm_screen_title)) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                navigationIcon = {
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.testTag("spm_back_button"),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.spm_navigate_back),
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { externalRescanTick++ },
                        modifier = Modifier.testTag("spm_rescan_button"),
                    ) {
                        Icon(
                            Icons.Filled.Refresh,
                            contentDescription = stringResource(R.string.spm_rescan_cd),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .widthIn(max = 600.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                Text(
                    stringResource(R.string.spm_subtitle, Branding.ASSISTANT_NAME),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Muted,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
                SmartPermissionManagerPanel(
                    assistant = assistant,
                    autoScannedFromAccessibility = autoScannedFromAccessibility,
                    showInlineRescan = false,
                    externalRescanTick = externalRescanTick,
                    showDoneButton = true,
                    onDone = onClose,
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/**
 * Reusable live permission scanner, one-by-one guided flow, and checklist embedded in both
 * onboarding (right after Accessibility is enabled) and [SmartPermissionScreen].
 */
@Composable
fun SmartPermissionManagerPanel(
    assistant: AssistantViewModel,
    autoScannedFromAccessibility: Boolean = false,
    showInlineRescan: Boolean = true,
    externalRescanTick: Int = 0,
    showDoneButton: Boolean = false,
    onDone: () -> Unit = {},
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    var items by remember { mutableStateOf(scanSmartPermissions(context, assistant)) }
    var includeOptional by rememberSaveable { mutableStateOf(false) }
    var preferredName by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingName by rememberSaveable { mutableStateOf<String?>(null) }
    var skippedNames by rememberSaveable { mutableStateOf(listOf<String>()) }
    var askedNames by rememberSaveable { mutableStateOf(listOf<String>()) }
    var permanentNames by rememberSaveable { mutableStateOf(listOf<String>()) }
    var denialEntries by rememberSaveable { mutableStateOf(listOf<String>()) }
    var feedbackGrantedName by rememberSaveable { mutableStateOf<String?>(null) }
    var rescanTick by remember { mutableIntStateOf(0) }

    val preferredId = preferredName?.toPermissionIdOrNull()
    val skippedIds = remember(skippedNames) { skippedNames.mapNotNull { it.toPermissionIdOrNull() }.toSet() }
    val askedIds = remember(askedNames) { askedNames.mapNotNull { it.toPermissionIdOrNull() }.toSet() }
    val permanentIds = remember(permanentNames) { permanentNames.mapNotNull { it.toPermissionIdOrNull() }.toSet() }
    val denialMap = remember(denialEntries) { decodeDenials(denialEntries) }

    fun setDenial(id: ManagedPermissionId, reason: DenialReason?) {
        val updated = denialMap.toMutableMap()
        if (reason == null) updated.remove(id) else updated[id] = reason
        denialEntries = encodeDenials(updated)
    }

    fun applyScan(fromSettingsReturn: Boolean, finalizeConnecting: Boolean = false) {
        val previousById = items.associateBy { it.id }
        val fresh = scanSmartPermissions(context, assistant)
        items = fresh

        val updatedDenials = denialMap.toMutableMap()
        val updatedSkipped = skippedIds.toMutableSet()
        val updatedPermanent = permanentIds.toMutableSet()
        for (item in fresh) {
            if (item.status == PermissionStatus.Granted) {
                updatedDenials.remove(item.id)
                updatedSkipped.remove(item.id)
                updatedPermanent.remove(item.id)
                if (previousById[item.id]?.status != PermissionStatus.Granted) {
                    feedbackGrantedName = item.id.name
                }
            }
        }

        val pending = pendingName?.toPermissionIdOrNull()
        if (pending != null && fromSettingsReturn) {
            val current = fresh.firstOrNull { it.id == pending }
            when {
                current == null || current.status == PermissionStatus.Granted -> {
                    if (current?.status == PermissionStatus.Granted) {
                        feedbackGrantedName = pending.name
                    }
                    pendingName = null
                    preferredName = null
                }
                current.isConnecting && !finalizeConnecting -> {
                    // Hold pending state briefly while Android finishes binding ControlService.
                }
                else -> {
                    updatedDenials[pending] = updatedDenials[pending] ?: DenialReason.SettingsUnchanged
                    preferredName = pending.name
                    pendingName = null
                }
            }
        }

        denialEntries = encodeDenials(updatedDenials)
        skippedNames = updatedSkipped.map { it.name }
        permanentNames = updatedPermanent.map { it.name }
        if (fresh.any { it.id == ManagedPermissionId.Microphone && it.status == PermissionStatus.Granted } &&
            VoiceService.wakeWordWanted(context)
        ) {
            VoiceService.start(context)
        }
    }

    val captureState by ScreenCaptureManager.state.collectAsStateWithLifecycle()
    LaunchedEffect(captureState) {
        applyScan(fromSettingsReturn = false)
    }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        pendingName = null
        if (res.resultCode == Activity.RESULT_OK && res.data != null) {
            ScreenCaptureManager.onConsentResult(context, res.resultCode, res.data)
            setDenial(ManagedPermissionId.ScreenCapture, null)
            feedbackGrantedName = ManagedPermissionId.ScreenCapture.name
            preferredName = null
        } else {
            ScreenCaptureManager.onConsentCancelled()
            setDenial(ManagedPermissionId.ScreenCapture, DenialReason.SettingsUnchanged)
            preferredName = ManagedPermissionId.ScreenCapture.name
        }
        applyScan(fromSettingsReturn = false)
    }

    val runtimeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val id = pendingName?.toPermissionIdOrNull()
        pendingName = null
        if (id != null) {
            if (id.name !in askedNames) askedNames = askedNames + id.name
            val runtimePerm = items.firstOrNull { it.id == id }?.runtimePermission
            if (granted) {
                setDenial(id, null)
                permanentNames = permanentNames - id.name
                skippedNames = skippedNames - id.name
                feedbackGrantedName = id.name
                preferredName = null
                if (id == ManagedPermissionId.Microphone && VoiceService.wakeWordWanted(context)) {
                    VoiceService.start(context)
                }
            } else {
                val permanent = runtimePerm != null && activity != null &&
                    !ActivityCompat.shouldShowRequestPermissionRationale(activity, runtimePerm)
                if (permanent && id.name !in permanentNames) {
                    permanentNames = permanentNames + id.name
                }
                setDenial(id, if (permanent) DenialReason.RuntimePermanent else DenialReason.RuntimeDenied)
                preferredName = id.name
            }
        }
        applyScan(fromSettingsReturn = false)
    }

    fun triggerItemAction(item: ManagedPermissionItem) {
        feedbackGrantedName = null
        preferredName = item.id.name
        skippedNames = skippedNames - item.id.name

        if (item.id == ManagedPermissionId.ScreenCapture) {
            val consentIntent = ScreenCaptureManager.createConsentIntent(context)
            if (consentIntent != null) {
                pendingName = item.id.name
                ScreenCaptureManager.markRequesting()
                mediaProjectionLauncher.launch(consentIntent)
            } else {
                setDenial(item.id, DenialReason.Unavailable)
            }
            return
        }

        if (item.id == ManagedPermissionId.BackgroundService) {
            when {
                item.needsMicFirst -> {
                    preferredName = ManagedPermissionId.Microphone.name
                    skippedNames = skippedNames - ManagedPermissionId.Microphone.name
                    return
                }
                item.canEnableWakeDirectly -> {
                    assistant.setWakeWord(true)
                    setDenial(item.id, null)
                    preferredName = null
                    applyScan(fromSettingsReturn = false)
                    return
                }
            }
        }

        val runtimePerm = item.runtimePermission
        if (runtimePerm != null) {
            val previouslyBlocked = item.id in permanentIds || (
                item.id in askedIds && activity != null &&
                    !ActivityCompat.shouldShowRequestPermissionRationale(activity, runtimePerm)
                )
            if (!previouslyBlocked) {
                pendingName = item.id.name
                runtimeLauncher.launch(runtimePerm)
                return
            }
        }

        pendingName = item.id.name
        val opened = openManagedPermissionSettings(context, item.id)
        if (!opened) {
            pendingName = null
            setDenial(item.id, DenialReason.Unavailable)
        }
    }

    LifecycleResumeEffect(Unit) {
        applyScan(fromSettingsReturn = true)
        rescanTick++
        onPauseOrDispose { }
    }

    LaunchedEffect(externalRescanTick) {
        if (externalRescanTick > 0) {
            applyScan(fromSettingsReturn = false)
            rescanTick++
        }
    }

    val isAccessibilityConnecting = items.any { it.isConnecting }
    LaunchedEffect(isAccessibilityConnecting, rescanTick) {
        if (isAccessibilityConnecting) {
            repeat(SPM_CONNECT_ATTEMPTS) { attempt ->
                delay(SPM_CONNECT_DELAY_MS)
                val isLast = attempt == SPM_CONNECT_ATTEMPTS - 1
                applyScan(fromSettingsReturn = pendingName == ManagedPermissionId.Accessibility.name, finalizeConnecting = isLast)
                if (items.none { it.isConnecting }) return@LaunchedEffect
            }
        }
    }

    val summary = remember(items) { summarizeSmartPermissions(items) }
    val activeGuidedId = remember(items, preferredId, skippedIds, includeOptional) {
        nextGuidedPermission(items, preferredId, skippedIds, includeOptional)
    }
    val activeItem = activeGuidedId?.let { id -> items.firstOrNull { it.id == id } }
    val remainingInTier = activeItem?.let { current ->
        items.count { it.tier == current.tier && it.status != PermissionStatus.Granted && it.id !in skippedIds }
    } ?: 0
    val remainingOptional = remember(items) {
        items.count { it.tier == PermissionTier.Optional && it.status != PermissionStatus.Granted }
    }
    val requiredItems = remember(items) { items.filter { it.tier == PermissionTier.Required } }
    val optionalItems = remember(items) { items.filter { it.tier == PermissionTier.Optional } }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (autoScannedFromAccessibility) {
            StatusNoticeBanner(
                text = stringResource(R.string.spm_auto_scanned_banner, summary.total),
                dotColor = StatusGranted,
                tag = "spm_auto_scanned_banner",
            )
        }

        feedbackGrantedName?.toPermissionIdOrNull()?.let { grantedId ->
            StatusNoticeBanner(
                text = stringResource(R.string.spm_granted_feedback, permissionTitle(grantedId)),
                dotColor = StatusGranted,
                tag = "spm_granted_feedback",
            )
        }

        SummaryCard(
            summary = summary,
            showInlineRescan = showInlineRescan,
            onRescan = {
                applyScan(fromSettingsReturn = false)
                rescanTick++
            },
        )

        if (summary.allRequiredGranted && activeItem == null) {
            ReadyBannerCard(
                allGranted = summary.allGranted,
                remainingOptional = remainingOptional,
                showDoneButton = showDoneButton,
                onReviewOptional = {
                    includeOptional = true
                    skippedNames = emptyList()
                    preferredName = null
                },
                onDone = onDone,
            )
        } else if (activeItem != null) {
            GuidedPermissionCard(
                item = activeItem,
                remainingInTier = remainingInTier,
                denialReason = denialMap[activeItem.id],
                onPrimaryAction = { triggerItemAction(activeItem) },
                onOpenAppInfo = {
                    pendingName = activeItem.id.name
                    if (!openAppInfoSafely(context)) {
                        pendingName = null
                        setDenial(activeItem.id, DenialReason.Unavailable)
                    }
                },
                onSkip = {
                    if (activeItem.id.name !in skippedNames) {
                        skippedNames = skippedNames + activeItem.id.name
                    }
                    preferredName = null
                },
            )
        } else if (!summary.allRequiredGranted) {
            OutlinedButton(
                onClick = {
                    skippedNames = emptyList()
                    preferredName = null
                    includeOptional = false
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("spm_restart_guide_button"),
            ) {
                Text(stringResource(R.string.spm_guide_start))
            }
        }

        PermissionChecklistSection(
            title = stringResource(R.string.spm_section_required),
            items = requiredItems,
            denialMap = denialMap,
            highlightedId = activeGuidedId,
            onAction = { item -> triggerItemAction(item) },
        )

        PermissionChecklistSection(
            title = stringResource(R.string.spm_section_optional),
            items = optionalItems,
            denialMap = denialMap,
            highlightedId = activeGuidedId,
            onAction = { item ->
                includeOptional = true
                triggerItemAction(item)
            },
        )

        val micGranted = items.any { it.id == ManagedPermissionId.Microphone && it.status == PermissionStatus.Granted }
        if (assistant.wakeWordAvailable && micGranted) {
            var wakeOn by remember { mutableStateOf(assistant.wakeWordOn) }
            LifecycleResumeEffect(Unit) {
                wakeOn = assistant.wakeWordOn
                onPauseOrDispose { }
            }
            Section(stringResource(R.string.onboarding_hands_free_section)) {
                SwitchRow(
                    title = stringResource(R.string.onboarding_wake_word_title),
                    detail = stringResource(R.string.onboarding_wake_word_detail, WakePhrase.PHRASE),
                    checked = wakeOn,
                ) { enabled ->
                    wakeOn = enabled
                    assistant.setWakeWord(enabled)
                    applyScan(fromSettingsReturn = false)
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

        Text(
            stringResource(R.string.spm_security_note, Branding.ASSISTANT_NAME),
            style = MaterialTheme.typography.bodySmall,
            color = Muted,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SummaryCard(
    summary: SmartPermissionSummary,
    showInlineRescan: Boolean,
    onRescan: () -> Unit,
) {
    Section(null) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.spm_summary_counter, summary.granted, summary.total),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.testTag("spm_summary_counter"),
                )
                Text(
                    if (summary.allRequiredGranted) {
                        stringResource(R.string.spm_summary_all_required)
                    } else {
                        stringResource(R.string.spm_summary_required_left, summary.requiredTotal - summary.requiredGranted)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (summary.allRequiredGranted) StatusGranted else Muted,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (showInlineRescan) {
                TextButton(
                    onClick = onRescan,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("spm_rescan_button"),
                ) {
                    Text(stringResource(R.string.spm_rescan))
                }
            }
        }
        FlowRow(
            Modifier.padding(top = 6.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            LegendItem(StatusGranted, stringResource(R.string.spm_legend_granted, summary.granted))
            LegendItem(StatusMissing, stringResource(R.string.spm_legend_missing, summary.missing))
            LegendItem(StatusOptional, stringResource(R.string.spm_legend_optional, summary.optionalOrSetup))
        }
    }
}

@Composable
private fun GuidedPermissionCard(
    item: ManagedPermissionItem,
    remainingInTier: Int,
    denialReason: DenialReason?,
    onPrimaryAction: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onSkip: () -> Unit,
) {
    val title = permissionTitle(item.id)
    val isDenied = denialReason != null
    val steps = permissionSteps(item, manualMode = isDenied)
    val deviceTip = permissionDeviceTip(item.id)
    val showAppInfoShortcut = item.id == ManagedPermissionId.BatteryOptimization ||
        (item.id == ManagedPermissionId.Accessibility && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ||
        (isDenied && item.runtimePermission != null)

    Column(
        Modifier
            .fillMaxWidth()
            .background(Surface, MaterialTheme.shapes.medium)
            .border(1.dp, Accent.copy(alpha = 0.55f), MaterialTheme.shapes.medium)
            .padding(16.dp)
            .testTag("spm_guided_card_${item.id.name.lowercase()}"),
    ) {
        Text(
            text = stringResource(
                if (item.tier == PermissionTier.Required) R.string.spm_guide_label_required else R.string.spm_guide_label_optional,
                1,
                remainingInTier.coerceAtLeast(1),
            ).uppercase(),
            style = MaterialTheme.typography.labelMedium,
            color = Accent,
        )
        Row(
            Modifier.padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PermissionStatusDot(item.status, title, size = 12.dp)
            Text(title, style = MaterialTheme.typography.titleLarge)
        }
        Text(
            stringResource(R.string.spm_guide_why_heading, Branding.ASSISTANT_NAME),
            style = MaterialTheme.typography.labelMedium,
            color = Muted,
            modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
        )
        Text(permissionReason(item.id), style = MaterialTheme.typography.bodyMedium)

        if (isDenied) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
                    .background(StatusMissing.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
                    .padding(12.dp)
                    .testTag("spm_denied_notice"),
            ) {
                Text(
                    denialExplanation(item.id, denialReason),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        Text(
            stringResource(if (isDenied) R.string.spm_guide_manual_heading else R.string.spm_guide_steps_heading),
            style = MaterialTheme.typography.labelMedium,
            color = Muted,
            modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
        )
        steps.forEachIndexed { idx, line ->
            StepBullet(idx + 1, line)
        }

        if (deviceTip != null) {
            Text(
                stringResource(R.string.spm_guide_device_tip, deviceTip),
                style = MaterialTheme.typography.bodySmall,
                color = Muted,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        Spacer(Modifier.height(16.dp))
        val primaryLabel = if (isDenied) {
            stringResource(R.string.spm_guide_retry)
        } else {
            permissionActionLabel(item)
        }
        Button(
            onClick = onPrimaryAction,
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .testTag(if (isDenied) "spm_retry_button" else "spm_guide_action_button"),
        ) {
            Text(primaryLabel)
        }
        if (showAppInfoShortcut) {
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = onOpenAppInfo,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("spm_open_app_info_button"),
            ) {
                Text(stringResource(R.string.spm_guide_open_app_info))
            }
        }
        TextButton(
            onClick = onSkip,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("spm_skip_guided_button"),
        ) {
            Text(stringResource(R.string.spm_guide_skip), color = Muted)
        }
    }
}

@Composable
private fun ReadyBannerCard(
    allGranted: Boolean,
    remainingOptional: Int,
    showDoneButton: Boolean,
    onReviewOptional: () -> Unit,
    onDone: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(StatusGranted.copy(alpha = 0.12f), MaterialTheme.shapes.medium)
            .border(1.dp, StatusGranted.copy(alpha = 0.5f), MaterialTheme.shapes.medium)
            .padding(16.dp)
            .testTag("spm_ready_banner"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(12.dp).background(StatusGranted, CircleShape))
            Text(stringResource(R.string.spm_ready_title), style = MaterialTheme.typography.titleLarge)
        }
        Text(
            stringResource(if (allGranted) R.string.spm_ready_detail_all else R.string.spm_ready_detail_optional),
            style = MaterialTheme.typography.bodyMedium,
            color = Muted,
            modifier = Modifier.padding(top = 6.dp),
        )
        if (remainingOptional > 0 || showDoneButton) {
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (remainingOptional > 0) {
                    OutlinedButton(
                        onClick = onReviewOptional,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("spm_review_optional_button"),
                    ) {
                        Text(stringResource(R.string.spm_guide_review_optional, remainingOptional))
                    }
                }
                if (showDoneButton) {
                    Button(
                        onClick = onDone,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("spm_done_button"),
                    ) {
                        Text(stringResource(R.string.spm_ready_done_button))
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionChecklistSection(
    title: String,
    items: List<ManagedPermissionItem>,
    denialMap: Map<ManagedPermissionId, DenialReason>,
    highlightedId: ManagedPermissionId?,
    onAction: (ManagedPermissionItem) -> Unit,
) {
    Section(title) {
        items.forEachIndexed { index, item ->
            if (index > 0) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }
            val label = permissionTitle(item.id)
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp)
                    .testTag("spm_row_${item.id.name.lowercase()}"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PermissionStatusDot(item.status, label, size = 10.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        label,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (item.id == highlightedId) Accent else MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        permissionStatusLine(item),
                        style = MaterialTheme.typography.bodySmall,
                        color = Muted,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                when {
                    item.status == PermissionStatus.Granted -> Text(
                        stringResource(R.string.spm_row_granted),
                        style = MaterialTheme.typography.labelMedium,
                        color = StatusGranted,
                    )
                    item.isConnecting -> Text(
                        stringResource(R.string.spm_row_connecting),
                        style = MaterialTheme.typography.labelMedium,
                        color = StatusOptional,
                    )
                    else -> TextButton(
                        onClick = { onAction(item) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("spm_action_${item.id.name.lowercase()}"),
                    ) {
                        Text(
                            stringResource(
                                when {
                                    denialMap[item.id] != null -> R.string.spm_row_retry
                                    item.runtimePermission != null -> R.string.spm_row_allow
                                    item.tier == PermissionTier.Optional -> R.string.spm_row_setup
                                    else -> R.string.spm_row_enable
                                },
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun PermissionStatusDot(
    status: PermissionStatus,
    permissionName: String,
    modifier: Modifier = Modifier,
    size: Dp = 10.dp,
) {
    val targetColor = when (status) {
        PermissionStatus.Granted -> StatusGranted
        PermissionStatus.Missing -> StatusMissing
        PermissionStatus.OptionalOrSetup -> StatusOptional
    }
    val animatedColor by animateColorAsState(targetValue = targetColor, label = "permission_dot_color")
    val description = stringResource(
        when (status) {
            PermissionStatus.Granted -> R.string.spm_dot_cd_granted
            PermissionStatus.Missing -> R.string.spm_dot_cd_missing
            PermissionStatus.OptionalOrSetup -> R.string.spm_dot_cd_optional
        },
        permissionName,
    )
    Box(
        modifier
            .size(size)
            .background(animatedColor, CircleShape)
            .semantics { contentDescription = description },
    )
}

@Composable
private fun LegendItem(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Text(label, style = MaterialTheme.typography.bodySmall, color = Muted)
    }
}

@Composable
private fun StatusNoticeBanner(text: String, dotColor: Color, tag: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(dotColor.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(8.dp).background(dotColor, CircleShape))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun StepBullet(number: Int, text: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .padding(top = 1.dp)
                .size(20.dp)
                .background(Accent.copy(alpha = 0.16f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(number.toString(), style = MaterialTheme.typography.labelSmall, color = Accent)
        }
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
    }
}

private fun openAppInfoSafely(context: android.content.Context): Boolean =
    openManagedPermissionSettings(context, ManagedPermissionId.Microphone)

private fun String.toPermissionIdOrNull(): ManagedPermissionId? =
    ManagedPermissionId.entries.firstOrNull { it.name == this }

private fun encodeDenials(map: Map<ManagedPermissionId, DenialReason>): List<String> =
    map.entries.map { "${it.key.name}:${it.value.name}" }

private fun decodeDenials(entries: List<String>): Map<ManagedPermissionId, DenialReason> = buildMap {
    for (entry in entries) {
        val parts = entry.split(':')
        if (parts.size == 2) {
            val id = parts[0].toPermissionIdOrNull()
            val reason = DenialReason.entries.firstOrNull { it.name == parts[1] }
            if (id != null && reason != null) put(id, reason)
        }
    }
}
