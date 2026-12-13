package app.shilex.android.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

sealed interface KeyCheckResult {
    data object Ok : KeyCheckResult
    data class Problem(val message: String) : KeyCheckResult
}

/**
 * Asks Gemini which models this key can use, before the key is saved. This also picks the
 * newest live-voice model for it ([LiveModels]).
 */
suspend fun checkGeminiKey(http: OkHttpClient, key: String): KeyCheckResult =
    withContext(Dispatchers.IO) {
        when (val listed = LiveModels.refresh(http, key)) {
            is LiveModels.Listed.Ok ->
                if (listed.models.isEmpty()) KeyCheckResult.Problem("This key works, but not for live voice.") else KeyCheckResult.Ok
            is LiveModels.Listed.Http -> when (listed.code) {
                429 -> KeyCheckResult.Problem("Gemini rate limit reached. Try again in a minute.")
                in 400..403 -> KeyCheckResult.Problem("Gemini rejected this key. Check it and try again.")
                else -> KeyCheckResult.Problem("Gemini didn't answer (${listed.code}). Try again.")
            }
            LiveModels.Listed.Offline -> KeyCheckResult.Problem("No connection to Gemini. Check the internet and try again.")
        }
    }
