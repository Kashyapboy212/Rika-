package app.shilex.android.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

sealed interface KeyCheckResult {
    data object Ok : KeyCheckResult
    data class Problem(val message: String) : KeyCheckResult
}

data class ApiConnectionReport(
    val connected: Boolean,
    val message: String,
    val liveModels: List<String> = emptyList(),
    val visionModels: List<String> = emptyList(),
    val latencyMs: Long = 0L,
)

/**
 * Asks Gemini which models this key can use, before the key is saved. This also picks the
 * newest live-voice and vision models for it ([LiveModels]).
 */
suspend fun checkGeminiKey(http: OkHttpClient, key: String): KeyCheckResult =
    withContext(Dispatchers.IO) {
        when (val listed = LiveModels.refresh(http, key)) {
            is LiveModels.Listed.Ok ->
                if (listed.models.isEmpty() && listed.visionModels.isEmpty()) {
                    KeyCheckResult.Problem("This key works, but no supported Gemini voice or vision models were returned.")
                } else {
                    KeyCheckResult.Ok
                }
            is LiveModels.Listed.Http -> KeyCheckResult.Problem(httpProblemMessage(listed.code))
            LiveModels.Listed.Offline -> KeyCheckResult.Problem("No connection to Gemini. Check the internet and try again.")
        }
    }

/** Tests the configured Gemini API key safely without logging credentials and returns model discovery counts. */
suspend fun testGeminiConnection(http: OkHttpClient, key: String): ApiConnectionReport =
    withContext(Dispatchers.IO) {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) {
            return@withContext ApiConnectionReport(false, "No API key saved yet. Add a Gemini key first.")
        }
        val started = System.currentTimeMillis()
        when (val listed = LiveModels.refresh(http, trimmed)) {
            is LiveModels.Listed.Ok -> {
                val latency = (System.currentTimeMillis() - started).coerceAtLeast(1L)
                val summary = "Connected (${latency} ms) · ${listed.models.size} voice, ${listed.visionModels.size} vision models"
                ApiConnectionReport(
                    connected = true,
                    message = summary,
                    liveModels = listed.models,
                    visionModels = listed.visionModels,
                    latencyMs = latency,
                )
            }
            is LiveModels.Listed.Http -> ApiConnectionReport(false, httpProblemMessage(listed.code))
            LiveModels.Listed.Offline -> ApiConnectionReport(false, "No connection to Gemini. Check internet access.")
        }
    }

private fun httpProblemMessage(code: Int): String = when (code) {
    429 -> "Gemini rate limit reached. Try again in a minute."
    in 400..403 -> "Gemini rejected this key. Check it and try again."
    else -> "Gemini didn't answer ($code). Try again."
}
