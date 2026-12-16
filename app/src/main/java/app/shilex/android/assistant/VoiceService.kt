package app.shilex.android.assistant

import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import app.shilex.android.control.ControlSession
import app.shilex.android.control.LockScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.shilex.android.Branding
import app.shilex.android.Diag
import app.shilex.android.MainActivity
import app.shilex.android.R
import app.shilex.android.data.Network
import app.shilex.android.data.Settings
import app.shilex.android.local.LocalTurn
import app.shilex.android.local.SelfVoice
import app.shilex.android.wake.WakeListener
import app.shilex.android.wake.WakePhrase
import app.shilex.android.wake.WakeEngine
import app.shilex.android.wake.WakeState

/**
 * Keeps RIKA AI running while the user is in other apps, with the notification Android
 * requires. Two modes: a voice session (Gemini hears everything), or, between sessions,
 * the on-phone wake-word listener (nothing leaves the phone until "Rika" is heard).
 */
class VoiceService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var wake: WakeListener
    private var speechWakeLock: PowerManager.WakeLock? = null
    private var foreground = false
    private val startWake: Runnable = object : Runnable {
        override fun run() {
            // Checked again: keep the wake mic closed throughout active speech and its trailing drain.
            if (isAnySpeaking(this@VoiceService) || SelfVoice.recent()) {
                main.postDelayed(this, SPEECH_WAIT_MS)
                return
            }
            val still = wakeWordWanted(this@VoiceService) && !VoiceSession.get(this@VoiceService).active && !LocalTurn.get(this@VoiceService).active && !setupActive
            if (still && !wake.start()) Diag.w("wake: couldn't start")
        }
    }

    // Voice setup records with its own mic; the wake listener waits meanwhile.
    @Volatile private var setupActive = false

    override fun onCreate() {
        super.onCreate()
        wake = WakeListener(this, ::onWake)
        instance = this
        watchState()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                LocalTurn.get(this).stop("notification Stop")
                VoiceSession.get(this).stop("notification Stop")
            }
            ACTION_WAKE_OFF -> {
                Settings(this).apply {
                    wakeWord = false
                    handsFree = false
                }
                Diag.i("wake: turned off from the notification")
            }
        }
        update()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        main.removeCallbacks(startWake)
        setSpeechWakeLock(false)
        _wakeState.value = WakeState.Off
        wake.stop()
        scope.cancel()
        if (instance === this) instance = null
        Diag.i("service: destroyed (speaking=${SelfVoice.activeSnapshot()})")
        super.onDestroy()
    }

    /** Session or speech running → stay foreground with wake mic paused; else wake word if on; else stop. */
    fun update() {
        main.removeCallbacks(startWake)
        val speakingNow = isAnySpeaking(this)
        setSpeechWakeLock(speakingNow)
        if (setupActive) {
            wake.stop()
            return
        }
        if (VoiceSession.get(this).active || LocalTurn.get(this).active || speakingNow) {
            wake.stop()
            show(if (speakingNow) speakingNotification() else sessionNotification())
            return
        }
        if (wakeWordWanted(this)) {
            show(wakeNotification(wake.state.value))
            if (!wake.active) {
                // Let the previous session's mic and speaker drain cleanly before reopening the wake listener.
                main.postDelayed(startWake, MIC_HANDOVER_MS)
            }
            return
        }
        wake.stop()
        stopSelf()
    }

    private fun setSpeechWakeLock(hold: Boolean) {
        val lock = speechWakeLock ?: getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, SPEECH_WAKE_LOCK_TAG)
            ?.apply { setReferenceCounted(false) }
            ?.also { speechWakeLock = it }
            ?: return
        runCatching {
            if (hold && !lock.isHeld) {
                lock.acquire(SPEECH_WAKE_LOCK_TIMEOUT_MS)
                Diag.i("service: acquired speech wake lock (${SelfVoice.activeSnapshot()})")
            } else if (!hold && lock.isHeld) {
                lock.release()
                Diag.i("service: released speech wake lock")
            }
        }.onFailure {
            Diag.w("service: wake lock update failed (${it.javaClass.simpleName})")
        }
    }

    private fun pauseWakeNow() {
        main.removeCallbacks(startWake)
        wake.stop()
    }

    private fun onWake() {
        pauseWakeNow()
        // The wake phrase is activation only, never identity. On a locked phone it either points to
        // the phone's own unlock (control/LockScreen) or, if the user chose, allows only what is safe
        // for anyone near the phone (control/LockedUse); the screen stays locked either way.
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            if (!Settings(this).lockScreenUse) {
                Diag.i("wake: phone locked")
                LockScreen.onWake(this)
                update()
                return
            }
            Diag.i("wake: phone locked, safe requests and confirmed calls only")
        } else {
            LockScreen.wakeDisplay(this)
            ControlSession.start(this) // the display stays awake until "Rika off" or the power button
        }
        if (Settings(this).localCommands && LocalTurn.get(this).start(fromWake = true)) return
        val hasKey = app.shilex.android.data.KeyVault(this).read(app.shilex.android.data.KeyVault.GEMINI_KEY) != null
        if (!hasKey) {
            Diag.w("wake: neither local recognizer nor Gemini key available")
            LocalTurn.get(this).speak("Add a Gemini key in Settings, or turn on offline speech recognition.")
            update()
            return
        }
        LocalTurn.get(this).confirmBeforeCloud {
            VoiceSession.get(this).start(fromWake = true)
        }
    }

    private fun watchState() {
        // A conversation that ends with a problem (connection lost, mic busy) says it aloud: a
        // user who can't see the screen would otherwise just hear silence.
        scope.launch {
            VoiceSession.get(this@VoiceService).state.map { it.problem }.distinctUntilChanged().collect { problem ->
                if (problem == null || problem == IDLE_PROBLEM) return@collect
                val offline = if (!Network.online(this@VoiceService)) " There's no internet." else ""
                LocalTurn.get(this@VoiceService).speak(problem + offline)
            }
        }
        scope.launch {
            var busySince = 0L
            wake.state.collect { state ->
                _wakeState.value = state
                if (foreground && !VoiceSession.get(this@VoiceService).active && !LocalTurn.get(this@VoiceService).active && !setupActive) {
                    if (wakeWordWanted(this@VoiceService)) show(wakeNotification(state))
                }
                // Heard, not just shown: a tone when the mic is taken, a word when it comes back.
                val now = android.os.SystemClock.elapsedRealtime()
                if (state == WakeState.MicBusy && busySince == 0L) {
                    busySince = now
                    if (!inCall()) micBusyTone()
                } else if (state == WakeState.Listening && busySince > 0L) {
                    if (now - busySince > MIC_BACK_NOTE_MS && !inCall()) LocalTurn.get(this@VoiceService).speak("Listening again. Say ${WakePhrase.PHRASE}.")
                    busySince = 0L
                }
            }
        }
    }

    private fun inCall(): Boolean = getSystemService(AudioManager::class.java).mode.let {
        it == AudioManager.MODE_IN_CALL || it == AudioManager.MODE_IN_COMMUNICATION || it == AudioManager.MODE_RINGTONE
    }

    private fun show(notification: Notification) {
        if (!foreground) {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
            foreground = true
        } else {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
        }
    }

    private fun sessionNotification() = builder(CHANNEL)
        .setContentTitle("${Branding.ASSISTANT_NAME} is listening")
        .setContentText("Talk any time. It stops after 3 quiet minutes.")
        .addAction(0, "Stop", action(ACTION_STOP, 1))
        .build()

    private fun speakingNotification() = builder(CHANNEL)
        .setContentTitle("${Branding.ASSISTANT_NAME} is speaking")
        .setContentText("Continuing reply in the background. Tap Stop to silence.")
        .addAction(0, "Stop", action(ACTION_STOP, 1))
        .build()

    // Standby: Android requires a notification while the mic is on; this one stays silent,
    // folded at the bottom of the shade and out of the status bar.
    private fun wakeNotification(state: WakeState) = builder(STANDBY_CHANNEL)
        .setContentTitle(
            if (state == WakeState.MicBusy) "Microphone busy: another app is using it" else "Say \"${WakePhrase.PHRASE}\" or \"Hey ${WakePhrase.PHRASE}\"",
        )
        .setContentText(
            if (state == WakeState.MicBusy) {
                "${Branding.ASSISTANT_NAME} keeps trying and listens again once it's free."
            } else {
                "Heard on this phone only. Say \"${WakePhrase.PHRASE}, hands-free off\" or tap Turn off."
            },
        )
        .addAction(0, "Turn off", action(ACTION_WAKE_OFF, 2))
        .build()

    private fun builder(channel: String): NotificationCompat.Builder {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Listening", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while ${Branding.ASSISTANT_NAME} can hear you."
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(STANDBY_CHANNEL, "Waiting for the wake word", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Required by Android while the wake word is on. Silent and minimized."
            },
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(open)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
    }

    private fun action(name: String, code: Int) = PendingIntent.getService(
        this, code, Intent(this, VoiceService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        /** The quiet-timeout note: the user stopped talking, so it isn't said aloud. */
        const val IDLE_PROBLEM = "Stopped listening after 3 quiet minutes."

        private val _wakeState = MutableStateFlow(WakeState.Off)
        /** What the wake listener is really doing now (not the setting): for truthful screens. */
        val wakeState: StateFlow<WakeState> = _wakeState.asStateFlow()
        private const val MIC_BACK_NOTE_MS = 5_000L
        private const val CHANNEL = "listening"
        private const val STANDBY_CHANNEL = "wake_standby"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "app.shilex.android.STOP"
        private const val ACTION_WAKE_OFF = "app.shilex.android.WAKE_OFF"
        private const val MIC_HANDOVER_MS = 400L
        private const val SPEECH_WAIT_MS = 500L
        private const val SPEECH_WAKE_LOCK_TAG = "app.shilex.android:speech_playback"
        private const val SPEECH_WAKE_LOCK_TIMEOUT_MS = 5 * 60_000L
        private val mainHandler = Handler(Looper.getMainLooper())

        @Volatile private var instance: VoiceService? = null

        fun isAnySpeaking(context: Context): Boolean =
            SelfVoice.isSpeakingNow() || VoiceSession.get(context).speaking || LocalTurn.get(context).speaking

        /** Records speech start/end for [source] and keeps the running foreground service locked in playback mode. */
        fun setSpeaking(context: Context, source: String, speaking: Boolean) {
            val app = context.applicationContext
            if (speaking) {
                SelfVoice.started(source)
            } else {
                SelfVoice.ended(source)
            }
            mainHandler.post {
                val running = instance
                if (running != null) {
                    running.update()
                } else if (speaking) {
                    start(app)
                }
            }
        }

        fun wakeWordWanted(context: Context): Boolean =
            Settings(context).let { it.wakeWord || it.handsFree } &&
                WakeEngine.available(context) &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        /**
         * Starts the service, or updates it if it's already running. A fresh start must
         * happen while the app is on screen (Android blocks starting a mic service from the
         * background); a running service can switch modes at any time.
         */
        fun start(context: Context) {
            instance?.let {
                mainHandler.post { it.update() }
                return
            }
            // Hands-free is on but the microphone permission was taken away: say so, once per run,
            // rather than leaving a user who can't see the screen in silence.
            if (Settings(context).handsFree && !micAllowed(context) && !micNoticeGiven) {
                micNoticeGiven = true
                Diag.w("service: hands-free on, microphone permission missing")
                LocalTurn.get(context).speak("Hands-free can't listen: the microphone permission is off. A caregiver needs to allow it for ${Branding.ASSISTANT_NAME}.")
            }
            if (micAllowed(context)) micNoticeGiven = false
            // Android 14+ requires RECORD_AUDIO to launch a fresh microphone-typed foreground service.
            if (!micAllowed(context)) return
            // Nothing to run; starting would oblige a notification Android then crashes without.
            if (!VoiceSession.get(context).active && !LocalTurn.get(context).active && !isAnySpeaking(context) && !wakeWordWanted(context)) return
            runCatching { ContextCompat.startForegroundService(context, Intent(context, VoiceService::class.java)) }
                .onFailure { Diag.w("service: could not start (${it.javaClass.simpleName})") }
        }

        /** A short beep that says "listening now" (after other audio has been paused). */
        fun listeningTone() = tone(ToneGenerator.TONE_PROP_BEEP2, 180)

        /** A short low blip that says "stopped listening, nothing heard" (no words over a video). */
        fun stoppedTone() = tone(ToneGenerator.TONE_PROP_NACK, 120)

        /** A low double tone: another app took the microphone, so "Rika" can't be heard now. */
        fun micBusyTone() = tone(ToneGenerator.TONE_SUP_ERROR, 300)

        /** A short soft tone: the request is understood and is being worked on (Gemini is slower). */
        fun workingTone() = tone(ToneGenerator.TONE_PROP_PROMPT, 60)

        private fun micAllowed(context: Context) =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        @Volatile private var micNoticeGiven = false

        private fun tone(type: Int, ms: Int) {
            runCatching {
                val tone = ToneGenerator(AudioManager.STREAM_MUSIC, app.shilex.android.audio.VoiceVolume.toneLevel())
                tone.startTone(type, ms)
                Handler(Looper.getMainLooper()).postDelayed({ tone.release() }, ms + 250L)
            }
        }

        /** Pauses (or resumes) the wake listener while voice setup uses the mic. */
        fun voiceSetup(active: Boolean) {
            instance?.let {
                it.setupActive = active
                it.update()
            }
        }

        /** Immediately stops any pending or running wake listener before switching mic sessions. */
        fun pauseWakeImmediately() {
            instance?.let {
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    it.pauseWakeNow()
                } else {
                    mainHandler.post { it.pauseWakeNow() }
                }
            }
        }

        /** The session ended: go back to waiting for the wake word, or stop once speech clears. */
        fun stop(context: Context) {
            instance?.let { mainHandler.post { it.update() } }
        }
    }
}
