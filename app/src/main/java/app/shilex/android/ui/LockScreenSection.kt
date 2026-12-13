package app.shilex.android.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import app.shilex.android.Branding
import app.shilex.android.data.Settings

/**
 * Settings → Lock screen: whether "Rika" works while the phone is locked, and the one-time
 * permission that lets it place calls there (the dialer can't open over a locked screen).
 */
@Composable
fun LockScreenSection() {
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    var on by remember { mutableStateOf(settings.lockScreenUse) }
    fun canCall() = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
    var calls by remember { mutableStateOf(canCall()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { calls = it }
    Section("Lock screen") {
        SwitchRow(
            "Use ${Branding.ASSISTANT_NAME} on the lock screen",
            "Anyone near the phone can then ask the time, weather, battery, flashlight, volume, music, " +
                "alarms and timers, ask general questions, and call your contacts (${Branding.ASSISTANT_NAME} asks " +
                "\"Call …?\" and waits for a yes). Messages, notifications, calendar, notes, apps and the screen " +
                "still need the phone unlocked.",
            on,
        ) {
            on = it
            settings.lockScreenUse = it
        }
        InfoRow(
            "Calls from the lock screen",
            if (calls) "Allowed." else "Needs the Phone permission, so ${Branding.ASSISTANT_NAME} can start a call you confirmed by voice.",
        ) {
            if (!calls) TextButton(onClick = { ask.launch(Manifest.permission.CALL_PHONE) }) { Text("Allow") }
        }
    }
}
