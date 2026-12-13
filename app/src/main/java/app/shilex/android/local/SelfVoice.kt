package app.shilex.android.local

import android.os.SystemClock

/**
 * Tracks active RIKA AI speech sources ("live" Gemini audio and "tts" spoken replies) so one
 * source ending never clears speaking protection while the other is still outputting audio.
 */
object SelfVoice {
    const val SOURCE_LIVE = "live"
    const val SOURCE_TTS = "tts"
    private const val SOURCE_DEFAULT = "default"
    private const val TAIL_MS = 1_500L

    private val lock = Any()
    private val activeSources = mutableSetOf<String>()
    @Volatile private var endedAt = 0L

    fun started(source: String = SOURCE_DEFAULT): Boolean = synchronized(lock) {
        val wasEmpty = activeSources.isEmpty()
        activeSources.add(source)
        wasEmpty
    }

    fun ended(source: String = SOURCE_DEFAULT): Boolean = synchronized(lock) {
        activeSources.remove(source)
        if (activeSources.isEmpty()) {
            endedAt = SystemClock.elapsedRealtime()
            true
        } else {
            false
        }
    }

    fun isSourceSpeaking(source: String): Boolean = synchronized(lock) { source in activeSources }

    fun isSpeakingNow(): Boolean = synchronized(lock) { activeSources.isNotEmpty() }

    fun activeSnapshot(): String = synchronized(lock) {
        if (activeSources.isEmpty()) "none" else activeSources.sorted().joinToString(",")
    }

    fun recent(tailMs: Long = TAIL_MS): Boolean = isSpeakingNow() || SystemClock.elapsedRealtime() - endedAt < tailMs

    internal fun resetForTest() = synchronized(lock) {
        activeSources.clear()
        endedAt = 0L
    }
}
