package app.shilex.android.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.shilex.android.task.Risk
import app.shilex.android.task.Task
import app.shilex.android.task.TaskState

/** The task in progress: its steps as they really happened, and what is true now. */
@Composable
fun TaskCard(
    task: Task,
    modifier: Modifier = Modifier,
    onStopTask: (() -> Unit)? = null,
) {
    val (label, color) = stateLabel(task.state)
    val isActive = task.state in ACTIVE_STATES
    Column(
        modifier
            .fillMaxWidth()
            .background(Surface, MaterialTheme.shapes.medium)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
            .padding(16.dp)
            .animateContentSize()
            .testTag("home_task_card"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(task.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (task.risk >= Risk.High) Pill(if (task.risk == Risk.Financial) "Payment: you" else "Needs you", Warning, Modifier.padding(end = 6.dp), dot = false)
            Pill(label, color)
        }
        task.steps.forEachIndexed { i, step ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                StepMark(step.done)
                Text(
                    "${i + 1}. ${step.label}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (step.done == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(start = 10.dp),
                )
            }
        }
        if (task.detail.isNotEmpty() || (isActive && onStopTask != null)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    task.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = Muted,
                    modifier = Modifier.weight(1f),
                )
                if (isActive && onStopTask != null) {
                    TextButton(
                        onClick = onStopTask,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("task_stop_button"),
                    ) {
                        Text("Stop Task", color = StatusMissing)
                    }
                }
            }
        }
    }
}

@Composable
private fun StepMark(done: Boolean?) {
    Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
        when (done) {
            null -> CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = Accent)
            true -> Box(Modifier.size(10.dp).background(Accent, CircleShape))
            false -> Box(Modifier.size(10.dp).background(MaterialTheme.colorScheme.error, CircleShape))
        }
    }
}

@Composable
private fun stateLabel(state: TaskState): Pair<String, Color> = when (state) {
    TaskState.Understanding -> "Understanding" to Accent
    TaskState.Planning -> "Needs your answer" to Warning
    TaskState.AnalyzingScreen -> "Analyzing screen" to Accent
    TaskState.Executing -> "Working" to Accent
    TaskState.Verifying -> "Verifying" to Accent
    TaskState.AwaitingConfirmation -> "Awaiting your OK" to Warning
    TaskState.WaitingForYou -> "Your turn" to Warning
    TaskState.Completed -> "Done" to Accent
    TaskState.Failed -> "Didn't work" to MaterialTheme.colorScheme.error
    TaskState.Stopped -> "Stopped" to StatusMissing
}

private val ACTIVE_STATES = setOf(
    TaskState.Understanding,
    TaskState.Planning,
    TaskState.AnalyzingScreen,
    TaskState.Executing,
    TaskState.Verifying,
    TaskState.AwaitingConfirmation,
)
