package app.shilex.android.assistant

import android.app.Application
import android.content.Context
import android.os.SystemClock
import app.shilex.android.Diag
import app.shilex.android.audio.MicRecorder
import app.shilex.android.audio.TalkOver
import app.shilex.android.audio.WaveStop
import app.shilex.android.audio.MusicPause
import app.shilex.android.control.ControlService
import app.shilex.android.audio.Speaker
import app.shilex.android.audio.VOICE_LEVEL
import app.shilex.android.audio.VoiceVolume
import app.shilex.android.audio.headphonesConnected
import app.shilex.android.audio.pcmLevel
import app.shilex.android.local.SelfVoice
import app.shilex.android.data.KeyCheckResult
import app.shilex.android.data.KeyVault
import app.shilex.android.data.Settings
import app.shilex.android.data.UsageStats
import app.shilex.android.data.checkGeminiKey
import app.shilex.android.live.LiveClient
import app.shilex.android.live.LiveEvent
import app.shilex.android.learn.Habits
import app.shilex.android.live.LiveProtocol
import app.shilex.android.task.TaskTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

enum class Phase { Off, Connecting, Listening, Speaking }

data class UiState(
    val hasKey: Boolean,
    val phase: Phase = Phase.Off,
    val lines: List<Line> = emptyList(),
    val problem: String? = null,
    /** A permission a tool needs; the screen asks for it, then calls permissionAnswered. */
    val permissionNeeded: String? = null,
)

/**
 * Voice session: mic → Gemini Live → speaker, with reconnects and an idle timeout. One per
 * process, so it keeps running in VoiceService after the user leaves the app.
 */
class VoiceSession private constructor(private val app: Application) : LiveClient.Listener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val vault = KeyVault(app)
    private val settings = Settings(app)
    private val http = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).build()
    private val client = LiveClient(http)
    private val speaker = Speaker()
    private val mic = MicRecorder(::onMicChunk)
    private val wave = WaveStop(app) { interrupt("a wave") }
    private val talkOver = TalkOver(speaker)
    private val transcript = Transcript()
    private val tools = ToolRunner(
        app,
        http,
        scope,
        answer = { client.send(LiveProtocol.toolResponseMessage(it)) },
        askPermission = { permission -> _state.update { it.copy(permissionNeeded = permission) } },
        onScreen = { screenVisible },
        note = { if (wanted) client.send(LiveProtocol.appNoteMessage(it)) },
        endSoon = ::endAfterReply,
    )
    private val musicPause = MusicPause(app, tag = "audio[live]").apply {
        setFocusListener(object : MusicPause.FocusListener {
            override fun onDuckChanged(ducked: Boolean) {
                val factor = if (ducked) MusicPause.DUCK_VOLUME_FACTOR else 1.0f
                speaker.setDuckFactor(factor)
                if (speaking) {
                    Diag.i("reply[live]: ${if (ducked) "ducked" else "restored"} volume for transient sound")
                }
            }

            override fun onTransientPause(reason: String) {
                if (!speaking) return
                Diag.i("reply[live]: pausing speaker on temporary focus loss ($reason)")
                speaker.pauseForFocus()
            }

            override fun onFocusResume(reason: String) {
                if (!speaker.isPausedForFocus) return
                Diag.i("reply[live]: resuming speaker after focus gain ($reason)")
                speaker.resumeFromFocus()
            }

            override fun onPermanentLoss(reason: String) {
                if (!speaking) return
                Diag.w("reply[live]: stopping speaker on confirmed focus loss ($reason)")
                interrupt("audio focus lost: $reason")
            }
        })
    }

    /** Set by MainActivity; apps can only be opened directly while RIKA AI is on screen. */
    @Volatile var screenVisible = false

    private val _state = MutableStateFlow(UiState(hasKey = vault.read(KeyVault.GEMINI_KEY) != null))
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _level = MutableStateFlow(0f)

    /** Loudness of the user's voice or the reply, 0..1, so the orb can move with it. */
    val level: StateFlow<Float> = _level.asStateFlow()

    @Volatile private var wanted = false; @Volatile private var startedAt = 0L
    @Volatile private var wakeActivated = false
    @Volatile private var awaitFirstReply = false
    @Volatile private var lastTurnEndedAt = 0L
    @Volatile private var musicAsked = false // a tool started music: don't pause it again
    @Volatile private var pendingText: String? = null
    @Volatile private var replyInFlight = false // true while waiting for server TurnComplete on the active reply
    @Volatile private var pendingReconnect = false // defer GoAway reconnect until the current reply finishes playing
    @Volatile private var markedSpeaking = false

    /** True from start() until stop(). */
    val active: Boolean get() = wanted

    /** True while streaming, pausing for temporary focus loss, or draining Gemini Live reply audio. */
    val speaking: Boolean get() = replyInFlight || speaker.isBusy(tailMs = 0)

    private fun updateSpeakingProtection(isSpeaking: Boolean) {
        if (isSpeaking == markedSpeaking) return
        markedSpeaking = isSpeaking
        VoiceService.setSpeaking(app, SelfVoice.SOURCE_LIVE, isSpeaking)
    }
    @Volatile private var resumeHandle: String? = null
    @Volatile private var droppingReply = false
    @Volatile private var lastActivity = 0L
    private var retries = 0; private var watchdog: Job? = null; private var turnDoneJob: Job? = null

    // Timings for the diagnostic log (never the words themselves).
    private var connectAt = 0L
    @Volatile private var heardUser = false; @Volatile private var replyStarted = false
    @Volatile private var voiceAt = 0L; @Volatile private var mutedChunks = 0; @Volatile private var loudest = 0

    suspend fun saveKey(key: String): String? {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) return "Paste your Gemini key first."
        return when (val result = checkGeminiKey(http, trimmed)) {
            KeyCheckResult.Ok -> {
                vault.write(KeyVault.GEMINI_KEY, trimmed)
                _state.update { it.copy(hasKey = true, problem = null) }
                null
            }
            is KeyCheckResult.Problem -> result.message
        }
    }

    fun forgetKey() {
        stop("key removed")
        vault.remove(KeyVault.GEMINI_KEY)
        _state.update { it.copy(hasKey = false) }
    }

    /** Call only after the mic is allowed. [firstText], heard or typed, goes to Gemini as the user's turn. */
    fun start(firstText: String? = null, fromWake: Boolean = false) {
        // Typed during a session (floating orb): send now, or once connected.
        if (wanted && firstText != null) {
            lastTurnEndedAt = 0L
            return tools.userSpoke(firstText).also {
                if (_state.value.phase == Phase.Connecting) pendingText = firstText else client.send(LiveProtocol.userTextMessage(firstText))
            }
        }
        pendingText = firstText
        // Music playing would drown the user's voice; it resumes when the session ends.
        musicPause.pause()
        if (wanted) return
        VoiceService.pauseWakeImmediately()
        wanted = true
        wakeActivated = fromWake
        awaitFirstReply = fromWake && firstText != null
        lastTurnEndedAt = 0L
        retries = 0
        resumeHandle = null
        replyInFlight = false
        pendingReconnect = false
        droppingReply = false
        turnDoneJob?.cancel()
        turnDoneJob = null
        applyVoiceSettings()
        resetTurnLog()
        musicAsked = false
        Diag.i("session: start (fromWake=$fromWake, headphones=${headphonesConnected(app)})")
        talkOver.reset(newConversation = true)
        VoiceService.start(app)
        ControlService.instance?.overlay?.stopped = false
        lastActivity = SystemClock.elapsedRealtime()
        startedAt = lastActivity
        connect()
        watchdog = scope.launch {
            var musicChecks = 0
            var repaused = false
            while (isActive) {
                delay(WATCH_MS)
                val speakingNow = replyInFlight || speaker.isBusy(tailMs = 1_500)
                val now = SystemClock.elapsedRealtime()
                if (speakingNow) {
                    musicChecks = 0
                    lastTurnEndedAt = 0L
                    lastActivity = now
                    continue
                }
                // Music sounds like speech and keeps a session open forever. YouTube Music sometimes resumes by itself
                // after pausing, so pause it once more; if it plays again the user wants it, so end and let "Rika" listen.
                musicChecks = if (musicPause.othersPlaying()) musicChecks + 1 else 0
                if (musicAsked) {
                    musicChecks = 0
                } else if (musicChecks >= 1 && !repaused) {
                    repaused = true
                    musicChecks = 0
                    Diag.i("audio: music resumed by itself, pausing again")
                    musicPause.pause()
                } else if (musicChecks >= 2) {
                    stop("music playing")
                } else if (wakeActivated) {
                    val timedOutFollowUp = lastTurnEndedAt > 0L && now - lastTurnEndedAt >= WAKE_FOLLOW_UP_MS
                    val timedOutNoCommand = !heardUser && pendingText == null && lastTurnEndedAt == 0L && now - startedAt >= WAKE_IDLE_MS
                    if (timedOutFollowUp) {
                        VoiceService.stoppedTone()
                        stop("follow-up timeout")
                    } else if (timedOutNoCommand) {
                        VoiceService.stoppedTone()
                        stop("no command after activation")
                    }
                } else if (now - lastActivity > IDLE_MS) {
                    stop("idle for 3 minutes")
                    _state.update { it.copy(problem = VoiceService.IDLE_PROBLEM) }
                }
            }
        }
    }

    /** Ends the session; [reason] goes to the diagnostic log. */
    fun stop(reason: String) {
        if (wanted) Diag.i("session: stop ($reason)")
        // One Gemini conversation in which the user was heard counts as one task (opt-in usage counts).
        if (wanted && lastActivity > startedAt) UsageStats.geminiDone(app, reason, SystemClock.elapsedRealtime() - startedAt)
        wanted = false
        wakeActivated = false
        awaitFirstReply = false
        lastTurnEndedAt = 0L
        replyInFlight = false
        pendingReconnect = false
        droppingReply = false
        turnDoneJob?.cancel()
        turnDoneJob = null
        wave.watch(false)
        updateSpeakingProtection(false)
        tools.reset()
        ControlService.instance?.overlay?.cancelPending()
        watchdog?.cancel()
        mic.stop()
        client.close()
        speaker.flush("session stop: $reason")
        transcript.endTurn()
        musicPause.resume()
        VoiceService.stop(app)
        _state.update { it.copy(phase = Phase.Off) }
        _level.value = 0f
    }

    /** Applies the latest persisted output volume, speed, and pitch to active Gemini audio output. */
    fun applyVoiceSettings() {
        val config = settings.voiceConfig()
        VoiceVolume.update(config.clampedVolume)
        speaker.setVolume(config.clampedVolume)
        speaker.setSpeedAndPitch(config.clampedRate, config.clampedPitch)
    }

    private fun loudness(level: Int) = (level / LOUD_LEVEL).coerceIn(0f, 1f)

    /** Ends the session only after the reply finishes generating and drains cleanly from the speaker. */
    private fun endAfterReply() {
        musicAsked = true
        scope.launch {
            val waitStart = SystemClock.elapsedRealtime()
            while (wanted && !replyInFlight && !speaker.isBusy(tailMs = 0) && SystemClock.elapsedRealtime() - waitStart < FIRST_AUDIO_WAIT_MS) {
                delay(100)
            }
            while (wanted && (replyInFlight || speaker.isBusy(tailMs = 300) || _state.value.phase == Phase.Connecting)) {
                delay(100)
            }
            if (wanted) {
                stop("music started")
            }
        }
    }

    /** Tap while speaking: intentionally silence the rest of this reply and listen again. */
    fun interrupt(how: String = "tap") {
        if (_state.value.phase != Phase.Speaking && !speaker.isBusy(tailMs = 0)) return
        Diag.i("reply: stopped by $how")
        turnDoneJob?.cancel()
        turnDoneJob = null
        wave.watch(false)
        droppingReply = true
        replyInFlight = false
        speaker.flush("interrupt: $how")
        updateSpeakingProtection(false)
        _state.update { it.copy(phase = Phase.Listening) }
    }

    /** The user answered a tool's permission request; tell the model so it can carry on. */
    fun permissionAnswered(granted: Boolean) {
        val permission = _state.value.permissionNeeded ?: return
        _state.update { it.copy(permissionNeeded = null) }
        if (wanted) client.send(LiveProtocol.appNoteMessage(ToolRunner.permissionNote(permission, granted)))
    }

    fun micUnavailable() {
        stop("mic permission refused")
        _state.update { it.copy(problem = "The microphone is needed to talk. Allow it in the app's settings.") }
    }

    private fun connect() {
        val key = vault.read(KeyVault.GEMINI_KEY)
        if (key == null) {
            wanted = false
            _state.update { it.copy(hasKey = false, phase = Phase.Off) }
            return
        }
        _state.update { it.copy(phase = Phase.Connecting, problem = null) }
        connectAt = SystemClock.elapsedRealtime()
        Diag.i("socket: connecting (try ${retries + 1}, resume=${resumeHandle != null}, model=${settings.model})")
        val selectedProfile = settings.voiceProfile
        val setup = LiveProtocol.Setup(
            model = settings.model,
            systemInstruction = Instructions.build(
                settings.replyLanguage,
                java.time.ZonedDateTime.now(),
                if (settings.learning) Habits.get(app).summaryUnlessLocked(app, java.time.LocalTime.now().hour) else "",
                selectedProfile,
            ),
            voice = selectedProfile.geminiVoice,
            languages = settings.speechLanguages,
            resumeHandle = resumeHandle,
            tools = tools.declarations(),
        )
        client.connect(key, setup, this)
    }

    override fun onEvent(event: LiveEvent) {
        when (event) {
            LiveEvent.SetupComplete -> {
                Diag.i("socket: ready in ${SystemClock.elapsedRealtime() - connectAt} ms")
                retries = 0
                if (!mic.start()) {
                    stop("mic busy")
                    _state.update { it.copy(problem = "Another app is using the microphone.") }
                    return
                }
                _state.update { it.copy(phase = Phase.Listening) }
                pendingText?.let {
                    pendingText = null
                    client.send(LiveProtocol.userTextMessage(it))
                }
            }
            is LiveEvent.Audio -> if (!droppingReply) {
                turnDoneJob?.cancel()
                turnDoneJob = null
                replyInFlight = true
                lastTurnEndedAt = 0L
                lastActivity = SystemClock.elapsedRealtime()
                if (!replyStarted) {
                    replyStarted = true
                    if (!musicPause.isHeld && !musicPause.isPausedByFocus) {
                        musicPause.pause()
                    }
                    val wait = if (voiceAt > 0) "${SystemClock.elapsedRealtime() - voiceAt} ms after you stopped talking" else "with no voice heard"
                    Diag.i("reply: first audio $wait (screenVisible=$screenVisible, focusHeld=${musicPause.isHeld})")
                }
                updateSpeakingProtection(true)
                speaker.play(event.pcm, event.sampleRate)
                _level.value = loudness(pcmLevel(event.pcm))
                _state.update { it.copy(phase = Phase.Speaking) }
                wave.watch(settings.waveToStop)
            }
            is LiveEvent.UserText -> {
                lastTurnEndedAt = 0L
                lastActivity = SystemClock.elapsedRealtime()
                if (!heardUser) {
                    Diag.i("user: speech heard")
                    TaskTracker.heard()
                }
                heardUser = true
                tools.userSpoke(event.text)
                _state.update { it.copy(lines = transcript.add(fromUser = true, event.text)) }
            }
            is LiveEvent.AssistantText -> if (!droppingReply) {
                turnDoneJob?.cancel()
                turnDoneJob = null
                lastTurnEndedAt = 0L
                lastActivity = SystemClock.elapsedRealtime()
                _state.update { it.copy(lines = transcript.add(fromUser = false, event.text)) }
            }
            LiveEvent.Interrupted -> {
                if (!droppingReply && !settings.talkOver) {
                    // Ignore stray server-side VAD interrupts when barge-in is off so echo or jitter cannot clip replies.
                    Diag.i("reply: ignored unrequested server interrupt while barge-in is off")
                    return
                }
                Diag.i("reply: interrupted by the user's voice")
                turnDoneJob?.cancel()
                turnDoneJob = null
                wave.watch(false)
                droppingReply = false
                replyInFlight = false
                replyStarted = false
                awaitFirstReply = false
                lastTurnEndedAt = 0L
                speaker.flush("server interrupted (talkOver=${settings.talkOver})")
                updateSpeakingProtection(false)
                transcript.endTurn()
                _state.update { it.copy(phase = Phase.Listening) }
            }
            LiveEvent.TurnComplete -> {
                replyInFlight = false
                speaker.endReply()
                logTurnEnd()
                droppingReply = false
                transcript.endTurn()
                turnDoneJob?.cancel()
                turnDoneJob = scope.launch {
                    while (wanted && (replyInFlight || speaker.isBusy(tailMs = 350))) delay(60)
                    if (!wanted || replyInFlight) return@launch
                    Diag.i("reply: playback drained completely (screenVisible=$screenVisible)")
                    awaitFirstReply = false
                    lastTurnEndedAt = SystemClock.elapsedRealtime()
                    wave.watch(false)
                    updateSpeakingProtection(false)
                    if (_state.value.phase == Phase.Speaking) {
                        _state.update { it.copy(phase = Phase.Listening) }
                    }
                    if (pendingReconnect) {
                        pendingReconnect = false
                        Diag.i("socket: completing deferred reconnect after reply finished")
                        client.close()
                        connect()
                        return@launch
                    }
                    tools.openPending().also { tools.afterTurn() }
                }
            }
            is LiveEvent.ToolCall -> {
                lastActivity = SystemClock.elapsedRealtime()
                tools.handle(event.calls)
            }
            is LiveEvent.ToolCancelled -> tools.cancel(event.ids)
            is LiveEvent.ResumeHandle -> resumeHandle = event.handle
            LiveEvent.GoAway -> if (wanted) {
                if (replyInFlight || speaker.isBusy(tailMs = 200)) {
                    pendingReconnect = true
                    Diag.i("socket: server asked to reconnect; waiting for reply playback to finish")
                } else {
                    Diag.i("socket: server asked to reconnect")
                    client.close()
                    connect()
                }
            }
        }
    }

    override fun onClosed(problem: String?) {
        mic.stop()
        replyInFlight = false
        speaker.endReply()
        if (!wanted) return
        if (retries < MAX_RETRIES) {
            retries++
            Diag.w("socket: lost, retry $retries of $MAX_RETRIES (preserving buffered audio)")
            scope.launch {
                // Let already-buffered audio finish smoothly across transient network drops.
                while (wanted && speaker.isAudible(tailMs = 200)) delay(100)
                if (wanted) updateSpeakingProtection(false)
                delay(1_000L * retries)
                if (wanted) connect()
            }
        } else {
            Diag.w("socket: giving up after $MAX_RETRIES retries ($problem)")
            stop("connection lost")
            _state.update { it.copy(problem = problem ?: "Lost the connection to Gemini.") }
        }
    }

    private fun onMicChunk(raw: ByteArray) {
        if (awaitFirstReply) {
            mutedChunks++
            return
        }
        val pcm = talkOver.clean(raw)
        val echoRisk = settings.halfDuplex && !headphonesConnected(app)
        // Hold the microphone silent while RIKA is generating or speaking (including brief network pauses)
        // unless the user intentionally enabled talk-over barge-in or taps to interrupt.
        if (replyInFlight || speaker.isBusy(tailMs = 450)) {
            if (!settings.talkOver) {
                mutedChunks++
                return
            }
            if (echoRisk) {
                val voice = talkOver.duringReply(raw, pcm)
                if (voice == null) {
                    mutedChunks++
                    return
                }
                interrupt("you talked over it")
                voice.forEach(client::sendAudio)
                return
            }
        }
        val level = pcmLevel(pcm)
        _level.value = loudness(level)
        if (level > loudest) loudest = level
        if (!replyStarted && level >= VOICE_LEVEL) voiceAt = SystemClock.elapsedRealtime()
        client.sendAudio(pcm)
    }

    private fun logTurnEnd() {
        Diag.i(
            "turn: done, mic muted ${mutedChunks * 100} ms for echo (peak ${talkOver.rawPeak}, after canceller " +
                "${talkOver.cleanPeak}, talk-over from ${talkOver.readyAfterMs} ms), speaker gaps ${speaker.takeGaps()}, " +
                "loudest mic level $loudest",
        )
        resetTurnLog()
    }

    private fun resetTurnLog() {
        speaker.takeGaps()
        mutedChunks = 0
        loudest = 0
        talkOver.reset()
        heardUser = false
        voiceAt = 0
        replyStarted = false
    }

    companion object {
        private const val MAX_RETRIES = 3
        private const val FIRST_AUDIO_WAIT_MS = 4_000L
        private const val IDLE_MS = 3 * 60_000L
        private const val WAKE_IDLE_MS = 8_000L
        private const val WAKE_FOLLOW_UP_MS = 6_000L
        private const val LOUD_LEVEL = 3_000f // a clear voice near the phone
        private const val WATCH_MS = 1_000L

        @Volatile private var instance: VoiceSession? = null

        fun get(context: Context): VoiceSession = instance ?: synchronized(this) {
            instance ?: VoiceSession(context.applicationContext as Application).also { instance = it }
        }
    }
}
