package app.shilex.android.wake

import android.content.Context
import android.os.SystemClock
import app.shilex.android.Diag
import app.shilex.android.local.OfflineSpeech
import org.json.JSONObject
import org.vosk.Recognizer

/**
 * Something that hears the wake phrase in 80 ms chunks of 16 kHz audio, on the phone only.
 * Two exist: openWakeWord ([OpenWakeEngine], debug builds with the non-commercial model) and a
 * Vosk grammar recogniser ([VoskWakeEngine], every build: Apache-2.0 model already in the APK).
 */
interface WakeEngine {
    val name: String

    fun reset()

    /** Feeds one chunk; true when the phrase ends in it. [music]: media is playing (log only). */
    fun heard(chunk: ShortArray, music: Boolean): Boolean

    /** A new or forgotten voice sample applies (openWakeWord only). */
    fun reload() = Unit

    /** False: feed every chunk (the engine finds speech itself); true: only when the room gets loud. */
    val gated: Boolean get() = true

    /** The sound stopped: decide on what was heard so far (true if it was the phrase). */
    fun flush(music: Boolean): Boolean = false

    companion object {
        /** True if some engine can run in this build. */
        fun available(context: Context): Boolean = WakeWordModel.available(context) || OfflineSpeech.get(context).available()

        /** The best engine this build has, or null. Loading can take a second; call off the main thread or accept it. */
        fun create(context: Context): WakeEngine? {
            if (WakeWordModel.available(context)) {
                runCatching { return OpenWakeEngine(context, WakeWordModel(context)) }
                    .onFailure { Diag.w("wake: openWakeWord failed to load (${it.javaClass.simpleName})") }
            }
            val offline = OfflineSpeech.get(context)
            if (!offline.available()) return null
            return runCatching { VoskWakeEngine(offline.model()) }
                .onFailure { Diag.w("wake: offline engine failed to load (${it.javaClass.simpleName})") }
                .getOrNull()
        }
    }
}

/** openWakeWord plus the user's own voice samples (see [VoiceProfile]). */
class OpenWakeEngine(private val context: Context, private val detector: WakeWordModel) : WakeEngine {
    override val name = "openWakeWord"
    @Volatile private var profile: VoiceProfile? = VoiceProfile.load(context)
    private var lastNearMiss = 0L

    override fun reset() = detector.reset()

    override fun reload() {
        profile = VoiceProfile.load(context)
    }

    override fun heard(chunk: ShortArray, music: Boolean): Boolean {
        val score = runCatching { detector.score(chunk) }.getOrDefault(0f)
        // The user's own samples rescue a weak model score when the phrase matches them.
        val voice = profile?.takeIf { score >= VOICE_GATE }?.let { it to it.similarity(detector.window()) }
        val matched = voice != null && voice.second >= voice.first.threshold
        val note = if (music) ", music" else ""
        if (score >= THRESHOLD || matched) {
            Diag.i("wake: heard (score %.2f, voice %s%s)".format(score, voice?.second?.let { "%.3f".format(it) } ?: "-", note))
            return true
        }
        val now = SystemClock.elapsedRealtime()
        if (score >= VOICE_GATE && now - lastNearMiss > 1_000) {
            lastNearMiss = now // numbers only, to tune thresholds for real voices
            Diag.i("wake: near miss (score %.2f%s)".format(score, note))
        }
        return false
    }

    private companion object {
        // openWakeWord's default is 0.5; real voices on the test phone scored 0.52-0.63 when heard.
        const val THRESHOLD = 0.4f
        const val VOICE_GATE = 0.1f
    }
}

/**
 * Vosk grammar recogniser restricted to phonetic variants of "Rika" or "[unk]". A grammar
 * recogniser is eager to fit sound to the phrase, so every wake hit is gated on word confidence
 * in [WakePhrase.confidence]; partial results only trigger final scoring, never the wake itself.
 */
class VoskWakeEngine(model: org.vosk.Model) : WakeEngine {
    override val name = "offline"
    // Vosk needs the quiet before and after the phrase to place it; gating it cut words in tests.
    override val gated = false
    private val recognizer = Recognizer(model, 16_000f, WakePhrase.grammar()).apply { setWords(true) }
    private var streak = 0
    private var lastNearMiss = 0L

    // No recognizer.reset(): it throws away the sound-level adaptation, and the first phrase
    // in the next ~6 s was missed in tests. Each utterance already ends with a final result.
    override fun reset() {
        streak = 0
    }

    override fun flush(music: Boolean): Boolean {
        streak = 0
        return judge(recognizer.finalResult, music)
    }

    override fun heard(chunk: ShortArray, music: Boolean): Boolean {
        val ended = recognizer.acceptWaveForm(chunk, chunk.size)
        if (ended) {
            streak = 0
            return judge(recognizer.result, music)
        }
        // Score once "Rika" holds steady in the partial hypothesis so both continuous requests
        // ("Rika, what time is it?") and calls over playing media trigger without waiting for long silence.
        val partial = runCatching { JSONObject(recognizer.partialResult).optString("partial") }.getOrDefault("")
        if (WakePhrase.inPartial(partial)) {
            streak++
        } else {
            if (streak > 0 && music) shortStreak(streak)
            streak = 0
        }
        val needed = if (music) MUSIC_STREAK else QUIET_STREAK
        if (streak < needed) return false
        streak = 0
        return judge(recognizer.finalResult, music)
    }

    /** Numbers only: how long the phrase stayed in the guess under media before it dropped out. */
    private fun shortStreak(length: Int) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastNearMiss < 1_000) return
        lastNearMiss = now
        Diag.i("wake: near miss (offline, partial held $length of $MUSIC_STREAK, music)")
    }

    private fun judge(json: String, music: Boolean): Boolean {
        // Under a video, bare "Rika" requires higher confidence; with an opener ("Hey Rika"), use the normal cut-off.
        val withOpener = WakePhrase.confidence(json, needOpener = true)
        val conf = when {
            withOpener != null -> withOpener
            music -> {
                val name = WakePhrase.confidence(json) ?: return false
                if (name < MUSIC_NAME_ONLY) return false.also { Diag.i("wake: name alone under media, conf %.2f, not enough".format(name)) }
                name
            }
            else -> WakePhrase.confidence(json) ?: return false
        }
        val note = if (music) ", music" else ""
        if (conf >= MIN_CONF) {
            Diag.i("wake: heard \"${WakePhrase.PHRASE}\" (offline, conf %.2f%s)".format(conf, note))
            return true
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastNearMiss > 1_000) {
            lastNearMiss = now // numbers only, to tune the cut-off on real voices
            Diag.i("wake: near miss (offline, conf %.2f%s)".format(conf, note))
        }
        return false
    }

    private companion object {
        const val MUSIC_NAME_ONLY = 0.68
        // 160 ms in quiet rooms for fast continuous activation; 240 ms under playing media.
        const val QUIET_STREAK = 2
        const val MUSIC_STREAK = 3
        const val MIN_CONF = 0.50
    }
}
