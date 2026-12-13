package app.shilex.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.shilex.android.Branding
import app.shilex.android.data.Settings
import app.shilex.android.local.ListenWindow
import app.shilex.android.wake.WakePhrase

/** Settings → Voice control: how long RIKA AI keeps listening for the next command. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ListenTimeRow() {
    val settings = Settings(LocalContext.current)
    var seconds by remember { mutableIntStateOf(settings.listenSeconds) }
    Column(Modifier.padding(vertical = 8.dp)) {
        Text("How long should ${Branding.ASSISTANT_NAME} wait for my next command?", style = MaterialTheme.typography.bodyLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ListenWindow.CHOICES.forEach { choice ->
                FilterChip(
                    selected = seconds == choice,
                    onClick = {
                        seconds = choice
                        settings.listenSeconds = choice
                    },
                    label = { Text(if (choice == 0) "Never" else "$choice seconds") },
                )
            }
        }
        Text(
            if (seconds == 0) {
                "After ‘${WakePhrase.PHRASE},’ the microphone stays active until you tell ${Branding.ASSISTANT_NAME} to stop."
            } else {
                "After ‘${WakePhrase.PHRASE},’ give commands one after another. If you say nothing for $seconds seconds, a short tone " +
                    "plays and ${Branding.ASSISTANT_NAME} waits for ‘${WakePhrase.PHRASE}’ again. The time pauses while you speak and while it answers."
            },
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
