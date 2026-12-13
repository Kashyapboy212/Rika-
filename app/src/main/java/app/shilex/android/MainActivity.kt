package app.shilex.android

import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import android.view.WindowManager
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import app.shilex.android.assistant.AssistantViewModel
import app.shilex.android.assistant.VoiceService
import app.shilex.android.assistant.VoiceSession
import app.shilex.android.orb.FloatingOrb
import app.shilex.android.ui.ShilexApp

class MainActivity : ComponentActivity() {
    private val assistant: AssistantViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ShilexApp(assistant) }
        if (savedInstanceState == null) listenIfAsked(intent)
        runCatching { app.shilex.android.store.Store.updateConsent(this) }
        watchForBreaks()
        // During a voice-control session this screen keeps the display on while it's visible
        // (in other apps the "RIKA AI active" chip does it); standby uses the normal timeout.
        lifecycleScope.launch {
            app.shilex.android.control.ControlSession.active.collect { on ->
                if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    /**
     * A conversation or command that ends while this screen is in front is a natural break for
     * a full-screen ad ([app.shilex.android.store.Ads.naturalBreak] decides; never hands-free).
     */
    private fun watchForBreaks() {
        val local = app.shilex.android.local.LocalTurn.get(this).phase
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                var busy = false
                combine(assistant.state, local) { s, l ->
                    s.phase == app.shilex.android.assistant.Phase.Off && l == app.shilex.android.local.LocalPhase.Idle
                }.distinctUntilChanged().collect { quiet ->
                    if (quiet && busy) {
                        delay(BREAK_DELAY_MS) // let the last words finish before anything covers the screen
                        runCatching {
                            app.shilex.android.store.Ads.naturalBreak(
                                this@MainActivity,
                                // Never during hands-free use or a voice-control session (an ad needs a tap to close).
                                handsFree = app.shilex.android.data.Settings(this@MainActivity).handsFree ||
                                    app.shilex.android.control.ControlSession.active.value,
                                adFree = app.shilex.android.store.Store.state.value.adFree,
                            )
                        }
                    }
                    busy = !quiet
                }
            }
        }
    }

    private companion object {
        const val BREAK_DELAY_MS = 1_200L
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        listenIfAsked(intent)
    }

    override fun onStart() {
        super.onStart()
        VoiceSession.get(this).screenVisible = true
        FloatingOrb.appVisible = true
        FloatingOrb.sync(this)
        // After a reboot or a kill, the wake-word listener comes back when the app is opened.
        if (VoiceService.wakeWordWanted(this)) VoiceService.start(this)
    }

    override fun onResume() {
        super.onResume()
        // Immediately begin background "Rika" wake listening once the microphone dialog is granted.
        if (VoiceService.wakeWordWanted(this)) VoiceService.start(this)
    }

    // Leaving the screen no longer stops listening or speech playback: VoiceService keeps both running.
    override fun onStop() {
        super.onStop()
        val session = VoiceSession.get(this)
        session.screenVisible = false
        FloatingOrb.appVisible = false
        FloatingOrb.sync(this)
        if (VoiceService.isAnySpeaking(this)) {
            Diag.i("ui: moved to background while speaking (sources=${app.shilex.android.local.SelfVoice.activeSnapshot()})")
        }
    }

    /**
     * Opened as the phone's digital assistant (long-press / corner swipe): start listening
     * straight away, as long as the mic is already allowed and a key is saved.
     */
    private fun listenIfAsked(intent: Intent?) {
        if (intent?.action != Intent.ACTION_ASSIST) return
        val micAllowed = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        Diag.i("session: opened as assistant (mic allowed=$micAllowed)")
        if (!micAllowed || !assistant.state.value.hasKey) return
        // Never listen on a locked phone: whoever holds it could use the assistant.
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (!keyguard.isKeyguardLocked) {
            assistant.start()
            return
        }
        Diag.i("session: phone locked, asking to unlock first")
        keyguard.requestDismissKeyguard(
            this,
            object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() = assistant.start()
            },
        )
    }
}
