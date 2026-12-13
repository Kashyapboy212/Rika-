package app.shilex.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.shilex.android.assistant.VoiceService
import app.shilex.android.data.Settings
import app.shilex.android.wake.WakeEngine
import app.shilex.android.wake.WakePhrase

/**
 * After "Microphone off" nothing of JARVIS records, and voice can't turn it back on. This large
 * button (also reachable with Android's own Voice Access or Switch Access) is the way back.
 */
@Composable
fun MicOffCard() {
    val context = LocalContext.current
    var settings by remember { mutableStateOf(Settings(context)) }
    if (!WakeEngine.available(context) || settings.handsFree || settings.wakeWord) return
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Text(
            "The microphone is off. ${app.shilex.android.Branding.ASSISTANT_NAME} isn't listening for \"${WakePhrase.PHRASE}\".",
            style = MaterialTheme.typography.bodyMedium,
        )
        Button(
            onClick = {
                settings.handsFree = true
                VoiceService.start(context)
                settings = Settings(context)
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(top = 8.dp),
        ) { Text("Turn listening on") }
    }
}
