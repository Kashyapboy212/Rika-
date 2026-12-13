package app.shilex.android.control

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.shilex.android.Branding
import app.shilex.android.Diag
import app.shilex.android.local.LocalTurn

/**
 * The lock screen, as three separate things:
 *  1. Waking the display: allowed. The wake phrase lights the screen ([UnlockActivity] uses
 *     Android's turn-screen-on / show-when-locked flags).
 *  2. Showing the unlock prompt: allowed. Android's own prompt is requested, where the phone's
 *     face or fingerprint unlock (or Voice Access, set up by a caregiver) can run.
 *  3. Authenticating: never JARVIS. The wake phrase proves nothing about who spoke, and JARVIS
 *     never reads, stores, speaks or enters a PIN, pattern, password or OTP.
 * Nothing on the lock screen is tapped by JARVIS ([ActionGate] refuses while locked).
 */
object LockScreen {
    private var lastPrompt = 0L

    /**
     * The screen is off but the phone isn't locked yet (Android's short grace period): light it,
     * so whatever the user asks next happens on a visible screen.
     */
    fun wakeDisplay(context: Context) {
        if (context.getSystemService(android.os.PowerManager::class.java).isInteractive) return
        Diag.i("lock: screen was off, lighting it")
        runCatching {
            context.startActivity(
                Intent(context, UnlockActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS),
            )
        }
    }

    fun onWake(context: Context) {
        val now = SystemClock.elapsedRealtime()
        // A video saying the phrase over and over must not keep lighting the screen.
        if (now - lastPrompt < PROMPT_GAP_MS) return
        lastPrompt = now
        Diag.i("lock: wake phrase on a locked phone, showing the phone's own unlock")
        runCatching {
            context.startActivity(
                Intent(context, UnlockActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS),
            )
        }.onFailure { Diag.w("lock: couldn't show the unlock prompt (${it.javaClass.simpleName})") }
        LocalTurn.get(context).speak(
            "The phone is locked. Unlock it with your face or fingerprint, or use Voice Access. " +
                "${Branding.ASSISTANT_NAME} can't unlock it for you.",
        )
    }

    private const val PROMPT_GAP_MS = 30_000L
}

/** Lights the screen over the lock screen and asks Android for its unlock prompt; then closes. */
class UnlockActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (!keyguard.isKeyguardLocked) {
            // Only lighting the screen: stay a moment so Android turns it on, then step aside.
            main.postDelayed(::finish, LIGHT_MS)
            return
        }
        keyguard.requestDismissKeyguard(
            this,
            object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() {
                    Diag.i("lock: unlocked by the user")
                    finish()
                }

                override fun onDismissCancelled() = finish()

                override fun onDismissError() = finish()
            },
        )
        main.postDelayed(::finish, CLOSE_MS)
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private companion object {
        const val CLOSE_MS = 60_000L
        const val LIGHT_MS = 700L
    }
}
