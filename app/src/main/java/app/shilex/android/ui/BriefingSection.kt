package app.shilex.android.ui

import android.content.Intent
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.shilex.android.Branding
import app.shilex.android.data.Settings
import app.shilex.android.notify.NotificationWatch

/** Settings → Notification briefing: opt-in, notification access, and which apps it may read. */
@Composable
fun BriefingSection() {
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    var on by remember { mutableStateOf(settings.briefingOn) }
    var access by remember { mutableStateOf(NotificationWatch.allowed(context)) }
    var apps by remember { mutableStateOf(settings.briefingApps) }
    var priority by remember { mutableStateOf(settings.briefingPriority) }
    LifecycleResumeEffect(Unit) {
        access = NotificationWatch.allowed(context)
        onPauseOrDispose { }
    }
    Section("Notification briefing") {
        SwitchRow(
            "Notification briefing",
            "Say \"summarize my notifications\" or \"WhatsApp ka summary batao\": ${Branding.ASSISTANT_NAME} reads, on this phone, the sender, " +
                "time and visible preview of new notifications from the apps you choose, never codes or bank alerts, and only " +
                "counts while the phone is locked.",
            on,
        ) {
            on = it
            settings.briefingOn = it
        }
        InfoRow("Notification access", if (access) "Allowed." else "Off. A caregiver turns it on once: Open, then ${Branding.ASSISTANT_NAME}, then Allow.") {
            if (!access) {
                TextButton(onClick = {
                    context.startActivity(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }) { Text("Open") }
            }
        }
        // Apps that have notifications now, plus any already chosen.
        val seen = (NotificationWatch.showing().map { it.packageName to it.app } + apps.map { it to it }).distinctBy { it.first }
            .filter { it.first != context.packageName }
        if (seen.isEmpty()) InfoRow("Apps", "Apps appear here once they have a notification.")
        seen.forEach { (pkg, name) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = pkg in apps, onCheckedChange = { c ->
                        apps = if (c) apps + pkg else apps - pkg
                        settings.briefingApps = apps
                    })
                    Text(if (name == pkg) pkg.substringAfterLast('.') else name)
                }
                FilterChip(selected = pkg in priority, onClick = {
                    priority = if (pkg in priority) priority - pkg else priority + pkg
                    settings.briefingPriority = priority
                }, label = { Text("First") })
            }
        }
    }
}
