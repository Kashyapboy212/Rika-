package app.shilex.android.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import app.shilex.android.Diag

/**
 * Manages transient assistant audio focus with resilient ducking, pause/resume across temporary
 * interruptions, and recovery from silent app-launch focus bounces so background speech finishes
 * reliably when switching apps or tapping through the phone.
 */
class MusicPause(context: Context, private val tag: String = "audio") {
    interface FocusListener {
        fun onDuckChanged(ducked: Boolean)
        fun onTransientPause(reason: String)
        fun onFocusResume(reason: String)
        fun onPermanentLoss(reason: String)
    }

    private val audio = context.applicationContext.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var focusListener: FocusListener? = null
    @Volatile private var held = false
    @Volatile private var ducked = false
    @Volatile private var pausedByFocus = false
    @Volatile private var keyPaused = false
    /** Something was playing when the user called; it should be playing again after the turn. */
    @Volatile private var interrupted = false

    val isHeld: Boolean get() = held
    val isPausedByFocus: Boolean get() = pausedByFocus

    fun setFocusListener(listener: FocusListener?) {
        focusListener = listener
    }

    private val ensurePlaying = Runnable {
        // Wait if RIKA is still speaking or just finished so paused players don't clip trailing audio.
        if (!held && !pausedByFocus && !app.shilex.android.local.SelfVoice.recent() && !othersPlaying()) {
            key(KeyEvent.KEYCODE_MEDIA_PLAY)
            Diag.i("$tag: player didn't resume by itself, sent Play")
        }
    }

    private val verify = Runnable {
        // Some players ignore a focus loss; check, and press Pause for them (Play again after).
        if (held && othersPlaying()) {
            key(KeyEvent.KEYCODE_MEDIA_PAUSE)
            keyPaused = true
            Diag.i("$tag: player kept playing, sent Pause")
        }
    }

    private val lossGrace = Runnable {
        if (!pausedByFocus) return@Runnable
        val inCall = inCallMode()
        val mediaActive = othersPlaying()
        if (!inCall && !mediaActive) {
            val result = audio.requestAudioFocus(request)
            if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                held = true
                pausedByFocus = false
                if (ducked) {
                    ducked = false
                    focusListener?.onDuckChanged(false)
                }
                Diag.i("$tag: focus reacquired after silent app-switch bounce")
                focusListener?.onFocusResume("reacquired after silent focus bounce")
                return@Runnable
            }
            Diag.w("$tag: focus reacquire returned ${focusRequestResultName(result)}")
        }
        val reason = when {
            inCall -> "phone call active (mode=${audioModeName(audio.mode)})"
            mediaActive -> "another media app started playback"
            else -> "system held audio focus"
        }
        pausedByFocus = false
        ducked = false
        Diag.w("$tag: permanent audio focus loss confirmed ($reason)")
        focusListener?.onPermanentLoss(reason)
    }

    private val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        .setWillPauseWhenDucked(false)
        .setAcceptsDelayedFocusGain(true)
        .setOnAudioFocusChangeListener({ change -> handleFocusChange(change) }, main)
        .build()

    private fun handleFocusChange(change: Int) {
        Diag.i(
            "$tag: focus change=${focusChangeName(change)} " +
                "(mode=${audioModeName(audio.mode)}, othersPlaying=${othersPlaying()}, held=$held, paused=$pausedByFocus, ducked=$ducked)",
        )
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN,
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE -> {
                main.removeCallbacks(lossGrace)
                held = true
                if (ducked) {
                    ducked = false
                    focusListener?.onDuckChanged(false)
                }
                if (pausedByFocus) {
                    pausedByFocus = false
                    focusListener?.onFocusResume(focusChangeName(change))
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (!ducked) {
                    ducked = true
                    focusListener?.onDuckChanged(true)
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                main.removeCallbacks(lossGrace)
                held = false
                if (!pausedByFocus) {
                    pausedByFocus = true
                    focusListener?.onTransientPause(focusChangeName(change))
                }
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                main.removeCallbacks(lossGrace)
                held = false
                if (inCallMode()) {
                    pausedByFocus = false
                    ducked = false
                    val reason = "phone call active (mode=${audioModeName(audio.mode)})"
                    Diag.w("$tag: stopping immediately on focus loss ($reason)")
                    focusListener?.onPermanentLoss(reason)
                    return
                }
                // Many Android apps briefly claim focus on launch even without audible media;
                // pause briefly and recover automatically if nothing is actually playing.
                if (!pausedByFocus) {
                    pausedByFocus = true
                    focusListener?.onTransientPause("AUDIOFOCUS_LOSS (verifying)")
                }
                main.postDelayed(lossGrace, LOSS_GRACE_MS)
            }
        }
    }

    /** Requests transient assistant speech focus; returns true if granted immediately. */
    fun pause(): Boolean {
        main.removeCallbacks(lossGrace)
        main.removeCallbacks(ensurePlaying)
        if (held) return true
        val wasPlaying = othersPlaying()
        val result = audio.requestAudioFocus(request)
        held = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (held) {
            pausedByFocus = false
            if (ducked) {
                ducked = false
                main.post { focusListener?.onDuckChanged(false) }
            }
            if (wasPlaying) {
                interrupted = true
                Diag.i("$tag: other audio paused for assistant")
                main.postDelayed(verify, VERIFY_MS)
            }
        } else {
            Diag.w("$tag: focus request returned ${focusRequestResultName(result)} (mode=${audioModeName(audio.mode)})")
        }
        return held
    }

    /**
     * Waits until other audio has really stopped, pressing Pause if the player ignores the focus
     * loss. [then] gets false if it still plays after [maxMs]: then nobody should listen, or the
     * video's own words would be taken as a command.
     */
    fun awaitQuiet(maxMs: Long, then: (Boolean) -> Unit) {
        val start = SystemClock.elapsedRealtime()
        var pressed = false
        fun poll() {
            val waited = SystemClock.elapsedRealtime() - start
            when {
                !othersPlaying() -> then(true)
                waited >= maxMs -> then(false)
                else -> {
                    if (!pressed && waited >= PRESS_AFTER_MS) {
                        pressed = true
                        main.removeCallbacks(verify)
                        key(KeyEvent.KEYCODE_MEDIA_PAUSE)
                        keyPaused = true
                        Diag.i("$tag: player still playing, sent Pause")
                    }
                    main.postDelayed(::poll, 50)
                }
            }
        }
        poll()
    }

    private fun key(code: Int) {
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    /** Another app is playing music or video right now (our replies use USAGE_ASSISTANT). */
    fun othersPlaying(): Boolean = othersPlaying(audio)

    private fun inCallMode(): Boolean = audio.mode.let {
        it == AudioManager.MODE_IN_CALL ||
            it == AudioManager.MODE_IN_COMMUNICATION ||
            it == AudioManager.MODE_RINGTONE
    }

    fun resume() {
        main.removeCallbacks(verify)
        main.removeCallbacks(lossGrace)
        pausedByFocus = false
        if (ducked) {
            ducked = false
            focusListener?.onDuckChanged(false)
        }
        if (keyPaused) {
            keyPaused = false
            key(KeyEvent.KEYCODE_MEDIA_PLAY)
        }
        if (interrupted) {
            interrupted = false
            main.postDelayed(ensurePlaying, ENSURE_MS)
        }
        if (!held) return
        held = false
        audio.abandonAudioFocusRequest(request)
    }

    /** Gives focus back without asking the player to play (it was told to stop or changed). */
    fun release() {
        main.removeCallbacks(verify)
        main.removeCallbacks(lossGrace)
        main.removeCallbacks(ensurePlaying)
        pausedByFocus = false
        if (ducked) {
            ducked = false
            focusListener?.onDuckChanged(false)
        }
        keyPaused = false
        interrupted = false
        if (!held) return
        held = false
        audio.abandonAudioFocusRequest(request)
    }

    companion object {
        const val DUCK_VOLUME_FACTOR = 0.35f
        private const val VERIFY_MS = 700L
        private const val PRESS_AFTER_MS = 350L
        private const val ENSURE_MS = 1_500L
        private const val LOSS_GRACE_MS = 850L

        fun focusChangeName(change: Int): String = when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> "AUDIOFOCUS_GAIN"
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT -> "AUDIOFOCUS_GAIN_TRANSIENT"
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK -> "AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK"
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE -> "AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE"
            AudioManager.AUDIOFOCUS_LOSS -> "AUDIOFOCUS_LOSS"
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> "AUDIOFOCUS_LOSS_TRANSIENT"
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> "AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK"
            else -> "AUDIOFOCUS_UNKNOWN($change)"
        }

        private fun focusRequestResultName(result: Int): String = when (result) {
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> "GRANTED"
            AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> "DELAYED"
            AudioManager.AUDIOFOCUS_REQUEST_FAILED -> "FAILED"
            else -> "UNKNOWN($result)"
        }

        private fun audioModeName(mode: Int): String = when (mode) {
            AudioManager.MODE_NORMAL -> "NORMAL"
            AudioManager.MODE_RINGTONE -> "RINGTONE"
            AudioManager.MODE_IN_CALL -> "IN_CALL"
            AudioManager.MODE_IN_COMMUNICATION -> "IN_COMMUNICATION"
            else -> mode.toString()
        }
    }
}

/** True while some app plays media; pair it with "our speaker is silent" during a session. */
fun othersPlaying(audio: AudioManager): Boolean =
    audio.isMusicActive && audio.activePlaybackConfigurations.any { it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA }
