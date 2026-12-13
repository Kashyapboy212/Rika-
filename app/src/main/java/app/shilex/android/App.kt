package app.shilex.android

import android.app.Application
import app.shilex.android.orb.FloatingOrb

/**
 * Starts the diagnostic log file before any screen, service or receiver runs, and brings the
 * floating orb back whenever the process starts (after an update, a kill or a reboot, Android
 * restarts phone control and notification access, which starts the process).
 */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Diag.start(DiagFile(filesDir))
        app.shilex.android.audio.VoiceVolume.sync(this)
        FloatingOrb.sync(this)
        // Ads and billing (Play build) and statistics: failures here never stop anything else.
        runCatching { app.shilex.android.store.Store.start(this) }
        runCatching { app.shilex.android.data.UsageStats.applyConsent(this) }
    }
}
