package app.shilex.android.data

import android.content.Context
import android.os.Bundle
import app.shilex.android.Diag
import com.google.firebase.analytics.FirebaseAnalytics

/**
 * Usage statistics through Google Analytics for Firebase, only after the user said yes
 * ([Settings.analyticsConsent]) and only when the build has a Firebase config. A small fixed
 * list of event names and values ([Allowlist]); never audio, words, transcripts, contacts,
 * messages, screen contents, labels, keys or purchase tokens. If Firebase is missing or fails,
 * nothing else changes.
 */
object UsageStats {
    /** Event names and the only values each parameter may take. Pure, so it is unit-tested. */
    object Allowlist {
        const val COMMAND_DONE = "command_done"
        const val TASK_DONE = "task_done"
        const val AD_FREE_VERIFIED = "ad_free_verified"
        const val HANDS_FREE = "hands_free_set"

        val COMMANDS = setOf(
            "Volume", "Mute", "Unmute", "Music: play", "Music: pause", "Music: next", "Music: previous", "Flashlight",
            "Battery", "Time", "Date", "Timer", "Alarm", "Open app", "Stop", "Back", "Home", "Scroll", "Show numbers",
            "Show grid", "Hide numbers", "Tap a number", "YouTube", "Skip ad", "Hands-free off", "Gemini request",
        )
        val DURATIONS = listOf(2_000L to "under_2s", 5_000L to "2_5s", 15_000L to "5_15s", 60_000L to "15_60s")

        /** Coarse bucket for how long a command took (never exact timings). */
        fun duration(ms: Long): String = DURATIONS.firstOrNull { ms < it.first }?.second ?: "over_60s"

        /** Labels outside the list (e.g. "Open WhatsApp") collapse to their category. */
        fun command(label: String): String = when {
            label in COMMANDS -> label
            label.startsWith("Open ") -> "Open app"
            label.startsWith("Music: ") -> "Music: play"
            else -> "Other"
        }

        /** Only these parameter names, with only allowlisted values, ever leave the phone. */
        fun clean(event: String, params: Map<String, String>): Map<String, String>? {
            val allowed = when (event) {
                COMMAND_DONE, TASK_DONE -> mapOf(
                    "command" to COMMANDS + "Other",
                    "engine" to setOf("local", "gemini"),
                    "result" to setOf("ok", "failed"),
                    "duration" to DURATIONS.map { it.second }.toSet() + "over_60s",
                )
                AD_FREE_VERIFIED -> mapOf("store" to setOf("play"))
                HANDS_FREE -> mapOf("on" to setOf("true", "false"))
                else -> return null
            }
            return params.filter { (k, v) -> allowed[k]?.contains(v) == true }
        }
    }

    /** A command finished; [ms] counts from when the user started speaking (task time, not screen time). */
    fun commandDone(context: Context, label: String, local: Boolean, ok: Boolean, ms: Long) = log(
        context,
        Allowlist.COMMAND_DONE,
        mapOf(
            "command" to Allowlist.command(label),
            "engine" to if (local) "local" else "gemini",
            "result" to if (ok) "ok" else "failed",
            "duration" to Allowlist.duration(ms),
        ),
    )

    /** A Gemini conversation ended; [reason] is the session's stop reason. */
    fun geminiDone(context: Context, reason: String, ms: Long) =
        commandDone(context, "Gemini request", local = false, ok = reason !in setOf("connection lost", "mic busy", "mic permission refused"), ms = ms)

    fun adFreeVerified(context: Context) = log(context, Allowlist.AD_FREE_VERIFIED, mapOf("store" to "play"))

    fun handsFree(context: Context, on: Boolean) = log(context, Allowlist.HANDS_FREE, mapOf("on" to on.toString()))

    /** Applies the user's answer to Firebase (collection and consent mode); safe to call any time. */
    fun applyConsent(context: Context) {
        val analytics = instance(context) ?: return
        val yes = Settings(context).analyticsConsent == true
        runCatching {
            analytics.setAnalyticsCollectionEnabled(yes)
            analytics.setConsent(
                mapOf(
                    FirebaseAnalytics.ConsentType.ANALYTICS_STORAGE to if (yes) FirebaseAnalytics.ConsentStatus.GRANTED else FirebaseAnalytics.ConsentStatus.DENIED,
                    // Ads never use these statistics.
                    FirebaseAnalytics.ConsentType.AD_STORAGE to FirebaseAnalytics.ConsentStatus.DENIED,
                    FirebaseAnalytics.ConsentType.AD_USER_DATA to FirebaseAnalytics.ConsentStatus.DENIED,
                    FirebaseAnalytics.ConsentType.AD_PERSONALIZATION to FirebaseAnalytics.ConsentStatus.DENIED,
                ),
            )
            if (!yes) analytics.resetAnalyticsData()
        }
    }

    private fun log(context: Context, event: String, params: Map<String, String>) {
        if (Settings(context).analyticsConsent != true) return
        val clean = Allowlist.clean(event, params) ?: return
        val analytics = instance(context) ?: return
        runCatching { analytics.logEvent(event, Bundle().apply { clean.forEach { (k, v) -> putString(k, v) } }) }
            .onFailure { Diag.w("stats: event failed (${it.javaClass.simpleName})") }
    }

    /** Null when this build has no Firebase config (google_app_id) or Firebase fails. */
    private fun instance(context: Context): FirebaseAnalytics? {
        if (context.resources.getIdentifier("google_app_id", "string", context.packageName) == 0) return null
        return runCatching { FirebaseAnalytics.getInstance(context) }.getOrNull()
    }
}
