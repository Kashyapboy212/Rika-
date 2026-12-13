package app.shilex.android.assistant

import android.app.Application
import android.os.PowerManager
import androidx.lifecycle.AndroidViewModel
import app.shilex.android.audio.RikaVoice
import app.shilex.android.audio.VoiceConfig
import app.shilex.android.audio.VoiceVolume
import app.shilex.android.data.KeyVault
import app.shilex.android.data.Settings
import app.shilex.android.learn.Habits
import app.shilex.android.local.ActivityLog
import app.shilex.android.local.LocalCommand
import app.shilex.android.local.LocalPhase
import app.shilex.android.local.LocalTurn
import app.shilex.android.task.Task
import app.shilex.android.task.TaskTracker
import app.shilex.android.wake.VoiceProfile
import app.shilex.android.wake.VoiceSetup
import app.shilex.android.wake.WakeWordModel
import app.shilex.android.wake.WakeEngine
import app.shilex.android.data.UsageStats
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.asStateFlow

/** The screen's handle on the voice session, which outlives the screen. */
class AssistantViewModel(app: Application) : AndroidViewModel(app) {
    private val session = VoiceSession.get(app)

    val state: StateFlow<UiState> = session.state
    val level: StateFlow<Float> = session.level
    val task: StateFlow<Task?> = TaskTracker.current
    private val settings = Settings(app)
    private val local = LocalTurn.get(app)

    val localPhase: StateFlow<LocalPhase> = local.phase

    private val vault = KeyVault(app)

    private val _voiceConfig = MutableStateFlow(settings.voiceConfig().also { VoiceVolume.update(it.clampedVolume) })
    val voiceConfig: StateFlow<VoiceConfig> = _voiceConfig.asStateFlow()

    private val _previewingVoiceId = MutableStateFlow<String?>(null)
    val previewingVoiceId: StateFlow<String?> = _previewingVoiceId.asStateFlow()

    private val _hasCloudTtsKey = MutableStateFlow(!vault.read(KeyVault.CLOUD_TTS_KEY).isNullOrBlank())
    val hasCloudTtsKey: StateFlow<Boolean> = _hasCloudTtsKey.asStateFlow()

    private val _cloudTtsStatus = MutableStateFlow<String?>(null)
    val cloudTtsStatus: StateFlow<String?> = _cloudTtsStatus.asStateFlow()

    private val _wakeWord = MutableStateFlow(settings.wakeWord || settings.handsFree)

    /** The wake-word setting, live (Settings screen or the notification's Turn off). */
    val wakeWord: StateFlow<Boolean> = _wakeWord.asStateFlow()
    // Android holds preference listeners weakly, so keep this one referenced.
    private val watcher = settings.watch {
        _wakeWord.value = settings.wakeWord || settings.handsFree
        _voiceConfig.value = settings.voiceConfig()
    }

    override fun onCleared() {
        settings.unwatch(watcher)
        local.stopPreview()
    }

    fun selectVoice(profile: RikaVoice) {
        settings.voiceProfile = profile
        _voiceConfig.value = settings.voiceConfig()
        session.applyVoiceSettings()
    }

    fun setSpeechRate(rate: Float) {
        settings.speechRate = rate
        _voiceConfig.value = settings.voiceConfig()
        session.applyVoiceSettings()
    }

    fun setVoicePitch(pitch: Float) {
        settings.voicePitch = pitch
        _voiceConfig.value = settings.voiceConfig()
        session.applyVoiceSettings()
    }

    fun setVoiceVolume(volume: Float) {
        settings.voiceVolume = volume
        val updated = settings.voiceConfig()
        _voiceConfig.value = updated
        local.updateVoiceVolume(updated.clampedVolume)
        session.applyVoiceSettings()
    }

    fun setUseCloudTts(enabled: Boolean) {
        settings.useCloudTts = enabled && _hasCloudTtsKey.value
        _voiceConfig.value = settings.voiceConfig()
    }

    fun previewVoice(profile: RikaVoice) {
        if (_previewingVoiceId.value == profile.id) {
            stopVoicePreview()
            return
        }
        val config = _voiceConfig.value.copy(profile = profile)
        _previewingVoiceId.value = profile.id
        val started = local.previewVoice(config, config.previewSample(settings.replyLanguage)) {
            if (_previewingVoiceId.value == profile.id) {
                _previewingVoiceId.value = null
            }
        }
        if (!started) {
            _previewingVoiceId.value = null
        }
    }

    fun testCurrentVoice() = previewVoice(_voiceConfig.value.profile)

    fun stopVoicePreview() {
        _previewingVoiceId.value = null
        local.stopPreview()
    }

    fun resetVoiceDefaults() {
        settings.speechRate = VoiceConfig.DEFAULT_RATE
        settings.voicePitch = VoiceConfig.DEFAULT_PITCH
        settings.voiceVolume = VoiceConfig.DEFAULT_VOLUME
        val updated = settings.voiceConfig()
        _voiceConfig.value = updated
        local.updateVoiceVolume(updated.clampedVolume)
        session.applyVoiceSettings()
    }

    fun saveCloudTtsKey(rawKey: String) {
        val trimmed = rawKey.trim()
        if (trimmed.length < 10 || trimmed.any(Char::isWhitespace)) {
            _cloudTtsStatus.value = "Enter a valid API key with no spaces."
            return
        }
        vault.write(KeyVault.CLOUD_TTS_KEY, trimmed)
        _hasCloudTtsKey.value = true
        settings.useCloudTts = true
        _voiceConfig.value = settings.voiceConfig()
        _cloudTtsStatus.value = "Saved securely on this phone."
    }

    fun clearCloudTtsKey() {
        vault.remove(KeyVault.CLOUD_TTS_KEY)
        _hasCloudTtsKey.value = false
        settings.useCloudTts = false
        _voiceConfig.value = settings.voiceConfig()
        _cloudTtsStatus.value = "Cloud voice key removed."
    }
    val activity: StateFlow<List<ActivityLog.Entry>> = ActivityLog.entries

    /** Home's quick actions: run on the phone at once; returns the reply to show. */
    fun quick(command: LocalCommand): String = local.runNow(command)

    fun clearActivity() = ActivityLog.clear()

    private val habits get() = Habits.get(getApplication())

    var learning: Boolean
        get() = settings.learning
        set(value) { settings.learning = value }

    /** Home's quick actions: the user's most used phone commands, once there are some. */
    fun favourites(): List<LocalCommand> = if (settings.learning) habits.top(4) else emptyList()

    /** What has been learned, in plain words for Settings. */
    fun learnedSummary(): String {
        val summary = habits.summary(java.time.LocalTime.now().hour)
        val phrases = habits.learnedPhrases()
        return listOfNotNull(
            summary.ifEmpty { null },
            if (phrases > 0) "$phrases of your own phrases now run on the phone." else null,
        ).joinToString(" ").ifEmpty { "Nothing yet." }
    }

    fun forgetLearned() = habits.forget()

    /** Settings → "Add key": shows the key step again (the app works without a key, phone commands only). */
    var addingKey by androidx.compose.runtime.mutableStateOf(false)

    var onboarded: Boolean
        get() = settings.onboarded
        set(value) { settings.onboarded = value }

    var replyLanguage: String
        get() = settings.replyLanguage
        set(value) { settings.replyLanguage = value }

    var localCommands: Boolean
        get() = settings.localCommands
        set(value) { settings.localCommands = value }

    var talkOver: Boolean
        get() = settings.talkOver
        set(value) { settings.talkOver = value }

    var waveToStop: Boolean
        get() = settings.waveToStop
        set(value) { settings.waveToStop = value }

    var networkSpeech: Boolean
        get() = settings.networkSpeech
        set(value) { settings.networkSpeech = value }

    /** "on-device", "offline", "network" or null (Gemini hears everything). */
    val speechEngine: String? get() = local.recogniser()

    /** Samsung and others stop background apps unless they're exempt from battery saving. */
    val batteryExempt: Boolean
        get() = getApplication<Application>().getSystemService(PowerManager::class.java)
            .isIgnoringBatteryOptimizations(getApplication<Application>().packageName)

    suspend fun saveKey(key: String): String? = session.saveKey(key)

    fun forgetKey() = session.forgetKey()

    /** The mic button: Gemini with a key; without one, a phone-only command turn. */
    fun start() {
        if (!state.value.hasKey && local.start()) return
        session.start()
    }

    fun stop() {
        local.stop()
        session.stop("Stop button")
    }

    fun interrupt() {
        if (local.speaking) local.interrupt() else session.interrupt()
    }

    fun permissionAnswered(granted: Boolean) = session.permissionAnswered(granted)

    fun micUnavailable() = session.micUnavailable()

    /** Every build has a wake engine (offline Vosk); debug builds may also have openWakeWord. */
    val wakeWordAvailable: Boolean = WakeEngine.available(app)

    /** Voice samples tune openWakeWord only. */
    val voiceSamplesAvailable: Boolean = WakeWordModel.available(app)

    var handsFree: Boolean
        get() = settings.handsFree
        set(value) {
            settings.handsFree = value
            UsageStats.handsFree(getApplication(), value)
            VoiceService.start(getApplication())
        }

    var analyticsConsent: Boolean?
        get() = settings.analyticsConsent
        set(value) {
            settings.analyticsConsent = value
            UsageStats.applyConsent(getApplication())
        }

    val wakeWordOn: Boolean get() = Settings(getApplication()).wakeWord

    val voiceSaved: Boolean get() = VoiceProfile.exists(getApplication())

    /** Voice setup: one sample. Pauses the wake listener and any conversation meanwhile. */
    suspend fun recordVoiceSample(speakNow: () -> Unit): VoiceSetup.Sample {
        session.stop("voice setup")
        VoiceService.voiceSetup(true)
        delay(MIC_HANDOVER_MS) // let the other mic users close first
        return try {
            VoiceSetup.record(getApplication(), speakNow)
        } finally {
            VoiceService.voiceSetup(false)
        }
    }

    fun saveVoice(windows: List<FloatArray>) {
        VoiceProfile.save(getApplication(), VoiceProfile.create(windows))
        VoiceService.voiceSetup(false) // restarts the listener with the new profile
    }

    fun forgetVoice() {
        VoiceProfile.forget(getApplication())
        VoiceService.voiceSetup(false)
    }

    /** Call while the screen is visible: turning it on starts the listening service. */
    fun setWakeWord(on: Boolean) {
        Settings(getApplication()).wakeWord = on
        VoiceService.start(getApplication())
    }

    private companion object {
        const val MIC_HANDOVER_MS = 400L
    }
}
