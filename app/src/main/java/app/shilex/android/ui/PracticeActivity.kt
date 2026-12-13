package app.shilex.android.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.shilex.android.Branding
import app.shilex.android.control.ControlService
import app.shilex.android.control.Practice
import app.shilex.android.local.LocalTurn
import app.shilex.android.wake.WakePhrase
import kotlinx.coroutines.delay

/**
 * Voice-control practice on real controls, before using another app: show numbers, tap a number,
 * tap by name (two "Star" buttons teach choosing a number), scroll, a practice Send that shows the
 * safety rule (say "cancel"), and Back to leave. Only while this screen is in front may JARVIS
 * number and tap its own app ([Practice]); every tap still goes through the action policy.
 */
class PracticeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ShilexTheme { PracticeScreen() } }
    }

    override fun onResume() {
        super.onResume()
        Practice.active = true
    }

    override fun onPause() {
        Practice.active = false
        ControlService.instance?.numbers?.hide()
        super.onPause()
    }
}

@Composable
private fun PracticeScreen() {
    val context = LocalContext.current
    var numbersSeen by remember { mutableStateOf(false) }
    var tapped by remember { mutableStateOf(false) }
    var last by remember { mutableStateOf("Nothing tapped yet.") }
    val pick = { what: String ->
        tapped = true
        last = "You tapped $what."
        LocalTurn.get(context).speak("You tapped $what.")
    }
    LaunchedEffect(Unit) {
        while (true) {
            if (ControlService.instance?.numbers?.showing == true) numbersSeen = true
            delay(500)
        }
    }
    Surface(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().safeDrawingPadding(),
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text("Practice voice control", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Say \"${WakePhrase.PHRASE}\", then try each step. Nothing here leaves the phone.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            item { Step(numbersSeen, "1. \"Show numbers\" (or \"numbers dikhao\")") }
            item { Step(tapped, "2. Say a number, like \"tap 2\" (or \"do dabao\"), or a name: \"tap Blue\"") }
            item { Step(false, "3. \"Tap star\": there are two, so ${Branding.ASSISTANT_NAME} asks which number") }
            item { Step(false, "4. \"Scroll down\", then \"go back\" to leave this page") }
            item { Step(false, "5. Any time: \"cancel\". To pause: \"stop listening\" (\"${WakePhrase.PHRASE}\" still works)") }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(onClick = { pick("Red") }, modifier = Modifier.weight(1f)) { Text("Red") }
                    Button(onClick = { pick("Green") }, modifier = Modifier.weight(1f)) { Text("Green") }
                    Button(onClick = { pick("Blue") }, modifier = Modifier.weight(1f)) { Text("Blue") }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { pick("the first star") }, modifier = Modifier.weight(1f)) { Text("Star") }
                    OutlinedButton(onClick = { pick("the second star") }, modifier = Modifier.weight(1f)) { Text("Star") }
                }
            }
            item {
                OutlinedButton(onClick = { pick("Send, practice only") }, modifier = Modifier.fillMaxWidth()) { Text("Send (practice)") }
                Text(
                    "A Send, Call, Delete or Book button needs a trusted person to tap Allow. Say \"cancel\" to stop.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            item { Text(last, style = MaterialTheme.typography.titleMedium) }
            items((1..20).toList()) { n ->
                Text("Line $n of 20: say \"scroll down\" to see more.", modifier = Modifier.padding(vertical = 6.dp))
            }
        }
    }
}

@Composable
private fun Step(done: Boolean, text: String) {
    Column {
        Text((if (done) "✓ " else "○ ") + text, style = MaterialTheme.typography.bodyLarge)
    }
}
