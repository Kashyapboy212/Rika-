package app.shilex.android.assistant

import android.app.Application
import android.os.PowerManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.shilex.android.Diag
import app.shilex.android.agent.AgentActionType
import app.shilex.android.agent.AgentExecutionState
import app.shilex.android.agent.AgentOrchestrator
import app.shilex.android.ai.AiModelCatalog
import app.shilex.android.ai.AiModelInfo
import app.shilex.android.ai.AiProvider
import app.shilex.android.ai.AiProviderClient
import app.shilex.android.ai.KeyValidator
import app.shilex.android.audio.RikaVoice
import app.shilex.android.audio.VoiceConfig
import app.shilex.android.audio.VoiceVolume
import app.shilex.android.control.ControlService
import app.shilex.android.data.KeyVault
import app.shilex.android.data.LiveModels
import app.shilex.android.data.Settings
import app.shilex.android.data.testGeminiConnection
import app.shilex.android.learn.Habits
import app.shilex.android.local.ActivityLog
import app.shilex.android.local.LocalCommand
import app.shilex.android.local.LocalPhase
import app.shilex.android.local.LocalTurn
import app.shilex.android.screen.CaptureState
import app.shilex.android.screen.LiveScreenAssistant
import app.shilex.android.screen.ScreenAssistantState
import app.shilex.android.screen.ScreenCaptureManager
import app.shilex.android.task.Task
import app.shilex.android.task.TaskTracker
import app.shilex.android.tools.InstalledApp
import app.shilex.android.wake.VoiceProfile
import app.shilex.android.wake.VoiceSetup
import app.shilex.android.wake.WakeWordModel
import app.shilex.android.wake.WakeEngine
import app.shilex.android.data.UsageStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

sealed interface AiConnectionStatus {
    data object Untested : AiConnectionStatus
    data object Testing : AiConnectionStatus
    data class Connected(val summary: String) : AiConnectionStatus
    data class Error(val message: String) : AiConnectionStatus
}

data class ProviderUiState(
    val provider: AiProvider,
    val selectedModel: String,
    val models: List<AiModelInfo>,
    val hasKey: Boolean,
    val maskedKey: String,
    val customUrl: String,
    val status: AiConnectionStatus = AiConnectionStatus.Untested,
) {
    val selectedCapabilities: app.shilex.android.ai.ModelCapabilities
        get() = models.firstOrNull { it.id == selectedModel }?.capabilities
            ?: AiModelCatalog.detectCapabilities(provider, selectedModel)
}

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
    private val screenAssist = LiveScreenAssistant.get(app)
    private val agent = AgentOrchestrator.get(app)
    private val testHttp = OkHttpClient.Builder().connectTimeout(12, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    private val providerClient = AiProviderClient(testHttp)

    val screenAssistant: StateFlow<ScreenAssistantState> = screenAssist.state
    val captureState: StateFlow<CaptureState> = ScreenCaptureManager.state
    val agentState: StateFlow<AgentExecutionState> = agent.state
    val backgroundServiceRunning: StateFlow<Boolean> = VoiceService.serviceRunning

    private val _aiConnection = MutableStateFlow<AiConnectionStatus>(AiConnectionStatus.Untested)
    val aiConnection: StateFlow<AiConnectionStatus> = _aiConnection.asStateFlow()

    private val _liveModelChoice = MutableStateFlow(settings.manualLiveModel.orEmpty())
    val liveModelChoice: StateFlow<String> = _liveModelChoice.asStateFlow()

    private val _visionModelChoice = MutableStateFlow(settings.manualVisionModel.orEmpty())
    val visionModelChoice: StateFlow<String> = _visionModelChoice.asStateFlow()

    private val _effectiveLiveModel = MutableStateFlow(settings.model)
    val effectiveLiveModel: StateFlow<String> = _effectiveLiveModel.asStateFlow()

    private val _effectiveVisionModel = MutableStateFlow(settings.visionModel)
    val effectiveVisionModel: StateFlow<String> = _effectiveVisionModel.asStateFlow()

    private val _activeProvider = MutableStateFlow(settings.activeProvider)
    val activeProvider: StateFlow<AiProvider> = _activeProvider.asStateFlow()

    private val _continuousIntervalMs = MutableStateFlow(settings.continuousScreenIntervalMs)
    val continuousIntervalMs: StateFlow<Long> = _continuousIntervalMs.asStateFlow()

    private val _providerStates = MutableStateFlow(buildProviderMap())
    val providerStates: StateFlow<Map<AiProvider, ProviderUiState>> = _providerStates.asStateFlow()

    /** The wake-word setting, live (Settings screen or the notification's Turn off). */
    val wakeWord: StateFlow<Boolean> = _wakeWord.asStateFlow()
    // Android holds preference listeners weakly, so keep this one referenced.
    private val watcher = settings.watch {
        _wakeWord.value = settings.wakeWord || settings.handsFree
        _voiceConfig.value = settings.voiceConfig()
        _liveModelChoice.value = settings.manualLiveModel.orEmpty()
        _visionModelChoice.value = settings.manualVisionModel.orEmpty()
        _effectiveLiveModel.value = settings.model
        _effectiveVisionModel.value = settings.visionModel
        _activeProvider.value = settings.activeProvider
        _continuousIntervalMs.value = settings.continuousScreenIntervalMs
        refreshProviderMapPreservingStatus()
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

    suspend fun saveKey(key: String): String? = session.saveKey(key).also { problem ->
        if (problem == null) {
            _effectiveLiveModel.value = settings.model
            _effectiveVisionModel.value = settings.visionModel
            _aiConnection.value = AiConnectionStatus.Connected("Verified (${availableLiveModels().size} voice, ${availableVisionModels().size} vision models)")
        } else {
            _aiConnection.value = AiConnectionStatus.Error(problem)
        }
    }

    fun forgetKey() {
        _aiConnection.value = AiConnectionStatus.Untested
        session.forgetKey()
    }

    fun availableLiveModels(): List<String> =
        (LiveModels.liveModelsList() + listOf(Settings.DEFAULT_MODEL)).distinct()

    fun availableVisionModels(): List<String> =
        (LiveModels.visionModelsList() + listOf(Settings.DEFAULT_VISION_MODEL, "gemini-2.0-flash")).distinct()

    fun setLiveModel(modelOrAuto: String) {
        settings.model = modelOrAuto
        _liveModelChoice.value = settings.manualLiveModel.orEmpty()
        _effectiveLiveModel.value = settings.model
    }

    fun setVisionModel(modelOrAuto: String) {
        settings.visionModel = modelOrAuto
        _visionModelChoice.value = settings.manualVisionModel.orEmpty()
        _effectiveVisionModel.value = settings.visionModel
    }

    fun testAiConnection() {
        val key = vault.read(KeyVault.GEMINI_KEY).orEmpty()
        if (key.isBlank()) {
            _aiConnection.value = AiConnectionStatus.Error("No Gemini API key saved. Add your key first.")
            return
        }
        viewModelScope.launch {
            _aiConnection.value = AiConnectionStatus.Testing
            val report = testGeminiConnection(testHttp, key)
            _effectiveLiveModel.value = settings.model
            _effectiveVisionModel.value = settings.visionModel
            _aiConnection.value = if (report.connected) {
                AiConnectionStatus.Connected(report.message)
            } else {
                AiConnectionStatus.Error(report.message)
            }
        }
    }

    private fun buildProviderMap(previous: Map<AiProvider, ProviderUiState> = emptyMap()): Map<AiProvider, ProviderUiState> =
        AiProvider.entries.associateWith { provider ->
            val rawKey = vault.read(provider).orEmpty()
            val selected = settings.selectedModelFor(provider)
            val discoveredIds = settings.discoveredModelsFor(provider)
            val curated = AiModelCatalog.curatedModels(provider)
            val discoveredInfos = discoveredIds.map { id ->
                curated.firstOrNull { it.id == id } ?: AiModelCatalog.modelInfo(provider, id)
            }
            val models = (discoveredInfos + curated).distinctBy { it.id }.let { list ->
                if (list.any { it.id == selected }) list
                else list + AiModelCatalog.modelInfo(provider, selected)
            }
            ProviderUiState(
                provider = provider,
                selectedModel = selected,
                models = models,
                hasKey = rawKey.isNotBlank(),
                maskedKey = KeyValidator.mask(rawKey),
                customUrl = settings.customApiBaseUrl,
                status = previous[provider]?.status ?: AiConnectionStatus.Untested,
            )
        }

    private fun refreshProviderMapPreservingStatus() {
        _providerStates.update { current -> buildProviderMap(current) }
    }

    fun setActiveProvider(provider: AiProvider) {
        settings.activeProvider = provider
        _activeProvider.value = provider
        refreshProviderMapPreservingStatus()
    }

    fun selectProviderModel(provider: AiProvider, modelId: String) {
        settings.setSelectedModelFor(provider, modelId.trim())
        if (provider == AiProvider.GEMINI) {
            _visionModelChoice.value = settings.manualVisionModel.orEmpty()
            _effectiveVisionModel.value = settings.visionModel
        }
        refreshProviderMapPreservingStatus()
    }

    fun setCustomApiBaseUrl(url: String): String? {
        val check = KeyValidator.validateBaseUrl(url)
        if (!check.valid) return check.message
        settings.customApiBaseUrl = url.trim().trimEnd('/')
        refreshProviderMapPreservingStatus()
        return null
    }

    fun saveProviderKey(provider: AiProvider, rawKey: String, customUrl: String = settings.customApiBaseUrl): String? {
        val trimmed = rawKey.trim()
        val formatCheck = KeyValidator.validateApiKey(provider, trimmed)
        if (!formatCheck.valid) return formatCheck.message
        if (provider == AiProvider.CUSTOM) {
            val urlCheck = KeyValidator.validateBaseUrl(customUrl)
            if (!urlCheck.valid) return urlCheck.message
            settings.customApiBaseUrl = customUrl.trim().trimEnd('/')
        }
        if (provider == AiProvider.GEMINI) {
            // Sync with VoiceSession (Gemini Live + key check)
            vault.write(KeyVault.GEMINI_KEY, trimmed)
            viewModelScope.launch { session.saveKey(trimmed) }
        } else {
            if (trimmed.isEmpty()) vault.remove(provider) else vault.write(provider, trimmed)
        }
        refreshProviderMapPreservingStatus()
        testProviderConnection(provider, trimmed, customUrl)
        return null
    }

    fun removeProviderKey(provider: AiProvider) {
        if (provider == AiProvider.GEMINI) {
            forgetKey()
        } else {
            vault.remove(provider)
        }
        _providerStates.update { current ->
            val prev = current[provider] ?: return@update current
            current + (provider to prev.copy(hasKey = false, maskedKey = "Not configured", status = AiConnectionStatus.Untested))
        }
    }

    fun testProviderConnection(
        provider: AiProvider,
        pendingKey: String = "",
        pendingCustomUrl: String = settings.customApiBaseUrl,
    ) {
        val keyToTest = pendingKey.trim().ifEmpty { vault.read(provider).orEmpty() }
        val urlToTest = if (provider == AiProvider.CUSTOM) pendingCustomUrl.trim() else provider.defaultBaseUrl
        viewModelScope.launch {
            _providerStates.update { map ->
                val cur = map[provider] ?: return@update map
                map + (provider to cur.copy(status = AiConnectionStatus.Testing))
            }
            val result = providerClient.testConnection(
                provider = provider,
                apiKey = keyToTest,
                customBaseUrl = urlToTest,
                testModelId = settings.selectedModelFor(provider),
            )
            if (result.connected && result.discoveredModels.isNotEmpty()) {
                settings.saveDiscoveredModelsFor(provider, result.discoveredModels.map { it.id })
            }
            refreshProviderMapPreservingStatus()
            _providerStates.update { map ->
                val cur = map[provider] ?: return@update map
                map + (
                    provider to cur.copy(
                        status = if (result.connected) {
                            AiConnectionStatus.Connected(result.message)
                        } else {
                            AiConnectionStatus.Error(result.message)
                        },
                    )
                )
            }
            if (provider == AiProvider.GEMINI) {
                _aiConnection.value = if (result.connected) {
                    AiConnectionStatus.Connected(result.message)
                } else {
                    AiConnectionStatus.Error(result.message)
                }
            }
        }
    }

    fun startScreenAssistant(speakIntro: Boolean = false) = screenAssist.start(speakIntro)
    fun pauseScreenAssistant() = screenAssist.pause()
    fun resumeScreenAssistant() = screenAssist.resume()
    fun stopScreenAssistant() = screenAssist.stop("user stopped")
    fun analyzeCurrentScreen(question: String = "", speakResult: Boolean = false) =
        screenAssist.analyzeNow(question = question, speakResult = speakResult)
    fun performSuggestedScreenStep() = screenAssist.performSuggestedStep()
    fun setScreenWatchChanges(enabled: Boolean) = screenAssist.setWatchChanges(enabled)

    fun setContinuousScreenIntervalMs(ms: Long) {
        settings.continuousScreenIntervalMs = ms
        _continuousIntervalMs.value = settings.continuousScreenIntervalMs
    }

    fun executeAgentTask(goal: String) = agent.executeGoal(goal, speakAnswer = true)
    fun approveAgentAction(allow: Boolean) = agent.confirmPending(allow)
    fun performDirectPhoneControl(action: AgentActionType, target: String = "", text: String = "") =
        agent.performDirectAction(action, target, text)
    fun refreshForegroundApp() = agent.refreshForegroundAppInfo()
    suspend fun loadInstalledApps(): List<InstalledApp> = withContext(Dispatchers.IO) { agent.listInstalledApps() }

    fun startBackgroundService() = VoiceService.userStart(getApplication())
    fun stopBackgroundService() = VoiceService.userStop(getApplication())

    /** Emergency Stop: halts active voice sessions, agent workflow, Accessibility automation, and Screen Assistant immediately. */
    fun stopAllTasks(reason: String = "Emergency Stop activated") {
        Diag.i("agent: emergency stop ($reason)")
        ControlService.instance?.overlay?.apply {
            stopped = true
            cancelPending()
            hideAll()
        }
        agent.stopAll(reason)
        screenAssist.stop(reason)
        local.stop(reason)
        session.stop(reason)
        TaskTracker.stop(reason)
    }

    /** The mic button: uses local/configured active provider unless Gemini Live session should open. */
    fun start() {
        val useLocalOrMultiProvider = settings.activeProvider != AiProvider.GEMINI || !state.value.hasKey
        if (useLocalOrMultiProvider && local.start()) return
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
