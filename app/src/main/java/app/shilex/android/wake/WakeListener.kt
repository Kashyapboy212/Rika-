package app.shilex.android.wake

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.shilex.android.Diag
import app.shilex.android.audio.othersPlaying
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the wake listener is doing, for the notification and the Home screen. */
enum class WakeState { Off, Starting, Listening, MicBusy }

/**
 * Listens for the wake phrase on the phone itself. The audio only goes through a local
 * [WakeEngine]; nothing is recorded, stored or sent. Runs inside VoiceService between requests.
 *
 * Microphone trouble never turns into a restart loop: a mic that won't open, or that Android
 * silences for another app, is retried after a growing pause and reported as [WakeState.MicBusy].
 */
class WakeListener(private val context: Context, private val onWake: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    private var thread: Thread? = null
    @Volatile private var engine: WakeEngine? = null
    private val audio = context.getSystemService(AudioManager::class.java)
    private var lastWake = 0L

    private val _state = MutableStateFlow(WakeState.Off)
    val state: StateFlow<WakeState> = _state.asStateFlow()

    val active: Boolean get() = running

    /** Callers check RECORD_AUDIO first. False if this build has no wake engine. */
    @Synchronized
    fun start(): Boolean {
        if (running) {
            engine?.reload() // a new or forgotten voice applies at once
            return true
        }
        if (!WakeEngine.available(context)) return false
        // A just-stopped listener may still be finishing a chunk with the same engine.
        thread?.join(JOIN_MS)
        running = true
        _state.value = WakeState.Starting
        thread = Thread(::run, "wake").apply { start() }
        return true
    }

    @Synchronized
    fun stop() {
        if (!running) return
        running = false
        _state.value = WakeState.Off
        Diag.i("wake: paused")
    }

    private fun run() {
        val detector = engine ?: WakeEngine.create(context)?.also { engine = it }
        if (detector == null) {
            running = false
            _state.value = WakeState.Off
            Diag.w("wake: no engine could load")
            return
        }
        Diag.i("wake: listening for \"${WakePhrase.PHRASE}\" (${detector.name})")
        var failures = 0
        while (running) {
            val mic = openMic(echoCancel = musicPlaying())
            if (mic == null) {
                failures++
                _state.value = WakeState.MicBusy
                if (!pause(backoffMs(failures))) break
                continue
            }
            _state.value = WakeState.Listening
            val outcome = listen(detector, mic)
            mic.close()
            if (outcome == Outcome.Silenced) {
                failures++
                _state.value = WakeState.MicBusy
                Diag.w("wake: mic silenced by another app, retry in ${backoffMs(failures) / 1000} s")
                if (!pause(backoffMs(failures))) break
            } else {
                failures = 0
            }
        }
        if (_state.value != WakeState.Off && !running) _state.value = WakeState.Off
    }

    private enum class Outcome { Stopped, MusicChanged, Silenced }

    /**
     * Music from the phone's own speaker drowns the phrase. While something plays, the mic
     * switches to the echo-cancelled voice-call source, which on many phones subtracts what the
     * speaker plays; when the music stops it goes back to the plain one.
     *
     * In a quiet room the engine rests (it costs far more than the mic). The last 2.5 s of audio
     * is kept, and when a sound starts the engine catches up on it first.
     */
    private fun listen(detector: WakeEngine, mic: Mic): Outcome {
        val recent = Array(PREROLL_CHUNKS) { ShortArray(CHUNK) }
        var next = 0
        val gate = SpeechGate()
        var awake = false
        var chunks = 0
        var zeros = 0
        var opened = 0
        var peak = 0.0
        var busyNs = 0L
        var slowest = 0L
        detector.reset()
        while (running) {
            if (chunks > 0 && chunks % STATS_CHUNKS == 0) {
                // Numbers only: how often the engine ran and how loud the room was, once a minute.
                // Engine time per 80 ms chunk: above 80 ms the phone falls behind the microphone.
                val avgMs = if (opened > 0) busyNs / opened / 1_000_000 else 0
                Diag.i("wake: alive, engine ran ${opened * 100 / STATS_CHUNKS}% of the last minute, ${avgMs} ms a chunk (slowest ${slowest / 1_000_000}), peak level ${peak.toInt()}, echo=${mic.echoCancel}")
                opened = 0
                peak = 0.0
                busyNs = 0
                slowest = 0
            }
            if (++chunks % MUSIC_CHECK_CHUNKS == 0) {
                if (musicPlaying() != mic.echoCancel) return Outcome.MusicChanged
                if (mic.silenced()) return Outcome.Silenced
            }
            val chunk = recent[next]
            if (!mic.read(chunk)) return Outcome.Silenced
            // A silenced mic delivers exact zeros; a real room never does for long.
            zeros = if (chunk.all { it == 0.toShort() }) zeros + 1 else 0
            if (zeros >= ZERO_CHUNKS) return Outcome.Silenced
            next = (next + 1) % PREROLL_CHUNKS
            peak = maxOf(peak, SpeechGate.rms(chunk))
            // Music keeps the engine on: its loudness would hide a voice from the gate.
            if (!(gate.open(chunk) || mic.echoCancel || !detector.gated)) {
                // The sound just ended: the recogniser decides now, not at the next sound.
                if (awake && detector.flush(mic.echoCancel)) return wake(detector)
                awake = false
                continue
            }
            opened++
            if (!awake) {
                awake = true
                detector.reset()
                for (i in 0 until PREROLL_CHUNKS - 1) {
                    if (detector.heard(recent[(next + i) % PREROLL_CHUNKS], mic.echoCancel)) return wake(detector)
                }
            }
            val began = System.nanoTime()
            if (detector.heard(chunk, mic.echoCancel)) return wake(detector)
            val took = System.nanoTime() - began
            busyNs += took
            slowest = maxOf(slowest, took)
        }
        return Outcome.Stopped
    }

    /** Hands over to the command listener; VoiceService stops this listener meanwhile. */
    private fun wake(detector: WakeEngine): Outcome {
        detector.reset()
        // RIKA AI's own voice saying "Rika" ("Say Rika when you need me") is not the user.
        if (app.shilex.android.local.SelfVoice.recent()) {
            Diag.i("wake: ignored, RIKA AI was speaking")
            return Outcome.MusicChanged // keep listening (reopens the mic as after a media change)
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastWake > COOLDOWN_MS) {
            lastWake = now
            // Exit the capture loop immediately before posting onWake so AudioRecord is released
            // and cannot reopen alongside LocalTurn or VoiceSession.
            running = false
            _state.value = WakeState.Off
            main.post(onWake)
            return Outcome.Stopped
        }
        return Outcome.MusicChanged
    }

    /** Sleeps in small steps so stop() is quick; false if stopped meanwhile. */
    private fun pause(ms: Long): Boolean {
        val end = SystemClock.elapsedRealtime() + ms
        while (running && SystemClock.elapsedRealtime() < end) Thread.sleep(100)
        return running
    }

    private fun musicPlaying(): Boolean = othersPlaying(audio)

    @SuppressLint("MissingPermission")
    private fun openMic(echoCancel: Boolean): Mic? {
        val rate = 16_000
        val minBuffer = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val record = runCatching {
            AudioRecord(
                if (echoCancel && USE_CALL_SOURCE) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION,
                rate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuffer, CHUNK * 2 * 16), // room for the catch-up after a quiet spell
            )
        }.getOrNull() ?: return null
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            Diag.w("wake: mic busy")
            return null
        }
        val canceller = if (echoCancel && AcousticEchoCanceler.isAvailable()) {
            runCatching { AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true } }.getOrNull()
        } else {
            null
        }
        if (echoCancel) Diag.i("wake: music playing, echo canceller=${canceller != null}")
        runCatching { record.startRecording() }
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            canceller?.release()
            record.release()
            Diag.w("wake: mic would not start")
            return null
        }
        return Mic(record, canceller, echoCancel)
    }

    private class Mic(val record: AudioRecord, val canceller: AcousticEchoCanceler?, val echoCancel: Boolean) {
        fun read(chunk: ShortArray): Boolean {
            var filled = 0
            while (filled < chunk.size) {
                val read = record.read(chunk, filled, chunk.size - filled)
                if (read <= 0) return false
                filled += read
            }
            return true
        }

        /** Android 10+ silences a background recorder when a privileged app takes the mic. */
        fun silenced(): Boolean = runCatching {
            val config: AudioRecordingConfiguration? = record.activeRecordingConfiguration
            config?.isClientSilenced == true
        }.getOrDefault(false)

        fun close() {
            runCatching { record.stop() }
            canceller?.release()
            record.release()
        }
    }

    companion object {
        const val CHUNK = WakeWordModel.CHUNK
        private const val COOLDOWN_MS = 2_000L
        private const val JOIN_MS = 800L
        private const val MUSIC_CHECK_CHUNKS = 12 // about once a second
        private const val PREROLL_CHUNKS = 32 // more than openWakeWord needs to settle after a reset
        private const val STATS_CHUNKS = 750 // one minute
        // The voice-call source (echo canceller) heard no far voice under media on the test phone.
        private const val USE_CALL_SOURCE = false
        private const val ZERO_CHUNKS = 25 // 2 s of exact silence

        /** 2 s, 4 s, 8 s … up to a minute between tries. Pure, so it is unit-tested. */
        fun backoffMs(failures: Int): Long = (1_000L shl failures.coerceIn(1, 6)).coerceAtMost(60_000L)
    }
}
