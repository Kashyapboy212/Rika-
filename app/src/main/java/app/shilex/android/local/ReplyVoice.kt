package app.shilex.android.local

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import app.shilex.android.Diag
import app.shilex.android.assistant.VoiceService
import app.shilex.android.audio.AndroidVoiceInfo
import app.shilex.android.audio.CloudTtsClient
import app.shilex.android.audio.MusicPause
import app.shilex.android.audio.SpeechPlaybackQueue
import app.shilex.android.audio.SpeechPlaybackQueue.Kind
import app.shilex.android.audio.SpeechPlaybackQueue.Step
import app.shilex.android.audio.SpeechPlaybackQueue.Utterance
import app.shilex.android.audio.SpeechTextProcessor
import app.shilex.android.audio.SpokenLanguage
import app.shilex.android.audio.VoiceConfig
import app.shilex.android.audio.VoiceSelector
import app.shilex.android.audio.VoiceVolume
import app.shilex.android.data.KeyVault
import app.shilex.android.data.Network
import app.shilex.android.data.Settings
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Process-scoped sequential speech output engine for RIKA AI's on-phone replies, briefings,
 * background notices, and Settings voice previews. Shares [focus] with [LocalTurn] so turn
 * listening, replies, and notices never fight over Android audio focus.
 */
class ReplyVoice(
    context: Context,
    private val main: Handler,
    private val focus: MusicPause,
    private val onReplyDone: () -> Unit,
) {
    private data class AppliedVoiceKey(
        val profileId: String,
        val language: SpokenLanguage,
        val fallback: Boolean,
        val online: Boolean,
        val rate: Float,
        val pitch: Float,
    )

    private val appContext = context.applicationContext
    private val settings = Settings(appContext)
    private val vault = KeyVault(appContext)
    private val queue = SpeechPlaybackQueue()
    private val cloud = CloudTtsClient()
    private val cloudWorker = Executors.newSingleThreadExecutor { Thread(it, "rika-cloud-tts") }

    private var tts: TextToSpeech? = null
    private var appliedVoiceKey: AppliedVoiceKey? = null
    private var initializing = false
    private var borrowedFocus = false
    private var markedSpeaking = false
    private var playingCloud = false
    private var duckFactor = 1.0f
    private var rebindsForUtterance = 0
    private var lastReboundUtteranceKey: String? = null

    private var activeReplySessionId: Long? = null
    private var activePartDone: ((Int) -> Unit)? = null
    private var activePreviewSessionId: Long? = null
    private var activePreviewConfig: VoiceConfig? = null
    private var activePreviewDone: (() -> Unit)? = null
    private var scheduledDispatch: Runnable? = null
    private var scheduledReplyDone: Runnable? = null

    private val initTimeout = Runnable {
        if (!ready && initializing) {
            initializing = false
            Diag.w("tts: initialization timed out (${queue.statusSummary()})")
            applyStep(if (hasUsableCloudTts()) queue.onEngineReady() else queue.onEngineUnavailable())
        }
    }

    init {
        focus.setFocusListener(object : MusicPause.FocusListener {
            override fun onDuckChanged(ducked: Boolean) {
                duckFactor = if (ducked) MusicPause.DUCK_VOLUME_FACTOR else 1.0f
                cloud.setDuckFactor(duckFactor)
                if (queue.isActive) {
                    Diag.i("tts: ${if (ducked) "ducked" else "restored"} output volume (${queue.statusSummary()})")
                }
            }

            override fun onTransientPause(reason: String) {
                if (!queue.isActive) return
                Diag.i("tts: pausing speech on temporary focus loss ($reason, cloud=$playingCloud, ${queue.statusSummary()})")
                if (playingCloud) {
                    cloud.pauseForFocus()
                } else {
                    clearScheduledDispatch()
                    applyStep(queue.onFocusPaused())
                }
            }

            override fun onFocusResume(reason: String) {
                if (!queue.isActive && !queue.isPausedForFocus) return
                Diag.i("tts: resuming speech after focus gain ($reason, cloud=$playingCloud, ${queue.statusSummary()})")
                if (playingCloud) {
                    cloud.resumeFromFocus()
                } else {
                    applyStep(queue.onFocusResumed())
                }
            }

            override fun onPermanentLoss(reason: String) {
                if (!queue.isActive) return
                Diag.w("tts: stopping speech after confirmed audio focus loss ($reason, ${queue.statusSummary()})")
                stop("audio focus lost: $reason")
            }
        })
    }

    @Volatile var ready = false
        private set

    /** True while any reply, briefing, notice, or preview is queued, paused for focus, or speaking. */
    val isSpeaking: Boolean get() = queue.isActive

    private fun hasUsableCloudTts(): Boolean {
        val cfg = if (queue.currentKind() == Kind.Preview) activePreviewConfig ?: settings.voiceConfig() else settings.voiceConfig()
        return cfg.useCloudTts && Network.online(appContext) && !vault.read(KeyVault.CLOUD_TTS_KEY).isNullOrBlank()
    }

    fun warmUp() {
        VoiceVolume.sync(appContext)
        if (tts != null || initializing) return
        initializing = true
        appliedVoiceKey = null
        main.removeCallbacks(initTimeout)
        main.postDelayed(initTimeout, INIT_TIMEOUT_MS)
        Diag.i("tts: initializing Android TextToSpeech")
        tts = TextToSpeech(appContext) { status ->
            main.post {
                initializing = false
                main.removeCallbacks(initTimeout)
                val engine = tts ?: return@post
                if (status != TextToSpeech.SUCCESS) {
                    ready = false
                    Diag.w("tts: init failed (status=$status, ${queue.statusSummary()})")
                    applyStep(if (hasUsableCloudTts()) queue.onEngineReady() else queue.onEngineUnavailable())
                    return@post
                }
                engine.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                engine.language = Locale("en", "IN")
                engine.setOnUtteranceProgressListener(progressListener)
                appliedVoiceKey = null
                ready = true
                Diag.i("tts: ready (${queue.statusSummary()})")
                applyStep(queue.onEngineReady())
            }
        }
    }

    /** Speaks a turn's reply to completion, queueing smoothly even if TTS is still warming up. */
    fun reply(text: String): Boolean = parts(listOf(text)) {}

    /**
     * Speaks [parts] sequentially as one unified turn reply. Each logical part index is reported
     * to [done] only once every chunk belonging to that part completes without error.
     */
    fun parts(parts: List<String>, done: (Int) -> Unit): Boolean {
        val chunks = SpeechTextProcessor.planParts(parts, preferredSetting = settings.replyLanguage)
        clearScheduledReplyDone()
        if (chunks.isEmpty()) {
            main.post(onReplyDone)
            return true
        }
        rebindsForUtterance = 0
        lastReboundUtteranceKey = null
        warmUp()
        // Turn replies share LocalTurn's focus lifetime; do not release it early when the reply finishes.
        borrowedFocus = false
        if (!focus.isHeld && !focus.isPausedByFocus) {
            focus.pause()
        }
        val (sessionId, step) = queue.start(Kind.Reply, chunks)
        activeReplySessionId = sessionId
        activePartDone = done
        Diag.i("tts: start reply session=$sessionId chunks=${chunks.size} parts=${parts.size} ready=$ready")
        updateSpeakingProtection(true)
        applyStep(step)
        return true
    }

    /** Queues a short spoken alert behind any active reply so ongoing speech is never truncated. */
    fun notice(text: String) {
        val chunks = SpeechTextProcessor.splitIntoChunks(text, preferredSetting = settings.replyLanguage)
        if (chunks.isEmpty()) return
        warmUp()
        val (sessionId, step) = queue.start(Kind.Notice, chunks)
        Diag.i("tts: queued notice session=$sessionId chunks=${chunks.size} (${queue.statusSummary()})")
        updateSpeakingProtection(true)
        applyStep(step)
    }

    /** Previews [config] using [sampleText] from Settings without disrupting an active voice turn. */
    fun preview(config: VoiceConfig, sampleText: String, onFinished: () -> Unit): Boolean {
        if (queue.currentKind() == Kind.Reply) {
            main.post(onFinished)
            return false
        }
        val chunks = SpeechTextProcessor.splitIntoChunks(sampleText, preferredSetting = settings.replyLanguage)
        if (chunks.isEmpty()) {
            main.post(onFinished)
            return false
        }
        rebindsForUtterance = 0
        lastReboundUtteranceKey = null
        warmUp()
        val (sessionId, step) = queue.start(Kind.Preview, chunks)
        activePreviewSessionId = sessionId
        activePreviewConfig = config
        activePreviewDone = onFinished
        Diag.i("tts: start preview session=$sessionId voice=${config.profile.id} chunks=${chunks.size}")
        updateSpeakingProtection(true)
        applyStep(step)
        return true
    }

    /** Stops only a running voice preview (leaving any active assistant reply untouched). */
    fun stopPreview() {
        if (queue.currentKind() != Kind.Preview) return
        stop("preview stopped")
    }

    /** Applies volume changes immediately if Cloud TTS is mid-utterance. */
    fun updateVolume(volume: Float) {
        VoiceVolume.update(volume)
        cloud.setVolume(volume)
    }

    /** Intentionally stops current speech immediately with a diagnostic [reason]. */
    fun stop(reason: String = "explicit") {
        if (queue.isActive || playingCloud) {
            Diag.i("tts: stop requested ($reason, ${queue.statusSummary()})")
        }
        clearScheduledDispatch()
        clearScheduledReplyDone()
        playingCloud = false
        rebindsForUtterance = 0
        lastReboundUtteranceKey = null
        val step = queue.cancelAll()
        if (!step.stopEngine) {
            cloud.stop()
            runCatching { tts?.stop() }
        }
        applyStep(step)
        updateSpeakingProtection(false)
        releaseBorrowedFocus(resumeOthers = true)
    }

    /** Shuts down TTS resources right away if idle, or automatically once active playback finishes. */
    fun shutDown() {
        if (queue.requestShutdown()) {
            Diag.i("tts: shutting down idle TextToSpeech")
            releaseNow()
        } else {
            Diag.i("tts: deferred shutdown until speech finishes (${queue.statusSummary()})")
        }
    }

    private fun releaseNow() {
        clearScheduledDispatch()
        main.removeCallbacks(initTimeout)
        initializing = false
        ready = false
        playingCloud = false
        appliedVoiceKey = null
        cloud.release()
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null
        updateSpeakingProtection(false)
        releaseBorrowedFocus(resumeOthers = true)
    }

    private fun rebindEngine(utteranceKey: String, reason: String): Boolean {
        if (lastReboundUtteranceKey == utteranceKey && rebindsForUtterance >= MAX_REBINDS_PER_CHUNK) {
            return false
        }
        lastReboundUtteranceKey = utteranceKey
        rebindsForUtterance++
        Diag.w("tts: rebinding TextToSpeech engine ($reason, attempt=$rebindsForUtterance, ${queue.statusSummary()})")
        clearScheduledDispatch()
        main.removeCallbacks(initTimeout)
        initializing = false
        ready = false
        appliedVoiceKey = null
        val step = queue.onEngineReconnecting()
        if (step.stopEngine) {
            runCatching { tts?.stop() }
        }
        runCatching { tts?.shutdown() }
        tts = null
        warmUp()
        return true
    }

    private fun applyStep(step: Step) {
        if (step.stopEngine) {
            clearScheduledDispatch()
            playingCloud = false
            cloud.stop()
            runCatching { tts?.stop() }
        }
        step.completedPart?.let { (sessionId, partIndex) ->
            if (sessionId == activeReplySessionId) {
                activePartDone?.invoke(partIndex)
            }
        }
        step.completed?.let { completion ->
            Diag.i(
                "tts: completed session=${completion.sessionId} kind=${completion.kind} " +
                    "ok=${completion.allSucceeded} interrupted=${completion.interrupted} hasNext=${step.next != null}",
            )
            when (completion.kind) {
                Kind.Reply -> if (completion.sessionId == activeReplySessionId) {
                    activeReplySessionId = null
                    activePartDone = null
                    if (step.next == null && !queue.isActive) {
                        updateSpeakingProtection(false)
                    }
                    // Brief acoustic drain grace on natural completion keeps the command mic from opening on the last syllable.
                    val delayMs = if (completion.interrupted) 0L else FINAL_DRAIN_MS
                    val callback = Runnable {
                        scheduledReplyDone = null
                        onReplyDone()
                    }
                    scheduledReplyDone = callback
                    if (delayMs > 0L) main.postDelayed(callback, delayMs) else main.post(callback)
                }
                Kind.Preview -> if (completion.sessionId == activePreviewSessionId) {
                    val done = activePreviewDone
                    activePreviewSessionId = null
                    activePreviewConfig = null
                    activePreviewDone = null
                    if (step.next == null && !queue.isActive) {
                        updateSpeakingProtection(false)
                        releaseBorrowedFocus(resumeOthers = true)
                    }
                    done?.let { main.post(it) }
                }
                Kind.Notice -> if (step.next == null && !queue.isActive) {
                    updateSpeakingProtection(false)
                    releaseBorrowedFocus(resumeOthers = true)
                }
            }
        }
        step.next?.let { scheduleUtterance(it) }
        if (step.shutdownNow) {
            releaseNow()
        }
    }

    private fun scheduleUtterance(utterance: Utterance) {
        clearScheduledDispatch()
        val task = Runnable {
            scheduledDispatch = null
            dispatchUtterance(utterance)
        }
        scheduledDispatch = task
        if (utterance.delayMs > 0L) {
            main.postDelayed(task, utterance.delayMs)
        } else {
            task.run()
        }
    }

    private fun dispatchUtterance(utterance: Utterance) {
        if (queue.currentSessionId() != utterance.sessionId || queue.isPausedForFocus) return
        val config = if (utterance.kind == Kind.Preview) activePreviewConfig ?: settings.voiceConfig() else settings.voiceConfig()
        if (utterance.kind != Kind.Reply) {
            if (!focus.isHeld && !focus.isPausedByFocus) {
                borrowedFocus = focus.pause()
            }
        } else if (!focus.isHeld && !focus.isPausedByFocus) {
            focus.pause()
        }
        updateSpeakingProtection(true)
        Diag.i(
            "tts: speak id=${utterance.id} kind=${utterance.kind} " +
                "chunk=${utterance.chunkIndex + 1}/${utterance.totalChunks} lang=${utterance.chunk.language} fallback=${utterance.useFallbackLocale}",
        )

        val cloudKey = if (config.useCloudTts && !utterance.useFallbackLocale && Network.online(appContext)) {
            vault.read(KeyVault.CLOUD_TTS_KEY)?.trim()?.takeIf { it.isNotEmpty() }
        } else {
            null
        }
        if (cloudKey != null) {
            playingCloud = true
            cloud.setDuckFactor(duckFactor)
            cloudWorker.execute {
                val result = cloud.speakBlocking(cloudKey, utterance.chunk, config)
                main.post {
                    playingCloud = false
                    when (result) {
                        CloudTtsClient.Result.Completed -> applyStep(queue.onDone(utterance.id))
                        CloudTtsClient.Result.Cancelled -> Unit
                        CloudTtsClient.Result.Failed -> {
                            Diag.w("tts: cloud chunk failed id=${utterance.id}, falling back to Android TTS")
                            speakWithAndroidTts(utterance, config)
                        }
                    }
                }
            }
            return
        }
        speakWithAndroidTts(utterance, config)
    }

    private fun speakWithAndroidTts(utterance: Utterance, config: VoiceConfig) {
        if (queue.currentSessionId() != utterance.sessionId || queue.isPausedForFocus) return
        val chunkKey = "${utterance.sessionId}:${utterance.chunkIndex}"
        val engine = tts?.takeIf { ready }
        if (engine == null) {
            if (!initializing && rebindEngine(chunkKey, "engine not ready")) return
            applyStep(queue.onError(utterance.id))
            return
        }
        configureAndroidVoice(engine, config, utterance.chunk.language, utterance.useFallbackLocale)
        val effectiveVolume = (config.clampedVolume * duckFactor).coerceIn(0.05f, 1.0f)
        val params = VoiceVolume.ttsParams(effectiveVolume)
        val status = runCatching {
            engine.speak(utterance.chunk.text, TextToSpeech.QUEUE_FLUSH, params, utterance.id)
        }.getOrElse { error ->
            Diag.w("tts: speak threw ${error.javaClass.simpleName} on id=${utterance.id}")
            TextToSpeech.ERROR
        }
        if (status != TextToSpeech.SUCCESS) {
            Diag.w("tts: speak returned $status on id=${utterance.id}")
            if (rebindEngine(chunkKey, "speak status=$status")) return
            applyStep(queue.onError(utterance.id))
        }
    }

    private fun configureAndroidVoice(
        engine: TextToSpeech,
        config: VoiceConfig,
        language: SpokenLanguage,
        useFallbackLocale: Boolean,
    ) {
        val online = Network.online(appContext)
        val rate = config.effectiveRate(language)
        val pitch = config.effectivePitch()
        val key = AppliedVoiceKey(config.profile.id, language, useFallbackLocale, online, rate, pitch)
        if (key == appliedVoiceKey) return

        engine.setSpeechRate(rate)
        engine.setPitch(pitch)
        val targetLocale = if (useFallbackLocale) Locale("en", "IN") else language.toLocale()
        if (!useFallbackLocale) {
            val installed: Set<Voice> = runCatching { engine.voices.orEmpty() }.getOrDefault(emptySet())
            val candidates = installed.mapNotNull { v ->
                val loc = v.locale ?: return@mapNotNull null
                AndroidVoiceInfo(
                    name = v.name,
                    language = loc.language,
                    country = loc.country,
                    quality = v.quality,
                    latency = v.latency,
                    networkRequired = v.isNetworkConnectionRequired,
                    features = v.features.orEmpty(),
                )
            }
            val bestName = VoiceSelector.selectBest(
                candidates = candidates,
                profile = config.profile,
                language = language,
                online = online,
            )
            val chosen = bestName?.let { name -> installed.firstOrNull { it.name == name } }
            if (chosen != null && runCatching { engine.setVoice(chosen) }.getOrDefault(TextToSpeech.ERROR) == TextToSpeech.SUCCESS) {
                appliedVoiceKey = key
                return
            }
        }
        val langResult = runCatching { engine.setLanguage(targetLocale) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            runCatching { engine.setLanguage(Locale("en", "IN")) }
        }
        appliedVoiceKey = key
    }

    private fun updateSpeakingProtection(speaking: Boolean) {
        if (speaking == markedSpeaking) return
        markedSpeaking = speaking
        VoiceService.setSpeaking(appContext, SelfVoice.SOURCE_TTS, speaking)
    }

    private fun releaseBorrowedFocus(resumeOthers: Boolean) {
        if (!borrowedFocus) return
        borrowedFocus = false
        if (resumeOthers) focus.resume() else focus.release()
    }

    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            main.post {
                if (queue.isActive) {
                    updateSpeakingProtection(true)
                    rebindsForUtterance = 0
                }
            }
        }

        override fun onDone(utteranceId: String?) {
            main.post { applyStep(queue.onDone(utteranceId)) }
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            main.post {
                Diag.w("tts: synthesis error code=$errorCode id=$utteranceId (${queue.statusSummary()})")
                val shouldRebind = errorCode == TextToSpeech.ERROR_SERVICE ||
                    errorCode == TextToSpeech.ERROR_NOT_INSTALLED_YET ||
                    errorCode == TextToSpeech.ERROR_OUTPUT
                if (shouldRebind && queue.isActive && !queue.isPausedForFocus && utteranceId != null) {
                    val current = queue.currentSessionId()
                    if (current != null && utteranceId.startsWith("$current:")) {
                        val chunkIdx = utteranceId.split(':').getOrNull(1)?.toIntOrNull() ?: 0
                        if (rebindEngine("$current:$chunkIdx", "onError code=$errorCode")) return@post
                    }
                }
                applyStep(queue.onError(utteranceId))
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) {
            main.post {
                Diag.w("tts: synthesis error id=$utteranceId (${queue.statusSummary()})")
                applyStep(queue.onError(utteranceId))
            }
        }

        override fun onStop(utteranceId: String?, interrupted: Boolean) {
            main.post {
                if (queue.isActive && !queue.isPausedForFocus) {
                    Diag.w("tts: unexpected engine onStop id=$utteranceId interrupted=$interrupted (${queue.statusSummary()})")
                }
                applyStep(queue.onStopped(utteranceId, interrupted))
            }
        }
    }

    private fun clearScheduledDispatch() {
        scheduledDispatch?.let(main::removeCallbacks)
        scheduledDispatch = null
    }

    private fun clearScheduledReplyDone() {
        scheduledReplyDone?.let(main::removeCallbacks)
        scheduledReplyDone = null
    }

    companion object {
        const val WARMUP_MS = 350L
        private const val INIT_TIMEOUT_MS = 4_500L
        private const val FINAL_DRAIN_MS = 220L
        private const val MAX_REBINDS_PER_CHUNK = 1
    }
}
