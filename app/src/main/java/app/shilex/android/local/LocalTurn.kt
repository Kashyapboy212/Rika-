package app.shilex.android.local

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.shilex.android.Diag
import app.shilex.android.agent.AgentOrchestrator
import app.shilex.android.ai.AiModelCatalog
import app.shilex.android.ai.AiProvider
import app.shilex.android.assistant.VoiceService
import app.shilex.android.assistant.VoiceSession
import app.shilex.android.audio.MusicPause
import app.shilex.android.control.ControlService
import app.shilex.android.control.ControlSession
import app.shilex.android.control.LockedUse
import app.shilex.android.data.KeyVault
import app.shilex.android.data.Network
import app.shilex.android.data.UsageStats
import app.shilex.android.screen.LiveScreenAssistant
import app.shilex.android.wake.WakePhrase
import app.shilex.android.data.Settings
import app.shilex.android.learn.Habits
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What a local turn is doing, for the Home screen. */
enum class LocalPhase { Idle, Listening, Doing, Speaking }

/**
 * One request after the wake word, handled on the phone: speech → [LocalRouter] →
 * [LocalActions] → a short spoken reply. Requests it doesn't know go to a Gemini session
 * with the words already heard. Speech is heard by the phone's own on-device recogniser if it
 * has one, else by Vosk offline ([OfflineSpeech]); the phone's network recogniser only if the
 * user allowed it in Settings (it sends the audio to its provider, usually Google).
 */
class LocalTurn private constructor(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val settings = Settings(context)
    private val actions = LocalActions(context)
    private val steps = StepRunner(context, actions, main)
    private val musicPause = MusicPause(context, tag = "audio[local]")
    private val offline = OfflineSpeech.get(context)
    private val listener = CommandListener(context, Events())
    private val voice = ReplyVoice(context, main, musicPause) { afterSpeech() }
    private var pendingListen: Runnable? = null
    private var heardAt = 0L
    private var heardFrom = 0L
    // After "Rika" commands follow one another until the silence interval runs out ([ListenWindow]).
    private val personal = Personal(context, main, actions)
    private val briefer = app.shilex.android.notify.Briefer(context)
    private val wifi = WifiOffer(context, main, { reply(it) }, { handOff(it) })
    private val window = ListenWindow({ settings.listenSeconds * 1000L }, SystemClock::elapsedRealtime)
    private val expire = Runnable { listener.close().also { windowClosed() } }
    private var kind: String? = null
    private var freshNext = true
    private var typedTurn = false
    private var startedFromWake = false
    private var endAfterReply = false
    private var followUp = false // false until the first request after "Rika" was heard
    private var wifiFor: String? = null // a request waiting for the answer to "Shall I turn on Wi-Fi?"
    @Volatile private var mediaUntrusted = false
    private var afterSpeech: () -> Unit = {}

    @Volatile var active = false
        private set

    /** True while a local reply, briefing, notice, or preview is speaking. */
    val speaking: Boolean get() = voice.isSpeaking || _phase.value == LocalPhase.Speaking

    private val _phase = MutableStateFlow(LocalPhase.Idle)
    val phase: StateFlow<LocalPhase> = _phase.asStateFlow()

    /** A Home-screen quick action: runs [command] at once, without speech. */
    fun runNow(command: LocalCommand): String {
        val result = runCatching { actions.run(command) }.getOrElse { LocalResult("That didn't work.") }
        if (!result.handOff) habits()?.record(command, hourNow())
        val reply = if (result.handOff) "Ask by voice for this one." else result.reply.ifEmpty { "Done." }
        ActivityLog.add(ActivityLog.Entry(command.label, reply, local = true))
        return reply
    }

    fun recogniser(): String? = listener.kind()

    /**
     * True if this turn took over; false means the caller should start Gemini as before.
     * [fromWake]: other audio is paused (and checked) before a short tone says "listening".
     */
    fun start(fromWake: Boolean = false): Boolean {
        if (active) return true
        val kind = recogniser() ?: return false.also { Diag.i("local: no allowed speech recogniser, using Gemini") }
        this.kind = kind
        startedFromWake = fromWake
        followUp = false
        personal.newSession()
        active = true
        typedTurn = false
        endAfterReply = false
        freshNext = true
        mediaUntrusted = false
        VoiceService.pauseWakeImmediately()
        voice.stopPreview()
        musicPause.pause()
        warmUpVoice()
        if (fromWake) {
            _phase.value = LocalPhase.Speaking
            VoiceService.start(context)
            musicPause.awaitQuiet(QUIET_WAIT_MS) { quiet ->
                if (!active) return@awaitQuiet
                // Media that won't stop (YouTube's home preview) could speak into the command:
                // then only on-phone commands count and nothing goes to Gemini.
                mediaUntrusted = !quiet
                if (!quiet) Diag.w("local: media still playing, phone commands only this turn")
                speakConfirmationThenListen(kind)
            }
        } else {
            _phase.value = LocalPhase.Listening
            VoiceService.start(context) // stops the wake listener so the recogniser gets the mic
            scheduleListen(kind, MIC_HANDOVER_MS)
        }
        return true
    }

    /**
     * Speaks a natural confirmation in RIKA's configured voice after wake detection when falling
     * straight back to a wake-triggered Gemini Live session, then invokes [onConfirmed].
     */
    fun confirmBeforeCloud(onConfirmed: () -> Unit) {
        if (active || VoiceSession.get(context).active) return
        cancelPendingListen()
        main.removeCallbacks(expire)
        startedFromWake = true
        followUp = false
        active = true
        typedTurn = false
        endAfterReply = false
        freshNext = true
        mediaUntrusted = false
        VoiceService.pauseWakeImmediately()
        voice.stopPreview()
        musicPause.pause()
        warmUpVoice()
        _phase.value = LocalPhase.Speaking
        VoiceService.start(context)
        musicPause.awaitQuiet(QUIET_WAIT_MS) { quiet ->
            if (!active) return@awaitQuiet
            if (!quiet) Diag.w("local: media still playing during cloud wake confirmation")
            afterSpeech = {
                afterSpeech = {}
                if (active) {
                    onConfirmed()
                    active = false
                    _phase.value = LocalPhase.Idle
                    VoiceService.stop(context)
                }
            }
            if (!voice.reply(CONFIRMATION_PHRASE)) {
                afterSpeech = {}
                VoiceService.listeningTone()
                onConfirmed()
                active = false
                _phase.value = LocalPhase.Idle
                VoiceService.stop(context)
            }
        }
    }

    private fun speakConfirmationThenListen(kind: String) {
        cancelPendingListen()
        main.removeCallbacks(expire)
        listener.close()
        afterSpeech = {
            afterSpeech = {}
            if (active) {
                _phase.value = LocalPhase.Listening
                scheduleListen(kind, 0L)
            }
        }
        _phase.value = LocalPhase.Speaking
        VoiceService.start(context)
        if (!voice.reply(CONFIRMATION_PHRASE)) {
            afterSpeech = {}
            _phase.value = LocalPhase.Listening
            VoiceService.listeningTone()
            scheduleListen(kind, TONE_MS)
        }
    }

    /**
     * A typed request (Home or the orb's box): the same path as speech, phone first then Gemini,
     * without the microphone; the reply is spoken. A running Gemini chat gets it as the next turn.
     */
    fun typed(text: String) {
        if (VoiceSession.get(context).active) return VoiceSession.get(context).start(text)
        if (!active && text.isNotBlank()) begin(text, listenAfter = false)
    }

    /**
     * A phone-only command said during a Gemini chat (show numbers, tap 5): the chat ends and the
     * phone does it, then keeps listening for the next command as after "Rika".
     */
    fun takeOver(text: String) {
        if (active) return
        kind = recogniser() ?: return
        begin(text, listenAfter = true)
    }

    private fun begin(text: String, listenAfter: Boolean) {
        cancelPendingListen()
        active = true; typedTurn = !listenAfter; followUp = listenAfter
        endAfterReply = false; freshNext = true; mediaUntrusted = false
        heardAt = SystemClock.elapsedRealtime().also { heardFrom = it }
        VoiceService.start(context) // keep process in foreground and pause wake listener while replying
        musicPause.pause()
        warmUpVoice()
        main.postDelayed({ if (active) handle(listOf(text)) }, if (voice.ready) 0 else ReplyVoice.WARMUP_MS)
    }

    /** Says [text] aloud outside a turn (lock screen, a script that couldn't finish, message alerts). */
    fun speak(text: String) {
        main.removeCallbacksAndMessages(SHUTDOWN)
        voice.notice(text)
    }

    /** Plays a voice preview from Settings through the shared non-overlapping TTS controller. */
    fun previewVoice(config: app.shilex.android.audio.VoiceConfig, sampleText: String, onFinished: () -> Unit): Boolean {
        main.removeCallbacksAndMessages(SHUTDOWN)
        return voice.preview(config, sampleText, onFinished)
    }

    fun stopPreview() = voice.stopPreview()

    fun updateVoiceVolume(volume: Float) = voice.updateVolume(volume)

    /** Intentionally cuts short an active local spoken reply when the user taps the orb. */
    fun interrupt(reason: String = "tap") {
        if (!speaking) return
        Diag.i("local: interrupting reply ($reason)")
        cancelPendingListen()
        NoisyGuard.release(context)
        voice.stop(reason)
    }

    /** Intentionally stops an active local listening or speaking turn and returns to standby. */
    fun stop(reason: String = "stop") {
        if (!active && !speaking) return
        Diag.i("local: stopping turn ($reason)")
        afterSpeech = {}
        endAfterReply = true
        cancelPendingListen()
        NoisyGuard.release(context)
        voice.stop(reason)
        finish()
    }

    /**
     * Opens listening again for the next command, with a fresh interval. Not after a typed request
     * or an ending command, not on a locked phone, and not while a video plays again (its speech
     * would be heard as commands): then it's back to "Rika".
     */
    private fun listenAgain() {
        if (!active) return
        if (voice.isSpeaking || musicPause.isPausedByFocus) {
            Diag.i("local: deferring listenAgain while speech is still active or paused for focus")
            kind?.let { scheduleListen(it, 200L) }
            return
        }
        val k = kind ?: recogniser()
        if (k == null || typedTurn || endAfterReply || LockedUse.locked(context) || musicPause.othersPlaying()) return finish()
        freshNext = true
        _phase.value = LocalPhase.Listening
        VoiceService.listeningTone()
        scheduleListen(k, TONE_MS)
    }

    private fun scheduleListen(kind: String, delayMs: Long) {
        cancelPendingListen()
        val task = Runnable {
            pendingListen = null
            listen(kind)
        }
        pendingListen = task
        main.postDelayed(task, delayMs)
    }

    private fun cancelPendingListen() {
        pendingListen?.let(main::removeCallbacks)
        pendingListen = null
    }

    private fun listen(kind: String) {
        if (!active) return
        // Wait until any spoken reply, trailing queued chunk, or temporary focus pause finishes before opening the mic.
        if (voice.isSpeaking || _phase.value == LocalPhase.Speaking || musicPause.isPausedByFocus) {
            scheduleListen(kind, 200L)
            return
        }
        heardFrom = SystemClock.elapsedRealtime()
        listener.listen(kind)
    }

    /** The silence interval ran out: a short cue, and back to "Rika" (the session goes on). */
    private fun windowClosed() {
        Diag.i("local: no command within the interval, back to the wake word")
        VoiceService.stoppedTone()
        finish()
    }

    private fun next(step: ListenWindow.Next) {
        when (step) {
            is ListenWindow.Next.Rearm -> kind?.let { k -> scheduleListen(k, step.afterMs) } ?: finish()
            ListenWindow.Next.Expire -> windowClosed()
            ListenWindow.Next.GiveUp -> reply(LocalResult("I can't hear you right now. Say ${WakePhrase.PHRASE} to try again.")).also { endAfterReply = true }
        }
    }

    private inner class Events : CommandListener.Events {
        override fun ready() {
            val overrideLimitMs = if (followUp) FOLLOW_UP_MS else null
            window.ready(freshNext, overrideLimitMs)
            freshNext = false
            main.removeCallbacks(expire)
            window.remainingMs()?.let { main.postDelayed(expire, it) }
        }

        override fun speechStarted() {
            window.speechStarted()
            main.removeCallbacks(expire) // the interval pauses while the user speaks
        }

        override fun heard(texts: List<String>) {
            heardAt = SystemClock.elapsedRealtime()
            main.removeCallbacks(expire)
            window.heard()
            handle(texts)
        }

        override fun nothingHeard() {
            main.removeCallbacks(expire)
            if (active) next(window.nothingHeard())
        }

        override fun failed(error: Int) {
            main.removeCallbacks(expire)
            if (active) next(window.failed())
        }

        override fun unavailable() = handOff(null)
    }

    private fun handle(texts: List<String>) {
        if (texts.none { it.trim().length >= 2 }) {
            Diag.i("local: ignoring empty or 1-char noise fragment")
            _phase.value = LocalPhase.Listening
            return next(window.ignoredSpeech())
        }
        // Only "Rika" again (said twice, or the wake fired early): just listen once more.
        if (texts.isNotEmpty() && WakePhrase.onlyThePhrase(texts.first())) {
            Diag.i("local: heard only the wake phrase, listening again")
            reply(LocalResult("", followUp = true))
            return
        }
        val firstUtterance = !followUp || typedTurn
        followUp = true
        wifiFor?.let { pending ->
            wifiFor = null
            if (wifi.answer(texts, pending)) return
        }
        personal.before(texts)?.let { return reply(LocalResult(it)) }
        briefer.request(texts)?.let { return speakBriefing(it) }
        _phase.value = LocalPhase.Doing
        ControlSession.touch()
        val locked = LockedUse.locked(context)
        // Several requests in one sentence: all on the phone in order, or all to Gemini.
        when (val plan = Steps.plan(texts)) {
            is Steps.Plan.Local -> return if (locked && !plan.commands.all(LockedUse::allows)) unlockFirst() else runSteps(plan.commands)
            Steps.Plan.Mixed -> if (!mediaUntrusted) {
                Diag.i("local: several requests (${texts.take(3).joinToString(" | ") { Steps.shape(it) }}), not all on the phone, asking Gemini")
                return handOff(texts.firstOrNull())
            }
            Steps.Plan.Single -> Unit
        }
        // Screen understanding voice commands ("Hey RIKA, screen par kya hai?", "Is page ka summary batao", etc.)
        ScreenCommandRouter.match(texts)?.let { screenIntent ->
            if (locked) return unlockFirst()
            return handleScreenIntent(screenIntent)
        }
        // Phrases learned from earlier Gemini fallbacks run locally too.
        val command = actions.pick(texts) ?: personal.alias(texts) ?: habits()?.lookup(texts)
        if (command == null) texts.firstOrNull()?.let(personal::missed)
        // Numbers on screen: the user is navigating, so anything that isn't a phone command is a
        // mishearing. Do nothing, keep listening and let them say it again (no Gemini guess).
        if (command == null && ControlService.instance?.numbers?.showing == true) {
            Diag.i("local: not a command while numbers are on, asking again")
            reply(LocalResult("Sorry, I didn't catch that. Say it again, or say hide numbers to ask something else.", followUp = true))
            return
        }
        // A follow-up that isn't a phone command may be someone else talking or a TV: it is ignored,
        // never sent to Gemini and never extends the follow-up timer, unless the user addresses RIKA.
        if (command == null && !firstUtterance && texts.none(WakePhrase::addressed)) {
            Diag.i("local: follow-up wasn't a phone command, ignored")
            _phase.value = LocalPhase.Listening
            return next(window.ignoredSpeech()) // quietly, no tone, and preserve the countdown
        }
        if (command == null && mediaUntrusted) {
            Diag.i("local: no local match while media played, not sending to Gemini")
            reply(LocalResult("Sorry, I didn't catch that. Say ${WakePhrase.PHRASE} and try again."))
            return
        }
        if (command == null) {
            Diag.i("local: no local match, asking Gemini")
            handOff(texts.firstOrNull())
            return
        }
        if (locked && !LockedUse.allows(command)) return unlockFirst()
        if (command in ENDS || command is LocalCommand.PlayVideo || command == LocalCommand.SkipAd || command == LocalCommand.Media(MediaKey.Play)) endAfterReply = true
        // A number the recogniser isn't sure about ("3" or "13"?) is asked again, never guessed.
        if (command is LocalCommand.TapNumber && LocalRouter.unsureNumber(texts)) {
            Diag.i("local: number unclear, asking again")
            reply(LocalResult("Sorry, which number? Please say it again.", followUp = true))
            return
        }
        readyAudio(command)
        val result = runCatching { actions.run(command, heardFrom) }.getOrElse {
            Diag.w("local: ${command.javaClass.simpleName} failed (${it.javaClass.simpleName})")
            LocalResult("Sorry, that didn't work.")
        }
        if (result.handOff) {
            Diag.i("local: ${command.javaClass.simpleName} needs Gemini")
            handOff(texts.firstOrNull())
            return
        }
        Diag.i("local: ${command.javaClass.simpleName} done in ${SystemClock.elapsedRealtime() - heardAt} ms")
        record(command, result)
        val question = personal.after(command, ok = !result.reply.startsWith("Sorry") && command !in ENDS)
        reply(if (question == null) result else result.copy(reply = question)) // the question alone: short, then listen
    }

    private fun unlockFirst() {
        Diag.i("local: refused, phone locked")
        reply(LocalResult(LockedUse.UNLOCK_FIRST))
    }

    /** A briefing, part by part; each part's messages count as heard only once it was spoken to the end. */
    private fun speakBriefing(plan: app.shilex.android.notify.Briefer.Plan) {
        cancelPendingListen()
        main.removeCallbacks(expire)
        listener.close()
        afterSpeech = { NoisyGuard.release(context); listenAgain() }
        _phase.value = LocalPhase.Speaking
        VoiceService.start(context)
        NoisyGuard.watch(context) { voice.stop("headphones unplugged during briefing") } // headphones unplugged: pause, don't go on aloud
        val briefed = app.shilex.android.notify.Briefed.get(context)
        if (!voice.parts(plan.parts) { i -> plan.delivers.getOrNull(i)?.takeIf { it.isNotEmpty() }?.let(briefed::mark) }) finish()
    }

    private fun runSteps(commands: List<LocalCommand>) {
        Diag.i("local: ${commands.size} steps in one request")
        steps.run(commands, heardFrom, ::readyAudio, ::record, ::reply)
    }

    /**
     * Music commands talk to the player, so give its audio back first; "pause" keeps it paused.
     * "Cancel" resumes at the end of the turn, after the spoken "Okay" (resuming before it
     * made YouTube pause twice and stay paused).
     */
    private fun readyAudio(command: LocalCommand) = when {
        // The user chose to stop or leave the video: never press Play again for it.
        command == LocalCommand.Media(MediaKey.Pause) || command == LocalCommand.Home -> musicPause.release()
        command is LocalCommand.Media || command is LocalCommand.PlayVideo || command == LocalCommand.SkipAd -> musicPause.resume()
        else -> Unit
    }

    private fun record(command: LocalCommand, result: LocalResult) {
        UsageStats.commandDone(context, command.label, local = true, ok = !result.reply.startsWith("Sorry"), ms = SystemClock.elapsedRealtime() - heardFrom)
        habits()?.record(command, hourNow())
        ActivityLog.add(ActivityLog.Entry(command.label, result.reply.ifEmpty { "Done." }, local = true))
    }

    /** Speaks the reply, then listens for the next command ([listenAgain] decides if the window stays open). */
    private fun reply(result: LocalResult) {
        afterSpeech = ::listenAgain
        if (result.reply.isEmpty()) main.postDelayed({ afterSpeech() }, SETTLE_MS) else say(result.reply)
    }

    private fun handleScreenIntent(intent: ScreenVoiceIntent) {
        when (intent) {
            ScreenVoiceIntent.StopScreenAssist -> {
                LiveScreenAssistant.get(context).stop("voice command")
                endAfterReply = true
                reply(LocalResult("Screen understanding stopped."))
            }
            ScreenVoiceIntent.StartScreenAssist -> {
                LiveScreenAssistant.get(context).start(speakIntro = false)
                endAfterReply = true
                reply(LocalResult("Starting screen understanding."))
            }
            is ScreenVoiceIntent.DescribeScreen,
            is ScreenVoiceIntent.SummarizeScreen,
            is ScreenVoiceIntent.ExplainScreen,
            is ScreenVoiceIntent.AskScreen,
            -> {
                val provider = settings.activeProvider
                val key = KeyVault(context).read(provider).orEmpty()
                if (provider.requiresKey && key.isBlank()) {
                    reply(LocalResult("Add a ${provider.shortName} API key in Settings so I can analyze the screen."))
                    return
                }
                if (!Network.online(context)) {
                    reply(LocalResult(Network.OFFLINE_REPLY))
                    return
                }
                VoiceService.workingTone()
                cancelPendingListen()
                main.removeCallbacks(expire)
                listener.close()
                afterSpeech = {}
                active = false
                startedFromWake = false
                _phase.value = LocalPhase.Idle
                musicPause.release()
                LiveScreenAssistant.get(context).analyzeNow(
                    question = intent.promptQuestion,
                    speakResult = true,
                )
                VoiceService.stop(context)
            }
        }
    }

    private fun handOff(text: String?) {
        val provider = settings.activeProvider
        val model = settings.selectedModelFor(provider)
        val providerKey = KeyVault(context).read(provider).orEmpty()
        val hasGeminiKey = KeyVault(context).read(KeyVault.GEMINI_KEY) != null

        if (provider == AiProvider.GEMINI && !hasGeminiKey) {
            Diag.i("local: no Gemini key configured, staying local")
            return reply(LocalResult("Add a Gemini API key in Settings for questions like that."))
        }
        if (provider != AiProvider.GEMINI && provider.requiresKey && providerKey.isBlank()) {
            Diag.i("local: no ${provider.id} key configured, staying local")
            return reply(LocalResult("Add a ${provider.shortName} API key in Settings for questions like that."))
        }
        // No internet: say so now (instead of silence while cloud retries) and offer to turn on Wi-Fi.
        if (!Network.online(context)) {
            Diag.i("local: offline, cloud not tried")
            if (typedTurn || ControlService.instance == null) return reply(LocalResult(Network.OFFLINE_REPLY))
            wifiFor = text.orEmpty()
            return reply(LocalResult("There's no internet. Shall I turn on Wi-Fi?"))
        }
        VoiceService.workingTone()
        text?.let { habits()?.expect(it) }
        cancelPendingListen()
        main.removeCallbacks(expire)
        listener.close()
        afterSpeech = {}
        active = false
        _phase.value = LocalPhase.Idle
        musicPause.release()

        val useGeminiLive = provider == AiProvider.GEMINI &&
            AiModelCatalog.detectCapabilities(provider, settings.manualLiveModel ?: Settings.DEFAULT_MODEL).voiceInteraction &&
            !typedTurn

        if (useGeminiLive) {
            VoiceSession.get(context).start(firstText = text, fromWake = startedFromWake && !typedTurn)
        } else {
            val query = text?.trim().orEmpty()
            if (query.isEmpty()) {
                VoiceSession.get(context).start(firstText = null, fromWake = startedFromWake && !typedTurn)
                return
            }
            scope.launch {
                val replyText = AgentOrchestrator.get(context).runQuickChatTurn(query)
                ActivityLog.add(ActivityLog.Entry(query, replyText, local = false))
                speak(replyText)
            }
        }
    }

    private fun habits(): Habits? = if (settings.learning) Habits.get(context) else null

    private fun hourNow() = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)

    private fun finish() {
        cancelPendingListen()
        main.removeCallbacks(expire)
        listener.close()
        afterSpeech = {}
        active = false
        startedFromWake = false
        _phase.value = LocalPhase.Idle
        musicPause.resume()
        VoiceService.stop(context) // back to the wake listener
        main.postDelayed(::shutDownVoice, SHUTDOWN, VOICE_IDLE_MS)
    }

    private fun warmUpVoice() {
        main.removeCallbacksAndMessages(SHUTDOWN)
        voice.warmUp()
    }

    private fun say(reply: String) {
        cancelPendingListen()
        main.removeCallbacks(expire)
        listener.close()
        _phase.value = LocalPhase.Speaking
        VoiceService.start(context)
        if (!voice.reply(reply)) {
            Diag.w("local: no voice for the reply")
            finish()
        }
    }

    private fun shutDownVoice() {
        if (active || speaking) return
        if (!VoiceService.wakeWordWanted(context)) offline.release()
        voice.shutDown()
    }

    companion object {
        const val CONFIRMATION_PHRASE = "Yes, I'm listening."
        private const val MIC_HANDOVER_MS = 350L
        private const val QUIET_WAIT_MS = 1_500L // focus loss, then our own Pause, then the fade-out
        private const val TONE_MS = 250L
        private const val SETTLE_MS = 700L // the screen changes after a tap before listening again
        private const val FOLLOW_UP_MS = ListenWindow.FOLLOW_UP_SECONDS * 1_000L
        /** Commands after which listening closes (back to "Rika", or off). */
        private val ENDS = setOf(LocalCommand.Stop, LocalCommand.StopListening, LocalCommand.TurnOff, LocalCommand.HandsFreeOff)
        private const val VOICE_IDLE_MS = 5 * 60_000L // keeps the speech model and voice loaded
        private val SHUTDOWN = Any()

        @Volatile private var instance: LocalTurn? = null

        fun get(context: Context): LocalTurn = instance ?: synchronized(this) {
            instance ?: LocalTurn(context.applicationContext).also { instance = it }
        }
    }
}
