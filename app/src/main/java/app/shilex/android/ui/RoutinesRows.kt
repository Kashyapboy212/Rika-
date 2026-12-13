package app.shilex.android.ui

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.shilex.android.data.Settings
import app.shilex.android.learn.RoutineKeys
import app.shilex.android.learn.Routines
import app.shilex.android.local.RoutineTalk

/** Settings → Personalization → Learn my routines (opt-in), what it knows, and forgetting it. */
@Composable
fun RoutinesRows() {
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    val book = remember { Routines.get(context) }
    var learning by remember { mutableStateOf(settings.routinesLearning) }
    var on by remember { mutableStateOf(settings.routinesOn) }
    fun summary(): String {
        val r = book.routines().map { RoutineTalk.describe(it.app, it.action) }
        val p = book.aliases().map { "\"${it.key}\" = ${RoutineKeys.describe(it.value)}" }
        return (r + p).joinToString("; ").ifEmpty { "Nothing yet." }
    }
    var known by remember { mutableStateOf(summary()) }
    SwitchRow(
        "Learn my routines",
        "Remembers only which commands you use one after another (like open YouTube, then show numbers), on this phone, " +
            "to offer shortcuts; it asks before doing anything new. Say \"stop learning\" or \"what have you learned about me?\"",
        learning,
    ) {
        learning = it
        settings.routinesLearning = it
    }
    SwitchRow("Use my routines and phrases", "Turn off to pause them without forgetting. Say \"turn off my routines\".", on) {
        on = it
        settings.routinesOn = it
    }
    InfoRow("Routines and phrases", known) {
        TextButton(onClick = {
            book.forgetAll()
            known = summary()
        }) { Text("Forget") }
    }
}
