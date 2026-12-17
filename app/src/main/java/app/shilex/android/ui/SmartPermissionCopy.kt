package app.shilex.android.ui

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.shilex.android.Branding
import app.shilex.android.R
import app.shilex.android.wake.WakePhrase

internal enum class DenialReason { RuntimeDenied, RuntimePermanent, SettingsUnchanged, Unavailable }

@Composable
internal fun permissionTitle(id: ManagedPermissionId): String = stringResource(
    when (id) {
        ManagedPermissionId.Accessibility -> R.string.spm_perm_accessibility_title
        ManagedPermissionId.Microphone -> R.string.spm_perm_mic_title
        ManagedPermissionId.Notifications -> R.string.spm_perm_notifications_title
        ManagedPermissionId.BackgroundService -> R.string.spm_perm_background_title
        ManagedPermissionId.BatteryOptimization -> R.string.spm_perm_battery_title
        ManagedPermissionId.ScreenCapture -> R.string.spm_perm_screen_title
        ManagedPermissionId.Contacts -> R.string.spm_perm_contacts_title
        ManagedPermissionId.Calendar -> R.string.spm_perm_calendar_title
        ManagedPermissionId.DisplayOverApps -> R.string.spm_perm_overlay_title
        ManagedPermissionId.ExactAlarms -> R.string.spm_perm_alarms_title
    },
)

@Composable
internal fun permissionStatusLine(item: ManagedPermissionItem): String = when (item.id) {
    ManagedPermissionId.Accessibility -> stringResource(
        when {
            item.status == PermissionStatus.Granted -> R.string.spm_perm_accessibility_status_on
            item.isConnecting -> R.string.spm_perm_accessibility_status_connecting
            else -> R.string.spm_perm_accessibility_status_off
        },
    )
    ManagedPermissionId.Microphone -> stringResource(
        if (item.status == PermissionStatus.Granted) R.string.spm_perm_mic_status_on else R.string.spm_perm_mic_status_off,
    )
    ManagedPermissionId.Notifications -> stringResource(
        if (item.status == PermissionStatus.Granted) R.string.spm_perm_notifications_status_on else R.string.spm_perm_notifications_status_off,
    )
    ManagedPermissionId.BackgroundService -> stringResource(
        when {
            item.status == PermissionStatus.Granted -> R.string.spm_perm_background_status_on
            item.backgroundRestricted -> R.string.spm_perm_background_status_restricted
            item.needsMicFirst -> R.string.spm_perm_background_status_needs_mic
            else -> R.string.spm_perm_background_status_wake_off
        },
    )
    ManagedPermissionId.BatteryOptimization -> stringResource(
        if (item.status == PermissionStatus.Granted) R.string.spm_perm_battery_status_on else R.string.spm_perm_battery_status_off,
    )
    ManagedPermissionId.ScreenCapture -> stringResource(
        if (item.status == PermissionStatus.Granted) R.string.spm_perm_screen_status_on else R.string.spm_perm_screen_status_off,
    )
    ManagedPermissionId.Contacts -> stringResource(
        if (item.status == PermissionStatus.Granted) R.string.spm_perm_contacts_status_on else R.string.spm_perm_contacts_status_off,
    )
    ManagedPermissionId.Calendar -> if (item.status == PermissionStatus.Granted) {
        stringResource(R.string.spm_perm_calendar_status_on)
    } else {
        stringResource(R.string.spm_perm_calendar_status_off, Branding.ASSISTANT_NAME)
    }
    ManagedPermissionId.DisplayOverApps -> stringResource(
        if (item.status == PermissionStatus.Granted) R.string.spm_perm_overlay_status_on else R.string.spm_perm_overlay_status_off,
    )
    ManagedPermissionId.ExactAlarms -> stringResource(
        if (item.status == PermissionStatus.Granted) R.string.spm_perm_alarms_status_on else R.string.spm_perm_alarms_status_off,
    )
}

@Composable
internal fun permissionReason(id: ManagedPermissionId): String = when (id) {
    ManagedPermissionId.Accessibility -> accessibilityDisclosure()
    ManagedPermissionId.Microphone -> stringResource(R.string.spm_perm_mic_why, Branding.ASSISTANT_NAME, WakePhrase.PHRASE)
    ManagedPermissionId.Notifications -> stringResource(R.string.spm_perm_notifications_why, Branding.ASSISTANT_NAME)
    ManagedPermissionId.BackgroundService -> stringResource(R.string.spm_perm_background_why, Branding.ASSISTANT_NAME)
    ManagedPermissionId.BatteryOptimization -> stringResource(R.string.spm_perm_battery_why, Branding.ASSISTANT_NAME)
    ManagedPermissionId.ScreenCapture -> stringResource(R.string.spm_perm_screen_why, Branding.ASSISTANT_NAME)
    ManagedPermissionId.Contacts -> stringResource(R.string.spm_perm_contacts_why, Branding.ASSISTANT_NAME)
    ManagedPermissionId.Calendar -> stringResource(R.string.spm_perm_calendar_why, Branding.ASSISTANT_NAME)
    ManagedPermissionId.DisplayOverApps -> stringResource(R.string.spm_perm_overlay_why, Branding.ASSISTANT_NAME)
    ManagedPermissionId.ExactAlarms -> stringResource(R.string.spm_perm_alarms_why, Branding.ASSISTANT_NAME)
}

@Composable
internal fun permissionActionLabel(item: ManagedPermissionItem): String = stringResource(
    when (item.id) {
        ManagedPermissionId.Accessibility -> R.string.spm_perm_accessibility_action
        ManagedPermissionId.Microphone -> R.string.spm_perm_mic_action
        ManagedPermissionId.Notifications -> R.string.spm_perm_notifications_action
        ManagedPermissionId.BackgroundService -> when {
            item.needsMicFirst -> R.string.spm_perm_background_action_mic
            item.canEnableWakeDirectly -> R.string.spm_perm_background_action_wake
            else -> R.string.spm_perm_background_action_settings
        }
        ManagedPermissionId.BatteryOptimization -> R.string.spm_perm_battery_action
        ManagedPermissionId.ScreenCapture -> R.string.spm_perm_screen_action
        ManagedPermissionId.Contacts -> R.string.spm_perm_contacts_action
        ManagedPermissionId.Calendar -> R.string.spm_perm_calendar_action
        ManagedPermissionId.DisplayOverApps -> R.string.spm_perm_overlay_action
        ManagedPermissionId.ExactAlarms -> R.string.spm_perm_alarms_action
    },
)

@Composable
internal fun permissionSteps(item: ManagedPermissionItem, manualMode: Boolean): List<String> = when (item.id) {
    ManagedPermissionId.Accessibility -> listOf(
        stringResource(R.string.spm_perm_accessibility_step_1),
        stringResource(R.string.spm_perm_accessibility_step_2),
        stringResource(R.string.spm_perm_accessibility_step_3, Branding.ASSISTANT_NAME, stringResource(R.string.control_label)),
        stringResource(R.string.spm_perm_accessibility_step_4, Branding.ASSISTANT_NAME),
    )
    ManagedPermissionId.Microphone -> if (manualMode) {
        listOf(
            stringResource(R.string.spm_perm_mic_manual_1, Branding.ASSISTANT_NAME),
            stringResource(R.string.spm_perm_mic_manual_2),
            stringResource(R.string.spm_perm_mic_manual_3, Branding.ASSISTANT_NAME),
        )
    } else {
        listOf(
            stringResource(R.string.spm_perm_mic_step_1),
            stringResource(R.string.spm_perm_mic_step_2),
        )
    }
    ManagedPermissionId.Notifications -> if (manualMode || item.runtimePermission == null) {
        listOf(
            stringResource(R.string.spm_perm_notifications_manual_1, Branding.ASSISTANT_NAME),
            stringResource(R.string.spm_perm_notifications_manual_2, Branding.ASSISTANT_NAME),
        )
    } else {
        listOf(
            stringResource(R.string.spm_perm_notifications_step_1),
            stringResource(R.string.spm_perm_notifications_step_2),
        )
    }
    ManagedPermissionId.BackgroundService -> when {
        item.needsMicFirst -> listOf(stringResource(R.string.spm_perm_background_step_mic))
        item.canEnableWakeDirectly -> listOf(
            stringResource(R.string.spm_perm_background_step_wake, WakePhrase.PHRASE, Branding.ASSISTANT_NAME),
        )
        else -> listOf(
            stringResource(R.string.spm_perm_background_step_1),
            stringResource(R.string.spm_perm_background_step_2),
            stringResource(R.string.spm_perm_background_step_3, Branding.ASSISTANT_NAME),
        )
    }
    ManagedPermissionId.BatteryOptimization -> listOf(
        stringResource(R.string.spm_perm_battery_step_1, Branding.ASSISTANT_NAME),
        stringResource(R.string.spm_perm_battery_step_2, Branding.ASSISTANT_NAME),
        stringResource(R.string.spm_perm_battery_step_3, Branding.ASSISTANT_NAME),
    )
    ManagedPermissionId.ScreenCapture -> listOf(
        stringResource(R.string.spm_perm_screen_step_1),
        stringResource(R.string.spm_perm_screen_step_2),
    )
    ManagedPermissionId.Contacts -> if (manualMode) {
        listOf(
            stringResource(R.string.spm_perm_contacts_manual_1, Branding.ASSISTANT_NAME),
            stringResource(R.string.spm_perm_contacts_manual_2, Branding.ASSISTANT_NAME),
        )
    } else {
        listOf(
            stringResource(R.string.spm_perm_contacts_step_1),
            stringResource(R.string.spm_perm_contacts_step_2),
        )
    }
    ManagedPermissionId.Calendar -> if (manualMode) {
        listOf(
            stringResource(R.string.spm_perm_calendar_manual_1, Branding.ASSISTANT_NAME),
            stringResource(R.string.spm_perm_calendar_manual_2, Branding.ASSISTANT_NAME),
        )
    } else {
        listOf(
            stringResource(R.string.spm_perm_calendar_step_1),
            stringResource(R.string.spm_perm_calendar_step_2),
        )
    }
    ManagedPermissionId.DisplayOverApps -> listOf(
        stringResource(R.string.spm_perm_overlay_step_1),
        stringResource(R.string.spm_perm_overlay_step_2, Branding.ASSISTANT_NAME),
        stringResource(R.string.spm_perm_overlay_step_3, Branding.ASSISTANT_NAME),
    )
    ManagedPermissionId.ExactAlarms -> listOf(
        stringResource(R.string.spm_perm_alarms_step_1),
        stringResource(R.string.spm_perm_alarms_step_2, Branding.ASSISTANT_NAME),
    )
}

@Composable
internal fun permissionDeviceTip(id: ManagedPermissionId): String? = when (id) {
    ManagedPermissionId.BatteryOptimization,
    ManagedPermissionId.BackgroundService,
    -> stringResource(oemBatteryTipRes())
    ManagedPermissionId.Accessibility -> {
        val parts = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(stringResource(R.string.spm_oem_accessibility_restricted))
            }
            oemAccessibilityTipRes()?.let { res -> add(stringResource(res, Branding.ASSISTANT_NAME)) }
        }
        parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }
    else -> null
}

@Composable
internal fun denialExplanation(id: ManagedPermissionId, reason: DenialReason): String = when (reason) {
    DenialReason.Unavailable -> stringResource(R.string.spm_reason_unavailable)
    DenialReason.RuntimeDenied -> stringResource(R.string.spm_reason_runtime_denied)
    DenialReason.RuntimePermanent -> stringResource(R.string.spm_reason_runtime_permanent)
    DenialReason.SettingsUnchanged -> when (id) {
        ManagedPermissionId.Accessibility -> stringResource(R.string.spm_perm_accessibility_denied)
        ManagedPermissionId.BackgroundService -> stringResource(R.string.spm_perm_background_denied, Branding.ASSISTANT_NAME)
        ManagedPermissionId.BatteryOptimization -> stringResource(R.string.spm_perm_battery_denied)
        ManagedPermissionId.ScreenCapture -> stringResource(R.string.spm_perm_screen_denied)
        ManagedPermissionId.DisplayOverApps -> stringResource(R.string.spm_perm_overlay_denied, Branding.ASSISTANT_NAME)
        ManagedPermissionId.ExactAlarms -> stringResource(R.string.spm_perm_alarms_denied, Branding.ASSISTANT_NAME)
        else -> stringResource(R.string.spm_reason_settings_unchanged)
    }
}
