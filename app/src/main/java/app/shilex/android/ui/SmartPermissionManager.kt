package app.shilex.android.ui

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.AlarmManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.shilex.android.R
import app.shilex.android.assistant.AssistantViewModel
import app.shilex.android.calendar.PhoneCalendar
import app.shilex.android.data.Settings as AppSettings
import app.shilex.android.orb.FloatingOrb
import app.shilex.android.screen.ScreenCaptureManager
import app.shilex.android.wake.WakeEngine

enum class ManagedPermissionId {
    Accessibility,
    Microphone,
    Notifications,
    BackgroundService,
    BatteryOptimization,
    ScreenCapture,
    Contacts,
    Calendar,
    DisplayOverApps,
    ExactAlarms,
}

enum class PermissionTier { Required, Optional }

enum class PermissionStatus {
    /** Green dot: verified enabled directly from Android. */
    Granted,

    /** Red dot: required permission is currently missing or restricted. */
    Missing,

    /** Yellow dot: optional permission is off, or a service needs additional setup. */
    OptionalOrSetup,
}

internal data class PermissionSignals(
    val accessibility: AccessibilityState,
    val microphoneGranted: Boolean,
    val notificationsGranted: Boolean,
    val notificationsRuntimeGranted: Boolean = notificationsGranted,
    val backgroundRestricted: Boolean,
    val wakeWordAvailable: Boolean,
    val wakeWordEnabled: Boolean,
    val batteryUnrestricted: Boolean,
    val screenCaptureActive: Boolean = false,
    val contactsGranted: Boolean,
    val calendarGranted: Boolean,
    val overlayAllowed: Boolean,
    val sdkInt: Int,
    val exactAlarmsAllowed: Boolean,
)

data class ManagedPermissionItem(
    val id: ManagedPermissionId,
    val tier: PermissionTier,
    val status: PermissionStatus,
    val runtimePermission: String? = null,
    val isConnecting: Boolean = false,
    val backgroundRestricted: Boolean = false,
    val needsMicFirst: Boolean = false,
    val canEnableWakeDirectly: Boolean = false,
)

data class SmartPermissionSummary(
    val granted: Int,
    val missing: Int,
    val optionalOrSetup: Int,
    val total: Int,
    val requiredGranted: Int,
    val requiredTotal: Int,
) {
    val allRequiredGranted: Boolean get() = requiredGranted == requiredTotal
    val allGranted: Boolean get() = granted == total
}

/**
 * Pure evaluator converting real Android permission/service signals into ordered checklist items.
 * Only covers permissions actually declared in AndroidManifest.xml and used by existing RIKA features.
 */
internal fun evaluateSmartPermissions(signals: PermissionSignals): List<ManagedPermissionItem> {
    val accessibilityStatus = when (signals.accessibility) {
        AccessibilityState.Active -> PermissionStatus.Granted
        AccessibilityState.Connecting -> PermissionStatus.OptionalOrSetup
        AccessibilityState.Off -> PermissionStatus.Missing
    }
    val needsMicFirst = !signals.backgroundRestricted && !signals.microphoneGranted
    val canEnableWakeDirectly = !signals.backgroundRestricted &&
        signals.microphoneGranted &&
        signals.wakeWordAvailable &&
        !signals.wakeWordEnabled
    val backgroundStatus = when {
        signals.backgroundRestricted -> PermissionStatus.Missing
        needsMicFirst -> PermissionStatus.OptionalOrSetup
        canEnableWakeDirectly -> PermissionStatus.OptionalOrSetup
        else -> PermissionStatus.Granted
    }

    return buildList {
        add(
            ManagedPermissionItem(
                id = ManagedPermissionId.Accessibility,
                tier = PermissionTier.Required,
                status = accessibilityStatus,
                isConnecting = signals.accessibility == AccessibilityState.Connecting,
            ),
        )
        add(
            ManagedPermissionItem(
                id = ManagedPermissionId.Microphone,
                tier = PermissionTier.Required,
                status = if (signals.microphoneGranted) PermissionStatus.Granted else PermissionStatus.Missing,
                runtimePermission = Manifest.permission.RECORD_AUDIO,
            ),
        )
        add(
            ManagedPermissionItem(
                id = ManagedPermissionId.Notifications,
                tier = PermissionTier.Required,
                status = if (signals.notificationsGranted) PermissionStatus.Granted else PermissionStatus.Missing,
                runtimePermission = if (signals.sdkInt >= Build.VERSION_CODES.TIRAMISU && !signals.notificationsRuntimeGranted) {
                    Manifest.permission.POST_NOTIFICATIONS
                } else {
                    null
                },
            ),
        )
        add(
            ManagedPermissionItem(
                id = ManagedPermissionId.BackgroundService,
                tier = PermissionTier.Required,
                status = backgroundStatus,
                backgroundRestricted = signals.backgroundRestricted,
                needsMicFirst = needsMicFirst,
                canEnableWakeDirectly = canEnableWakeDirectly,
            ),
        )
        add(
            ManagedPermissionItem(
                id = ManagedPermissionId.BatteryOptimization,
                tier = PermissionTier.Optional,
                status = if (signals.batteryUnrestricted) PermissionStatus.Granted else PermissionStatus.OptionalOrSetup,
            ),
        )
        add(
            ManagedPermissionItem(
                id = ManagedPermissionId.ScreenCapture,
                tier = PermissionTier.Optional,
                status = if (signals.screenCaptureActive) PermissionStatus.Granted else PermissionStatus.OptionalOrSetup,
            ),
        )
        add(
            ManagedPermissionItem(
                id = ManagedPermissionId.Contacts,
                tier = PermissionTier.Optional,
                status = if (signals.contactsGranted) PermissionStatus.Granted else PermissionStatus.OptionalOrSetup,
                runtimePermission = Manifest.permission.READ_CONTACTS,
            ),
        )
        add(
            ManagedPermissionItem(
                id = ManagedPermissionId.Calendar,
                tier = PermissionTier.Optional,
                status = if (signals.calendarGranted) PermissionStatus.Granted else PermissionStatus.OptionalOrSetup,
                runtimePermission = PhoneCalendar.PERMISSION,
            ),
        )
        add(
            ManagedPermissionItem(
                id = ManagedPermissionId.DisplayOverApps,
                tier = PermissionTier.Optional,
                status = if (signals.overlayAllowed) PermissionStatus.Granted else PermissionStatus.OptionalOrSetup,
            ),
        )
        if (signals.sdkInt >= Build.VERSION_CODES.S) {
            add(
                ManagedPermissionItem(
                    id = ManagedPermissionId.ExactAlarms,
                    tier = PermissionTier.Optional,
                    status = if (signals.exactAlarmsAllowed) PermissionStatus.Granted else PermissionStatus.OptionalOrSetup,
                ),
            )
        }
    }
}

internal fun summarizeSmartPermissions(items: List<ManagedPermissionItem>): SmartPermissionSummary {
    var granted = 0
    var missing = 0
    var optionalOrSetup = 0
    var requiredGranted = 0
    var requiredTotal = 0
    for (item in items) {
        when (item.status) {
            PermissionStatus.Granted -> granted++
            PermissionStatus.Missing -> missing++
            PermissionStatus.OptionalOrSetup -> optionalOrSetup++
        }
        if (item.tier == PermissionTier.Required) {
            requiredTotal++
            if (item.status == PermissionStatus.Granted) requiredGranted++
        }
    }
    return SmartPermissionSummary(
        granted = granted,
        missing = missing,
        optionalOrSetup = optionalOrSetup,
        total = items.size,
        requiredGranted = requiredGranted,
        requiredTotal = requiredTotal,
    )
}

/**
 * Picks the next permission to guide the user through, keeping [preferredId] focused if it still
 * needs attention and prioritizing required items ahead of optional ones.
 */
internal fun nextGuidedPermission(
    items: List<ManagedPermissionItem>,
    preferredId: ManagedPermissionId?,
    skippedIds: Set<ManagedPermissionId>,
    includeOptional: Boolean,
): ManagedPermissionId? {
    val preferred = preferredId?.let { id -> items.firstOrNull { it.id == id } }
    if (preferred != null && preferred.status != PermissionStatus.Granted && preferred.id !in skippedIds) {
        return preferred.id
    }
    val nextRequired = items.firstOrNull {
        it.tier == PermissionTier.Required &&
            it.status != PermissionStatus.Granted &&
            it.id !in skippedIds
    }
    if (nextRequired != null) return nextRequired.id
    if (!includeOptional) return null
    return items.firstOrNull {
        it.tier == PermissionTier.Optional &&
            it.status != PermissionStatus.Granted &&
            it.id !in skippedIds
    }?.id
}

/** Reads verified real-time permission and service states directly from Android APIs. */
internal fun readSmartPermissionSignals(
    context: Context,
    assistant: AssistantViewModel,
): PermissionSignals {
    val micGranted = hasRuntimePermission(context, Manifest.permission.RECORD_AUDIO)
    val notificationsEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
    val notificationsRuntimeGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        hasRuntimePermission(context, Manifest.permission.POST_NOTIFICATIONS)
    val notificationsGranted = notificationsEnabled && notificationsRuntimeGranted
    val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val backgroundRestricted = activityManager?.isBackgroundRestricted == true
    val prefs = AppSettings(context)
    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
    val exactAlarmsAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        alarmManager?.canScheduleExactAlarms() == true

    return PermissionSignals(
        accessibility = readAccessibilityState(context),
        microphoneGranted = micGranted,
        notificationsGranted = notificationsGranted,
        notificationsRuntimeGranted = notificationsRuntimeGranted,
        backgroundRestricted = backgroundRestricted,
        wakeWordAvailable = WakeEngine.available(context),
        wakeWordEnabled = prefs.wakeWord || prefs.handsFree,
        batteryUnrestricted = assistant.batteryExempt,
        screenCaptureActive = ScreenCaptureManager.isActive,
        contactsGranted = hasRuntimePermission(context, Manifest.permission.READ_CONTACTS),
        calendarGranted = hasRuntimePermission(context, PhoneCalendar.PERMISSION),
        overlayAllowed = FloatingOrb.allowed(context),
        sdkInt = Build.VERSION.SDK_INT,
        exactAlarmsAllowed = exactAlarmsAllowed,
    )
}

internal fun scanSmartPermissions(
    context: Context,
    assistant: AssistantViewModel,
): List<ManagedPermissionItem> = evaluateSmartPermissions(readSmartPermissionSignals(context, assistant))

private fun hasRuntimePermission(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

/**
 * Opens the most specific Android Settings screen supported on the current device and OS version,
 * falling back cleanly across Android 14 / OEM variations. Returns false only if no screen resolves.
 */
internal fun openManagedPermissionSettings(context: Context, id: ManagedPermissionId): Boolean {
    val packageUri = Uri.fromParts("package", context.packageName, null)
    val appInfo = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
    val candidates = when (id) {
        ManagedPermissionId.Accessibility -> listOf(
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
            appInfo,
        )
        ManagedPermissionId.Notifications -> listOf(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
            appInfo,
        )
        ManagedPermissionId.BatteryOptimization -> listOf(
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            appInfo,
        )
        ManagedPermissionId.DisplayOverApps -> listOf(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri),
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
            appInfo,
        )
        ManagedPermissionId.ExactAlarms -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri),
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM),
                appInfo,
            )
        } else {
            listOf(appInfo)
        }
        ManagedPermissionId.Microphone,
        ManagedPermissionId.BackgroundService,
        ManagedPermissionId.ScreenCapture,
        ManagedPermissionId.Contacts,
        ManagedPermissionId.Calendar,
        -> listOf(appInfo)
    }
    return launchFirstResolvable(context, candidates)
}

private fun launchFirstResolvable(context: Context, intents: List<Intent>): Boolean {
    val pm = context.packageManager
    for (candidate in intents) {
        candidate.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val resolvable = runCatching {
            pm.resolveActivity(candidate, PackageManager.MATCH_DEFAULT_ONLY) != null
        }.getOrDefault(false)
        if (resolvable && runCatching { context.startActivity(candidate) }.isSuccess) {
            return true
        }
    }
    return false
}

internal fun oemBatteryTipRes(
    manufacturer: String = Build.MANUFACTURER,
    sdkInt: Int = Build.VERSION.SDK_INT,
): Int {
    val brand = manufacturer.lowercase()
    return when {
        "samsung" in brand -> R.string.spm_oem_battery_samsung
        "xiaomi" in brand || "redmi" in brand || "poco" in brand -> R.string.spm_oem_battery_xiaomi
        "oneplus" in brand || "oppo" in brand || "realme" in brand -> R.string.spm_oem_battery_oneplus
        "vivo" in brand || "iqoo" in brand -> R.string.spm_oem_battery_vivo
        sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> R.string.spm_oem_battery_android14
        else -> R.string.spm_oem_battery_generic
    }
}

internal fun oemAccessibilityTipRes(manufacturer: String = Build.MANUFACTURER): Int? {
    val brand = manufacturer.lowercase()
    return when {
        "samsung" in brand -> R.string.spm_oem_accessibility_samsung
        "xiaomi" in brand || "redmi" in brand || "poco" in brand -> R.string.spm_oem_accessibility_xiaomi
        else -> null
    }
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
