package app.shilex.android.control

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.shilex.android.Diag
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * An active voice-control session: from "Rika" on an unlocked phone until "Rika off",
 * the power button, or the service stopping. While it lasts the display stays awake (the visible
 * "RIKA AI active" chip, [ActiveIndicator], and RIKA AI's own screen) so the user can look, think and
 * give the next command; pauses, app switches and recognition timeouts don't end it. Idle
 * wake-word standby uses the phone's normal display timeout. Held in memory only: a restarted
 * process starts in standby.
 */
object ControlSession {
    private val main = Handler(Looper.getMainLooper())
    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()
    @Volatile private var lastUse = 0L

    private val idleCheck = object : Runnable {
        override fun run() {
            if (!_active.value) return
            if (SystemClock.elapsedRealtime() - lastUse > IDLE_LIMIT_MS) {
                end("no command for 30 minutes")
                return
            }
            main.postDelayed(this, CHECK_MS)
        }
    }

    /** "Rika" was heard. Never on a locked phone: the screen stays locked there. */
    fun start(context: Context) {
        if (LockedUse.locked(context)) return
        touch()
        if (_active.value) return
        _active.value = true
        Diag.i("session: active, display kept awake")
        main.post { ControlService.instance?.indicator?.show() }
        main.removeCallbacks(idleCheck)
        main.postDelayed(idleCheck, CHECK_MS)
    }

    /** A command or reply happened: the session is in use. */
    fun touch() {
        lastUse = SystemClock.elapsedRealtime()
    }

    /** Ends the session and lets Android's own display timeout apply again. */
    fun end(reason: String) {
        if (!_active.value) return
        _active.value = false
        main.removeCallbacks(idleCheck)
        main.post { ControlService.instance?.indicator?.hide() }
        Diag.i("session: ended ($reason)")
    }

    /** A safety stop for a session left running (the user fell asleep, say); far above "several minutes". */
    private const val IDLE_LIMIT_MS = 30 * 60_000L
    private const val CHECK_MS = 60_000L
}

/** The power button turned the screen off (the phone locks): the control session ends. */
class ScreenOffReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: android.content.Intent) = ControlSession.end("screen turned off")
}
