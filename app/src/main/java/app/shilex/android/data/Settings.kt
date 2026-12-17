package app.shilex.android.data

import android.content.Context
import android.content.SharedPreferences
import app.shilex.android.assistant.Languages

/** Plain preferences (no secrets). Defaults match the desktop app. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE).also { LiveModels.attach(context) }

    /** The newest live-voice model the key can use ([LiveModels]), unless one was set by hand. */
    var model: String
        get() = prefs.getString("model", null)?.takeIf { it.isNotBlank() && it != DEFAULT_MODEL } ?: LiveModels.current()
        set(value) = if (value.isBlank()) prefs.edit().remove("model").apply() else prefs.edit().putString("model", value).apply()

    /** The configured Vision AI model for screen understanding & tap-by-sight. Blank = Auto ([LiveModels.currentVision]). */
    var visionModel: String
        get() = prefs.getString("vision_model", null)?.takeIf { it.isNotBlank() } ?: LiveModels.currentVision()
        set(value) = if (value.isBlank()) prefs.edit().remove("vision_model").apply() else prefs.edit().putString("vision_model", value).apply()

    /** Explicit manual override for Live voice model (blank means Auto). */
    val manualLiveModel: String?
        get() = prefs.getString("model", null)?.takeIf { it.isNotBlank() && it != DEFAULT_MODEL }

    /** Explicit manual override for Vision model (blank means Auto). */
    val manualVisionModel: String?
        get() = prefs.getString("vision_model", null)?.takeIf { it.isNotBlank() }

    /** Optional auto-analyze on screen change while Live Screen Assistant is active. */
    var liveScreenWatchChanges: Boolean
        get() = prefs.getBoolean("live_screen_watch_changes", false)
        set(value) = prefs.edit().putBoolean("live_screen_watch_changes", value).apply()

    /** Minimum wait between diff-checked screen watch captures (battery/API optimization). */
    var continuousScreenIntervalMs: Long
        get() = prefs.getLong("screen_watch_interval_ms", 4_000L).coerceIn(2_500L, 15_000L)
        set(value) = prefs.edit().putLong("screen_watch_interval_ms", value.coerceIn(2_500L, 15_000L)).apply()

    /** Active default AI provider across Screen Understanding, Task Planner, and multi-provider AI actions. */
    var activeProvider: app.shilex.android.ai.AiProvider
        get() = app.shilex.android.ai.AiProvider.fromId(prefs.getString("active_provider", null))
        set(value) = prefs.edit().putString("active_provider", value.id).apply()

    /** Custom OpenAI-compatible API endpoint URL (used when activeProvider == CUSTOM). */
    var customApiBaseUrl: String
        get() = prefs.getString("custom_api_base_url", null)?.takeIf { it.isNotBlank() }
            ?: app.shilex.android.ai.AiProvider.CUSTOM.defaultBaseUrl
        set(value) = prefs.edit().putString("custom_api_base_url", value.trim().trimEnd('/')).apply()

    fun selectedModelFor(provider: app.shilex.android.ai.AiProvider): String = when (provider) {
        app.shilex.android.ai.AiProvider.GEMINI -> visionModel
        app.shilex.android.ai.AiProvider.OPENAI -> prefs.getString("openai_model", null)?.takeIf { it.isNotBlank() }
            ?: app.shilex.android.ai.AiModelCatalog.defaultModelFor(provider)
        app.shilex.android.ai.AiProvider.CLAUDE -> prefs.getString("claude_model", null)?.takeIf { it.isNotBlank() }
            ?: app.shilex.android.ai.AiModelCatalog.defaultModelFor(provider)
        app.shilex.android.ai.AiProvider.CUSTOM -> prefs.getString("custom_model", null)?.takeIf { it.isNotBlank() }
            ?: app.shilex.android.ai.AiModelCatalog.defaultModelFor(provider)
    }

    fun setSelectedModelFor(provider: app.shilex.android.ai.AiProvider, modelId: String) {
        when (provider) {
            app.shilex.android.ai.AiProvider.GEMINI -> visionModel = modelId
            app.shilex.android.ai.AiProvider.OPENAI -> prefs.edit().putString("openai_model", modelId.trim()).apply()
            app.shilex.android.ai.AiProvider.CLAUDE -> prefs.edit().putString("claude_model", modelId.trim()).apply()
            app.shilex.android.ai.AiProvider.CUSTOM -> prefs.edit().putString("custom_model", modelId.trim()).apply()
        }
    }

    fun discoveredModelsFor(provider: app.shilex.android.ai.AiProvider): List<String> =
        prefs.getString("discovered_models_${provider.id}", null)
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            .orEmpty()

    fun saveDiscoveredModelsFor(provider: app.shilex.android.ai.AiProvider, models: List<String>) {
        prefs.edit().putString("discovered_models_${provider.id}", models.distinct().joinToString(",")).apply()
    }

    var voice: String
        get() = prefs.getString("voice", voiceProfile.geminiVoice) ?: voiceProfile.geminiVoice
        set(value) = prefs.edit().putString("voice", value).apply()

    /** Selected natural voice style preset, synced across local TTS, Cloud TTS, and Gemini Live. */
    var voiceProfile: app.shilex.android.audio.RikaVoice
        get() {
            val savedId = prefs.getString("voice_profile", null)
            return app.shilex.android.audio.RikaVoice.fromId(savedId)
                ?: app.shilex.android.audio.RikaVoice.fromLegacyGeminiVoice(prefs.getString("voice", null))
        }
        set(value) = prefs.edit()
            .putString("voice_profile", value.id)
            .putString("voice", value.geminiVoice)
            .apply()

    /** Relative speech rate multiplier for RIKA AI responses. */
    var speechRate: Float
        get() = prefs.getFloat("speech_rate", app.shilex.android.audio.VoiceConfig.DEFAULT_RATE)
            .coerceIn(app.shilex.android.audio.VoiceConfig.MIN_RATE, app.shilex.android.audio.VoiceConfig.MAX_RATE)
        set(value) = prefs.edit()
            .putFloat("speech_rate", value.coerceIn(app.shilex.android.audio.VoiceConfig.MIN_RATE, app.shilex.android.audio.VoiceConfig.MAX_RATE))
            .apply()

    /** Relative voice pitch multiplier for RIKA AI responses. */
    var voicePitch: Float
        get() = prefs.getFloat("voice_pitch", app.shilex.android.audio.VoiceConfig.DEFAULT_PITCH)
            .coerceIn(app.shilex.android.audio.VoiceConfig.MIN_PITCH, app.shilex.android.audio.VoiceConfig.MAX_PITCH)
        set(value) = prefs.edit()
            .putFloat("voice_pitch", value.coerceIn(app.shilex.android.audio.VoiceConfig.MIN_PITCH, app.shilex.android.audio.VoiceConfig.MAX_PITCH))
            .apply()

    /** RIKA AI output volume share (0.1..1.0), kept separate from media volume. */
    var voiceVolume: Float
        get() = prefs.getFloat("voice_volume", app.shilex.android.audio.VoiceConfig.DEFAULT_VOLUME)
            .coerceIn(app.shilex.android.audio.VoiceConfig.MIN_VOLUME, app.shilex.android.audio.VoiceConfig.MAX_VOLUME)
        set(value) {
            val clamped = value.coerceIn(app.shilex.android.audio.VoiceConfig.MIN_VOLUME, app.shilex.android.audio.VoiceConfig.MAX_VOLUME)
            prefs.edit().putFloat("voice_volume", clamped).apply()
            app.shilex.android.audio.VoiceVolume.update(clamped)
        }

    /** Optional Google Cloud Text-to-Speech toggle (active only when an API key is saved in [KeyVault]). */
    var useCloudTts: Boolean
        get() = prefs.getBoolean("use_cloud_tts", false)
        set(value) = prefs.edit().putBoolean("use_cloud_tts", value).apply()

    fun voiceConfig(): app.shilex.android.audio.VoiceConfig = app.shilex.android.audio.VoiceConfig(
        profile = voiceProfile,
        speechRate = speechRate,
        pitch = voicePitch,
        volume = voiceVolume,
        useCloudTts = useCloudTts,
    )

    /** "auto", "hinglish" or a language code (assistant/Languages), as on desktop. Old values
     *  "english"/"hindi" read as "en"/"hi"; unknown ones as "auto". */
    var replyLanguage: String
        get() = Languages.normalize(prefs.getString("reply_language", Languages.AUTO))
        set(value) = prefs.edit().putString("reply_language", Languages.normalize(value)).apply()

    /** Mute the mic while the assistant speaks, unless headphones are in use. */
    var halfDuplex: Boolean
        get() = prefs.getBoolean("half_duplex", true)
        set(value) = prefs.edit().putBoolean("half_duplex", value).apply()

    /** Talk over a reply (voice barge-in). Off by default so speaker echo never cuts responses short. */
    var talkOver: Boolean
        get() = prefs.getBoolean("talk_over", false)
        set(value) = prefs.edit().putBoolean("talk_over", value).apply()

    /** Wave over the proximity sensor to cut a reply off (audio/WaveStop). */
    var waveToStop: Boolean
        get() = prefs.getBoolean("wave_to_stop", true)
        set(value) = prefs.edit().putBoolean("wave_to_stop", value).apply()

    /** Listen on the phone for the "Rika" wake word between sessions (requires RECORD_AUDIO). */
    var wakeWord: Boolean
        get() = prefs.getBoolean("wake_word", true)
        set(value) = prefs.edit().putBoolean("wake_word", value).apply()

    /**
     * Hands-free mode (opt-in): the wake word stays on in every app, phone navigation by voice
     * ("show numbers", "go back") runs on the phone, and listening comes back after each command.
     */
    var handsFree: Boolean
        get() = prefs.getBoolean("hands_free", false)
        set(value) = prefs.edit().putBoolean("hands_free", value).apply()

    /** Usage statistics: null = not asked yet (off), then the user's answer. Never content. */
    var analyticsConsent: Boolean?
        get() = if (prefs.contains("analytics_consent")) prefs.getBoolean("analytics_consent", false) else null
        set(value) = prefs.edit().apply { if (value == null) remove("analytics_consent") else putBoolean("analytics_consent", value) }.apply()

    /** After the wake word, simple commands run on the phone (no Gemini) when it can hear them. */
    var localCommands: Boolean
        get() = prefs.getBoolean("local_commands", true)
        set(value) = prefs.edit().putBoolean("local_commands", value).apply()

    /**
     * Let local commands use the phone's network speech service when it has no on-device one.
     * Off by default: that service sends the audio to its provider (usually Google).
     */
    var networkSpeech: Boolean
        get() = prefs.getBoolean("network_speech", false)
        set(value) = prefs.edit().putBoolean("network_speech", value).apply()

    /** Learn on the phone how this user uses RIKA AI (learn/Habits). */
    /** Opt-in spoken notification briefings ([app.shilex.android.notify.Briefer]). */
    var briefingOn: Boolean
        get() = prefs.getBoolean("briefing_on", false)
        set(value) = prefs.edit().putBoolean("briefing_on", value).apply()

    /** Apps the briefing may read (package names); empty until the user chooses. */
    var briefingApps: Set<String>
        get() = prefs.getStringSet("briefing_apps", emptySet()).orEmpty().toSet()
        set(value) = prefs.edit().putStringSet("briefing_apps", value).apply()

    /** Apps the briefing reads first. */
    var briefingPriority: Set<String>
        get() = prefs.getStringSet("briefing_priority", emptySet()).orEmpty().toSet()
        set(value) = prefs.edit().putStringSet("briefing_priority", value).apply()

    /** Opt-in "Learn my routines": count the user's own successful commands to offer routines. */
    var routinesLearning: Boolean
        get() = prefs.getBoolean("routines_learning", false)
        set(value) = prefs.edit().putBoolean("routines_learning", value).apply()

    /** Approved routines and taught phrases are used (they stay saved when off). */
    var routinesOn: Boolean
        get() = prefs.getBoolean("routines_on", true)
        set(value) = prefs.edit().putBoolean("routines_on", value).apply()

    /** Seconds RIKA AI waits for the next command after "Rika" (0 = until told to stop). */
    var listenSeconds: Int
        get() = prefs.getInt("listen_seconds", app.shilex.android.local.ListenWindow.DEFAULT_SECONDS)
        set(value) = prefs.edit().putInt("listen_seconds", value).apply()

    /** "Rika" works on a locked phone, for safe requests and confirmed calls ([LockedUse]). */
    var lockScreenUse: Boolean
        get() = prefs.getBoolean("lock_screen_use", true)
        set(value) = prefs.edit().putBoolean("lock_screen_use", value).apply()

    var learning: Boolean
        get() = prefs.getBoolean("learning", true)
        set(value) = prefs.edit().putBoolean("learning", value).apply()

    /** The first-run setup was finished (or skipped) once. */
    var onboarded: Boolean
        get() = prefs.getBoolean("onboarded", false)
        set(value) = prefs.edit().putBoolean("onboarded", value).apply()

    /** The floating orb over other apps (needs "Display over other apps"). */
    var floatingOrb: Boolean
        get() = prefs.getBoolean("floating_orb", false)
        set(value) = prefs.edit().putBoolean("floating_orb", value).apply()

    /** Where the user last left the floating orb, in screen pixels; -1 = not moved yet. */
    var orbX: Int
        get() = prefs.getInt("orb_x", -1)
        set(value) = prefs.edit().putInt("orb_x", value).apply()

    var orbY: Int
        get() = prefs.getInt("orb_y", -1)
        set(value) = prefs.edit().putInt("orb_y", value).apply()

    /** The last city asked about; weather questions without a city use it. */
    var homeCity: String
        get() = prefs.getString("home_city", "") ?: ""
        set(value) = prefs.edit().putString("home_city", value).apply()

    /** Calls [onChange] after any setting changes, from any screen or the notification. */
    fun watch(onChange: () -> Unit): SharedPreferences.OnSharedPreferenceChangeListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> onChange() }
            .also(prefs::registerOnSharedPreferenceChangeListener)

    fun unwatch(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.unregisterOnSharedPreferenceChangeListener(listener)

    val speechLanguages: List<String> = listOf("en-IN", "hi-IN")

    companion object {
        const val DEFAULT_MODEL = "gemini-3.1-flash-live-preview"
        const val DEFAULT_VISION_MODEL = "gemini-2.5-flash"
    }
}
