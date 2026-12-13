package app.shilex.android.control

import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import app.shilex.android.Branding
import app.shilex.android.Diag

/**
 * The small "JARVIS active" chip at the top of the screen during a [ControlSession]. It is a
 * visible accessibility overlay that lets every touch through, and its window asks Android to
 * keep the display on (FLAG_KEEP_SCREEN_ON) while it is showing, in any app. It doesn't change
 * the phone's screen-timeout setting, and it goes away when the session ends.
 */
class ActiveIndicator(private val service: ControlService) {
    private val windows = service.getSystemService(WindowManager::class.java)
    private var view: View? = null

    fun show() {
        if (view != null) return
        val density = service.resources.displayMetrics.density
        val chip = TextView(service).apply {
            text = "● ${Branding.ASSISTANT_NAME} active"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding((10 * density).toInt(), (4 * density).toInt(), (10 * density).toInt(), (4 * density).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 12 * density
                setColor(Color.argb(170, 0, 110, 120))
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            keepScreenOn = true
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (28 * density).toInt()
        }
        runCatching { windows.addView(chip, params) }
            .onSuccess { view = chip }
            .onFailure { Diag.w("session: indicator failed (${it.javaClass.simpleName})") }
    }

    fun hide() {
        val chip = view ?: return
        view = null
        runCatching { windows.removeView(chip) }
    }
}
