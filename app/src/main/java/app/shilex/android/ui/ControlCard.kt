package app.shilex.android.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.shilex.android.Branding
import app.shilex.android.BuildConfig
import app.shilex.android.control.ControlService

internal enum class AccessibilityState { Off, Connecting, Active }

/**
 * Asks the user to switch on phone control (Accessibility), with the prominent disclosure
 * Google requires and the "restricted settings" step sideloaded apps need on Android 13+.
 */
@Composable
fun ControlCard(modifier: Modifier = Modifier, showWhenOn: Boolean = false) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(readAccessibilityState(context) != AccessibilityState.Off) }
    LifecycleResumeEffect(Unit) {
        enabled = readAccessibilityState(context) != AccessibilityState.Off
        onPauseOrDispose { }
    }
    if (enabled) {
        if (showWhenOn) {
            InfoRow("Phone control", "On. Send, call, delete and pay still wait for your Allow.") {
                TextButton(onClick = { openAccessibilitySettings(context) }) { Text("Open") }
            }
        }
        return
    }

    Column(
        modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
            .padding(12.dp),
    ) {
        Text("Phone control is off", color = Accent, fontSize = 15.sp)
        Text(
            accessibilityDisclosure(),
            color = Muted,
            fontSize = 13.sp,
            modifier = Modifier.padding(vertical = 6.dp),
        )
        Row {
            Button(onClick = { openAccessibilitySettings(context) }) { Text("Turn on") }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                // Sideloaded apps: Android greys the switch out until "Allow restricted settings".
                TextButton(onClick = { openAppInfoSettings(context) }) {
                    Text("Switch greyed out?", color = Muted)
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Text(
                "If the switch is grey: App info → ⋮ (top right) → Allow restricted settings, then try again.",
                color = Muted,
                fontSize = 12.sp,
            )
        }
    }
}

internal fun accessibilityDisclosure(): String =
    if (BuildConfig.AI_SCREEN_CONTROL) {
        "Turn it on so ${Branding.ASSISTANT_NAME} can read your screen and tap, type and scroll " +
            "when you ask, e.g. play a song or reply in WhatsApp. Send, call, delete and pay " +
            "always wait for you to tap Allow. Banking, UPI, password and Settings apps are never read."
    } else {
        // Play build: the prominent disclosure for the Accessibility service, exactly what it does.
        "${Branding.ASSISTANT_NAME} uses Android's Accessibility service so you can use your phone by voice: " +
            "go back, go home, scroll, and tap a control by saying its number. To place the numbers it reads " +
            "which buttons are on screen, on this phone only; that is never stored or sent anywhere, and Gemini " +
            "never sees or operates your screen. It also presses Play after you ask for a song or video. Send, " +
            "call, delete and book always wait for a person to tap Allow; payments, passwords and banking apps " +
            "are never touched. Tap Enable Accessibility to agree and open Accessibility settings."
    }

/**
 * Verifies the live Android Accessibility Service state without trusting a stale in-process instance
 * after the user revokes access in Settings.
 */
internal fun readAccessibilityState(context: Context): AccessibilityState {
    val target = ComponentName(context, ControlService::class.java)
    val enabledInManager = runCatching {
        val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        manager?.isEnabled == true && manager.getEnabledAccessibilityServiceList(
            AccessibilityServiceInfo.FEEDBACK_ALL_MASK,
        ).any { info ->
            val fromId = ComponentName.unflattenFromString(info.id)
            val serviceInfo = info.resolveInfo?.serviceInfo
            fromId == target || (
                serviceInfo != null &&
                    ComponentName(serviceInfo.packageName, serviceInfo.name) == target
                )
        }
    }.getOrDefault(false)

    val enabledInSettings = runCatching {
        val accessibilityOn = Settings.Secure.getInt(
            context.contentResolver,
            Settings.Secure.ACCESSIBILITY_ENABLED,
            0,
        ) == 1
        if (!accessibilityOn) return@runCatching false
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ).orEmpty()
        val fullName = target.flattenToString()
        val shortName = target.flattenToShortString()
        enabled.split(':').any { raw ->
            val entry = raw.trim()
            entry.isNotEmpty() && (
                ComponentName.unflattenFromString(entry) == target ||
                    entry.equals(fullName, ignoreCase = true) ||
                    entry.equals(shortName, ignoreCase = true)
                )
        }
    }.getOrDefault(false)

    return when {
        !enabledInManager && !enabledInSettings -> AccessibilityState.Off
        ControlService.instance != null -> AccessibilityState.Active
        else -> AccessibilityState.Connecting
    }
}

internal fun openAccessibilitySettings(context: Context) {
    val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }.onFailure { openAppInfoSettings(context) }
}

internal fun openAppInfoSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}
