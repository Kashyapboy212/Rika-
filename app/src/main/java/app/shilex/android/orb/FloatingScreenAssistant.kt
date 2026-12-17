package app.shilex.android.orb

import android.content.Context
import android.graphics.PixelFormat
import android.provider.Settings as AndroidSettings
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shilex.android.Diag
import app.shilex.android.screen.AssistStatus
import app.shilex.android.screen.LiveScreenAssistant
import app.shilex.android.ui.Accent
import app.shilex.android.ui.ShilexTheme
import app.shilex.android.ui.StatusGranted
import app.shilex.android.ui.StatusMissing
import app.shilex.android.ui.StatusOptional
import app.shilex.android.ui.Surface
import kotlin.math.roundToInt

/**
 * Compact, draggable floating indicator for Live Screen Assistant while working across apps.
 * Displays real-time capture/analysis state and offers one-tap Analyze, Pause/Resume, and Stop.
 */
object FloatingScreenAssistant {
    private var host: OverlayHost? = null
    private var params: WindowManager.LayoutParams? = null

    fun sync(context: Context, active: Boolean) {
        val app = context.applicationContext
        val allowed = AndroidSettings.canDrawOverlays(app)
        if (active && allowed && host == null) {
            show(app)
        } else if ((!active || !allowed) && host != null) {
            hide(app)
        }
    }

    private fun show(context: Context) {
        val windows = context.getSystemService(WindowManager::class.java) ?: return
        val dm = context.resources.displayMetrics
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = (dm.density * 44).roundToInt()
        }
        val overlay = OverlayHost(context)
        overlay.open {
            val controller = LiveScreenAssistant.get(context)
            val state by controller.state.collectAsStateWithLifecycle()
            ShilexTheme {
                val (dotColor, label) = when (state.status) {
                    AssistStatus.Capturing, AssistStatus.Analyzing -> Accent to "Analyzing…"
                    AssistStatus.Acting -> Accent to "Acting…"
                    AssistStatus.Paused -> StatusOptional to "Paused"
                    AssistStatus.Error -> StatusMissing to "Screen error"
                    AssistStatus.RequestingConsent -> StatusOptional to "Approve…"
                    else -> StatusGranted to "Screen Assist"
                }
                Row(
                    modifier = Modifier
                        .background(Surface.copy(alpha = 0.96f), RoundedCornerShape(50))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(50))
                        .pointerInput(Unit) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                move(context, dragAmount.x.roundToInt(), dragAmount.y.roundToInt())
                            }
                        }
                        .padding(start = 12.dp, end = 6.dp, top = 2.dp, bottom = 2.dp)
                        .testTag("floating_screen_assistant_bar"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(Modifier.size(8.dp).background(dotColor, CircleShape))
                    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
                    if (state.status != AssistStatus.Paused) {
                        TextButton(onClick = { controller.analyzeNow() }) {
                            Text("Analyze", style = MaterialTheme.typography.labelMedium, color = Accent)
                        }
                    }
                    TextButton(onClick = { if (state.status == AssistStatus.Paused) controller.resume() else controller.pause() }) {
                        Text(
                            if (state.status == AssistStatus.Paused) "Resume" else "Pause",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    TextButton(onClick = { controller.stop("floating stop") }) {
                        Text("Stop", style = MaterialTheme.typography.labelMedium, color = Color(0xFFEA5455))
                    }
                }
            }
        }
        runCatching { windows.addView(overlay.view, p) }
            .onSuccess {
                host = overlay
                params = p
                Diag.i("screen_assist: floating bar shown")
            }
            .onFailure { Diag.w("screen_assist: floating bar failed (${it.javaClass.simpleName})") }
    }

    private fun hide(context: Context) {
        val overlay = host ?: return
        runCatching { context.getSystemService(WindowManager::class.java).removeView(overlay.view) }
        overlay.close()
        host = null
        params = null
    }

    private fun move(context: Context, dx: Int, dy: Int) {
        val p = params ?: return
        val view = host?.view ?: return
        p.x += dx
        p.y = (p.y + dy).coerceAtLeast(0)
        runCatching { context.getSystemService(WindowManager::class.java).updateViewLayout(view, p) }
    }
}
