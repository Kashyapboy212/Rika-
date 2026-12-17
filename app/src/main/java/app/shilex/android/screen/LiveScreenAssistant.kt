package app.shilex.android.screen

import android.app.KeyguardManager
import android.content.Context
import app.shilex.android.Diag
import app.shilex.android.control.ControlRules
import app.shilex.android.control.ControlService
import app.shilex.android.control.ScreenText
import app.shilex.android.data.KeyVault
import app.shilex.android.data.Settings
import app.shilex.android.local.LocalTurn
import app.shilex.android.orb.FloatingScreenAssistant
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

enum class AssistStatus { Off, RequestingConsent, Ready, Capturing, Analyzing, Acting, Paused, Error }

data class ScreenAssistantState(
    val status: AssistStatus = AssistStatus.Off,
    val watchChanges: Boolean = false,
    val lastAnalysis: ScreenAnalysis? = null,
    val lastActionNote: String = "",
    val errorMessage: String? = null,
    val blockedApp: String? = null,
) {
    val isRunning: Boolean
        get() = status != AssistStatus.Off
}

/**
 * Pure state transition helper for [LiveScreenAssistant] so its lifecycle and pause/resume/stop
 * rules are directly unit-testable without an Android Context.
 */
object ScreenAssistantStateMachine {
    fun onConsentStart(state: ScreenAssistantState): ScreenAssistantState =
        state.copy(status = AssistStatus.RequestingConsent, errorMessage = null, blockedApp = null)

    fun onConsentGranted(state: ScreenAssistantState, watchChanges: Boolean): ScreenAssistantState =
        state.copy(status = AssistStatus.Ready, watchChanges = watchChanges, errorMessage = null)

    fun onConsentDenied(state: ScreenAssistantState, reason: String): ScreenAssistantState =
        state.copy(status = AssistStatus.Error, errorMessage = reason)

    fun onPause(state: ScreenAssistantState): ScreenAssistantState =
        if (state.status == AssistStatus.Off) state else state.copy(status = AssistStatus.Paused)

    fun onResume(state: ScreenAssistantState): ScreenAssistantState =
        if (state.status == AssistStatus.Paused) state.copy(status = AssistStatus.Ready, errorMessage = null) else state

    fun onStop(): ScreenAssistantState = ScreenAssistantState(status = AssistStatus.Off)
}

/**
 * Live Screen Assistant controller:
 * - Starts user-consented MediaProjection screen capture and displays the floating pause/stop bar.
 * - Analyzes the current screen on demand or when significant visual changes occur (debounced & diff-checked).
 * - Explains what is on screen, highlights UI elements, suggests next steps, and safely executes authorized
 *   single steps through Accessibility while verifying the outcome on the updated screen.
 */
class LiveScreenAssistant private constructor(private val app: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    private val _state = MutableStateFlow(ScreenAssistantState())
    val state: StateFlow<ScreenAssistantState> = _state.asStateFlow()

    @Volatile private var lastFingerprint: ScreenFingerprint? = null
    @Volatile private var lastAnalyzedAtMs = 0L
    private var analyzeJob: Job? = null
    private var watchJob: Job? = null

    fun start(speakIntro: Boolean = false) {
        val settings = Settings(app)
        val provider = settings.activeProvider
        val key = KeyVault(app).read(provider).orEmpty()
        if (provider.requiresKey && key.isBlank()) {
            _state.update {
                it.copy(
                    status = AssistStatus.Error,
                    errorMessage = "Add a ${provider.shortName} API key in Settings before starting Screen Understanding.",
                )
            }
            return
        }
        val watchOn = settings.liveScreenWatchChanges
        if (ScreenCaptureManager.isActive) {
            _state.update { ScreenAssistantStateMachine.onConsentGranted(it, watchOn) }
            FloatingScreenAssistant.sync(app, active = true)
            if (watchOn) startChangeWatcher()
            return
        }
        analyzeJob?.cancel()
        analyzeJob = scope.launch {
            _state.update { ScreenAssistantStateMachine.onConsentStart(it) }
            val granted = ScreenCaptureManager.ensureSession(app)
            if (!granted) {
                _state.update {
                    ScreenAssistantStateMachine.onConsentDenied(it, "Screen capture permission was not granted.")
                }
                return@launch
            }
            _state.update { ScreenAssistantStateMachine.onConsentGranted(it, Settings(app).liveScreenWatchChanges) }
            FloatingScreenAssistant.sync(app, active = true)
            if (speakIntro) {
                LocalTurn.get(app).speak("Screen Assistant is active. Tap Analyze anytime, or Stop whenever you like.")
            }
            if (Settings(app).liveScreenWatchChanges) {
                startChangeWatcher()
            } else {
                // Capture one initial screen check after brief settle if another app is shown.
                delay(450)
                val fg = ControlService.instance?.foregroundPackage().orEmpty()
                if (fg.isNotEmpty() && fg != app.packageName) {
                    analyzeNow(question = "", speakResult = false)
                }
            }
        }
    }

    fun pause() {
        analyzeJob?.cancel()
        watchJob?.cancel()
        _state.update { ScreenAssistantStateMachine.onPause(it) }
        FloatingScreenAssistant.sync(app, active = true)
        Diag.i("screen_assist: paused")
    }

    fun resume() {
        if (_state.value.status != AssistStatus.Paused) return
        _state.update { ScreenAssistantStateMachine.onResume(it) }
        FloatingScreenAssistant.sync(app, active = true)
        if (Settings(app).liveScreenWatchChanges) startChangeWatcher()
        Diag.i("screen_assist: resumed")
    }

    fun stop(reason: String = "stopped by user") {
        analyzeJob?.cancel()
        watchJob?.cancel()
        analyzeJob = null
        watchJob = null
        lastFingerprint = null
        lastAnalyzedAtMs = 0L
        ScreenCaptureManager.stop(reason, app)
        FloatingScreenAssistant.sync(app, active = false)
        _state.value = ScreenAssistantStateMachine.onStop()
        Diag.i("screen_assist: off ($reason)")
    }

    fun setWatchChanges(enabled: Boolean) {
        Settings(app).liveScreenWatchChanges = enabled
        _state.update { it.copy(watchChanges = enabled) }
        if (!enabled) {
            watchJob?.cancel()
            watchJob = null
        } else if (_state.value.status == AssistStatus.Ready) {
            startChangeWatcher()
        }
    }

    fun analyzeNow(question: String = "", goal: String = "", speakResult: Boolean = false) {
        val currentStatus = _state.value.status
        if (currentStatus == AssistStatus.Paused) return
        val settings = Settings(app)
        val provider = settings.activeProvider
        val model = settings.selectedModelFor(provider)
        val key = KeyVault(app).read(provider).orEmpty()
        if (provider.requiresKey && key.isBlank()) {
            _state.update {
                it.copy(
                    status = AssistStatus.Error,
                    errorMessage = "${provider.shortName} API key is missing. Open Settings to configure AI Model Manager.",
                )
            }
            return
        }
        analyzeJob?.cancel()
        analyzeJob = scope.launch {
            if (!ScreenCaptureManager.isActive && ControlService.instance == null) {
                _state.update { ScreenAssistantStateMachine.onConsentStart(it) }
                if (!ScreenCaptureManager.ensureSession(app)) {
                    _state.update {
                        ScreenAssistantStateMachine.onConsentDenied(it, "Approve screen capture or enable Accessibility to analyze your screen.")
                    }
                    return@launch
                }
            }
            _state.update { it.copy(status = AssistStatus.Capturing, errorMessage = null, blockedApp = null) }
            TaskTracker.analyzing("Capturing current screen…")
            val frame = ScreenCaptureManager.captureBitmap(app, allowAccessibilityFallback = true)
            val a11yContext = ControlService.instance?.snapshot()
                ?.takeUnless { it.blocked }
                ?.let { ScreenText.describe(it.appLabel, it.elements, it.more) }
                .orEmpty()
            when (frame) {
                is ScreenCaptureManager.CaptureFrame.Blocked -> {
                    _state.update {
                        it.copy(
                            status = AssistStatus.Ready,
                            blockedApp = frame.packageName,
                            errorMessage = "Protected app (${frame.packageName}) is hidden for privacy.",
                        )
                    }
                    TaskTracker.stop("Paused for protected app")
                }
                null -> {
                    if (a11yContext.isNotBlank()) {
                        _state.update { it.copy(status = AssistStatus.Analyzing) }
                        TaskTracker.analyzing("Analyzing screen via ${provider.shortName}…")
                        val vision = ScreenVision(http, key, model, provider, settings.customApiBaseUrl)
                        when (val out = vision.analyze(null, question, goal, a11yContext, _state.value.lastAnalysis, 1f)) {
                            is VisionOutcome.Success -> applyAnalysisSuccess(out.analysis, speakResult)
                            is VisionOutcome.Failed -> _state.update { it.copy(status = AssistStatus.Error, errorMessage = out.message) }
                        }
                    } else {
                        _state.update {
                            it.copy(
                                status = if (ScreenCaptureManager.isActive) AssistStatus.Ready else AssistStatus.Error,
                                errorMessage = "Could not capture the screen right now.",
                            )
                        }
                    }
                }
                is ScreenCaptureManager.CaptureFrame.Captured -> {
                    val bitmap = frame.bitmap
                    try {
                        _state.update { it.copy(status = AssistStatus.Analyzing) }
                        TaskTracker.analyzing("Analyzing screen with ${provider.shortName} ($model)…")
                        val fp = ScreenDiff.fingerprint(bitmap)
                        val diffRatio = ScreenDiff.differenceRatio(lastFingerprint, fp)
                        val vision = ScreenVision(http, key, model, provider, settings.customApiBaseUrl)
                        when (val out = vision.analyze(bitmap, question, goal, a11yContext, _state.value.lastAnalysis, diffRatio)) {
                            is VisionOutcome.Success -> {
                                lastFingerprint = fp
                                applyAnalysisSuccess(out.analysis, speakResult)
                            }
                            is VisionOutcome.Failed -> {
                                _state.update {
                                    it.copy(status = AssistStatus.Error, errorMessage = out.message)
                                }
                            }
                        }
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
        }
    }

    private fun applyAnalysisSuccess(analysis: ScreenAnalysis, speakResult: Boolean) {
        lastAnalyzedAtMs = System.currentTimeMillis()
        val nextStatus = if (_state.value.status == AssistStatus.Paused) AssistStatus.Paused else AssistStatus.Ready
        _state.update {
            it.copy(
                status = nextStatus,
                lastAnalysis = analysis,
                errorMessage = null,
                blockedApp = null,
            )
        }
        TaskTracker.verified(!analysis.unexpectedScreen, analysis.summary)
        if (speakResult) {
            val spoken = buildString {
                append(analysis.answer.ifBlank { analysis.summary })
                if (analysis.userGuidance.isNotBlank()) {
                    append(" ").append(analysis.userGuidance)
                }
            }
            LocalTurn.get(app).speak(spoken)
        }
    }

    /**
     * Executes the primary safe button identified by the latest screen analysis using Accessibility,
     * honoring ActionGate confirmation for risky actions and verifying the updated screen afterward.
     */
    fun performSuggestedStep() {
        val analysis = _state.value.lastAnalysis ?: run {
            analyzeNow(speakResult = true)
            return
        }
        val service = ControlService.instance ?: run {
            _state.update {
                it.copy(lastActionNote = "Enable Accessibility Service to let RIKA tap suggested controls.")
            }
            return
        }
        val fgPkg = service.foregroundPackage()
        if (fgPkg == app.packageName || ControlRules.blocked(fgPkg)) {
            _state.update { it.copy(lastActionNote = "Open the target app first; protected or RIKA screens are not auto-tapped.") }
            return
        }
        val targetCandidate = analysis.keyElements.firstOrNull { el ->
            el.label.isNotBlank() && el.role in setOf("button", "tab", "link", "switch") &&
                (analysis.suggestedNextStep.contains(el.label, ignoreCase = true) || analysis.userGuidance.contains(el.label, ignoreCase = true))
        } ?: analysis.keyElements.firstOrNull { it.role == "button" && it.label.isNotBlank() }

        if (targetCandidate == null) {
            _state.update { it.copy(lastActionNote = "No clear button identified yet. Try Analyze again.") }
            return
        }

        analyzeJob?.cancel()
        analyzeJob = scope.launch {
            _state.update { it.copy(status = AssistStatus.Acting, lastActionNote = "Checking \"${targetCandidate.label}\"…") }
            val snap = service.snapshot()
            val match = snap?.elements?.let { ScreenText.find(it, targetCandidate.label) }?.firstOrNull()
            val node = match?.let { service.node(it.number) }
            if (node == null) {
                _state.update {
                    it.copy(
                        status = AssistStatus.Ready,
                        lastActionNote = "Could not find \"${targetCandidate.label}\" in Accessibility tree.",
                    )
                }
                return@launch
            }
            val label = service.labelOf(node)
            val risk = ControlRules.clickRisk(label, node.viewIdResourceName.orEmpty())
            if (risk == ControlRules.Risk.Money) {
                _state.update {
                    it.copy(
                        status = AssistStatus.Ready,
                        lastActionNote = "Stopped before payment control \"$label\". Payments are always yours.",
                    )
                }
                return@launch
            }
            val approval = if (risk != ControlRules.Risk.Safe) {
                service.overlay.approve("Tap \"${ScreenText.shorten(label)}\"", service.approvalKey(node))
                    ?: run {
                        _state.update { it.copy(status = AssistStatus.Ready, lastActionNote = "Action cancelled.") }
                        return@launch
                    }
            } else null

            if (service.click(node, approval)) {
                _state.update { it.copy(lastActionNote = "Tapped \"$label\". Verifying…") }
                TaskTracker.verifying("Verifying \"$label\" result…")
                delay(900)
                analyzeNow(goal = "Verify result after tapping $label", speakResult = false)
            } else {
                _state.update { it.copy(status = AssistStatus.Ready, lastActionNote = "Tap on \"$label\" did not succeed.") }
            }
        }
    }

    private fun startChangeWatcher() {
        watchJob?.cancel()
        watchJob = scope.launch {
            while (isActive) {
                val intervalMs = Settings(app).continuousScreenIntervalMs
                delay(intervalMs)
                val st = _state.value.status
                if (st == AssistStatus.Paused || st == AssistStatus.Off || st == AssistStatus.Analyzing || st == AssistStatus.Capturing) continue
                if (!ScreenCaptureManager.isActive) break
                val keyguard = app.getSystemService(KeyguardManager::class.java)
                if (keyguard?.isKeyguardLocked == true) continue
                val fgPkg = ControlService.instance?.foregroundPackage().orEmpty()
                if (fgPkg == app.packageName || ControlRules.blocked(fgPkg)) continue
                val elapsed = System.currentTimeMillis() - lastAnalyzedAtMs
                if (elapsed < maxOf(intervalMs * 2L, WATCH_MIN_INTERVAL_MS)) continue

                val probe = ScreenCaptureManager.captureBitmap(app, maxSidePx = 360, allowAccessibilityFallback = false)
                if (probe is ScreenCaptureManager.CaptureFrame.Captured) {
                    val changed = try {
                        val fp = ScreenDiff.fingerprint(probe.bitmap)
                        ScreenDiff.changedSignificantly(lastFingerprint, fp)
                    } finally {
                        probe.bitmap.recycle()
                    }
                    if (changed) {
                        analyzeNow(speakResult = false)
                    }
                }
            }
        }
    }

    companion object {
        private const val WATCH_MIN_INTERVAL_MS = 8_000L

        @Volatile private var instance: LiveScreenAssistant? = null

        fun get(context: Context): LiveScreenAssistant = instance ?: synchronized(this) {
            instance ?: LiveScreenAssistant(context.applicationContext).also { instance = it }
        }
    }
}
