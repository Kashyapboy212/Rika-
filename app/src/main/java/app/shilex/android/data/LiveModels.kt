package app.shilex.android.data

import android.content.Context
import android.content.SharedPreferences
import app.shilex.android.Diag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException

/**
 * Picks the newest Gemini live-voice model the user's own key can use, so a new Google model
 * is used automatically, with no app update. Once a day the app asks Gemini which models the
 * key can see ([refresh]); [rank] puts the newest live model first. A model that fails before
 * it ever worked (not on the free tier, retired, not found) is skipped for 3 days and the next
 * one is tried; [Settings.DEFAULT_MODEL] is always the last fallback.
 */
object LiveModels {
    @Volatile private var prefs: SharedPreferences? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun attach(context: Context) {
        if (prefs == null) prefs = context.applicationContext.getSharedPreferences("live_models", Context.MODE_PRIVATE)
    }

    /** The newest live-voice model the key can use, newest first. */
    fun current(): String {
        val p = prefs ?: return Settings.DEFAULT_MODEL
        val now = System.currentTimeMillis()
        val ranked = liveModelsList()
        return (ranked + FALLBACKS).firstOrNull { p.getLong(BAD + it, 0) < now } ?: Settings.DEFAULT_MODEL
    }

    /** The newest multimodal Vision generateContent model the key can use. */
    fun currentVision(): String {
        val p = prefs ?: return Settings.DEFAULT_VISION_MODEL
        val now = System.currentTimeMillis()
        val ranked = visionModelsList()
        return (ranked + VISION_FALLBACKS).firstOrNull { p.getLong(BAD + it, 0) < now } ?: Settings.DEFAULT_VISION_MODEL
    }

    fun liveModelsList(): List<String> =
        prefs?.getString(KEY_RANKED, null)?.split(',')?.filter { it.isNotBlank() }.orEmpty()

    fun visionModelsList(): List<String> =
        prefs?.getString(KEY_VISION_RANKED, null)?.split(',')?.filter { it.isNotBlank() }.orEmpty()

    /** The session reached "setup complete" with [model]. */
    fun worked(model: String) {
        val p = prefs ?: return
        if (!p.getBoolean(GOOD + model, false)) Diag.i("model: $model works")
        p.edit().putBoolean(GOOD + model, true).remove(BAD + model).apply()
    }

    /**
     * The server closed the session before it was ready. A model that never worked is skipped
     * for a while; a model that worked before keeps its place (a rate limit or a bad minute).
     */
    fun failed(model: String) {
        val p = prefs ?: return
        if (p.getBoolean(GOOD + model, false) || model == FALLBACKS.last() || model == VISION_FALLBACKS.last()) return
        Diag.w("model: $model failed before it worked; trying the next one")
        p.edit().putLong(BAD + model, System.currentTimeMillis() + SKIP_MS).apply()
    }

    /** Re-reads the key's model list at most once a day, in the background. */
    fun refreshIfDue(http: OkHttpClient, key: String) {
        val p = prefs ?: return
        if (System.currentTimeMillis() - p.getLong(KEY_AT, 0) < DAY_MS) return
        p.edit().putLong(KEY_AT, System.currentTimeMillis()).apply()
        scope.launch { refresh(http, key) }
    }

    sealed interface Listed {
        data class Ok(
            val models: List<String>,
            val visionModels: List<String> = emptyList(),
        ) : Listed
        data class Http(val code: Int) : Listed
        data object Offline : Listed
    }

    /** Lists the key's models and saves the ranking for both live voice and vision. Also tells whether the key works at all. */
    fun refresh(http: OkHttpClient, key: String): Listed {
        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000")
            .header("x-goog-api-key", key)
            .build()
        val listed = try {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return Listed.Http(response.code)
                val body = response.body?.string().orEmpty()
                Listed.Ok(models = rank(body), visionModels = rankVision(body))
            }
        } catch (e: IOException) {
            return Listed.Offline
        }
        prefs?.edit()
            ?.putString(KEY_RANKED, listed.models.joinToString(","))
            ?.putString(KEY_VISION_RANKED, listed.visionModels.joinToString(","))
            ?.putLong(KEY_AT, System.currentTimeMillis())
            ?.apply()
        Diag.i("model: ${listed.models.size} live / ${listed.visionModels.size} vision models; using ${current()} & ${currentVision()}")
        return listed
    }

    /**
     * Live-voice models from a models.list reply, newest first. Pure, so it is unit-tested.
     * Skips speech-to-text-only, text-to-speech, image and slow "thinking" variants; at the same
     * version a stable model comes before a preview, and a plain name before a dated one.
     */
    fun rank(json: String): List<String> {
        val models = runCatching { JSONObject(json).optJSONArray("models") }.getOrNull() ?: return emptyList()
        return (0 until models.length()).mapNotNull { i ->
            val m = models.optJSONObject(i) ?: return@mapNotNull null
            val methods = m.optJSONArray("supportedGenerationMethods")
            val live = methods != null && (0 until methods.length()).any { methods.optString(it) == "bidiGenerateContent" }
            val name = m.optString("name").removePrefix("models/")
            name.takeIf { live && it.startsWith("gemini-") && SKIP.none { word -> word in it } }
        }.distinct().sortedWith(
            compareByDescending<String> { version(it) }
                .thenBy { if ("preview" in it || "exp" in it) 1 else 0 }
                .thenBy { if (DATED.containsMatchIn(it)) 1 else 0 }
                .thenBy { it.length },
        )
    }

    /**
     * Multimodal Vision models supporting generateContent for screen understanding.
     * Prefers fast Flash models first (stable before preview, plain before dated).
     */
    fun rankVision(json: String): List<String> {
        val models = runCatching { JSONObject(json).optJSONArray("models") }.getOrNull() ?: return emptyList()
        return (0 until models.length()).mapNotNull { i ->
            val m = models.optJSONObject(i) ?: return@mapNotNull null
            val methods = m.optJSONArray("supportedGenerationMethods")
            val canGenerate = methods != null && (0 until methods.length()).any { methods.optString(it) == "generateContent" }
            val name = m.optString("name").removePrefix("models/")
            name.takeIf {
                canGenerate &&
                    it.startsWith("gemini-") &&
                    "live" !in it &&
                    VISION_SKIP.none { word -> word in it }
            }
        }.distinct().sortedWith(
            compareByDescending<String> { if ("flash" in it) 1 else 0 }
                .thenByDescending { version(it) }
                .thenBy { if ("lite" in it) 1 else 0 }
                .thenBy { if ("preview" in it || "exp" in it) 1 else 0 }
                .thenBy { if (DATED.containsMatchIn(it)) 1 else 0 }
                .thenBy { it.length },
        )
    }

    /** "gemini-3.8-live" → 3008, "gemini-live-2.5-flash" → 2005; unknown → 0. */
    internal fun version(name: String): Int {
        val m = VERSION.find(name) ?: return 0
        return m.groupValues[1].toInt() * 1000 + (m.groupValues[2].toIntOrNull() ?: 0)
    }

    private val VERSION = Regex("-(\\d+)(?:\\.(\\d+))?(?=-|$)")
    private val DATED = Regex("-\\d{2}-\\d{4}$|-\\d{3,}$")
    private val SKIP = listOf("transcribe", "tts", "image", "thinking", "embedding", "robotics", "computer-use")
    private val VISION_SKIP = listOf("transcribe", "tts", "image", "embedding", "robotics", "veo", "imagen", "gemma")
    private val FALLBACKS = listOf(Settings.DEFAULT_MODEL)
    private val VISION_FALLBACKS = listOf(Settings.DEFAULT_VISION_MODEL, "gemini-2.0-flash")
    private const val KEY_RANKED = "ranked"
    private const val KEY_VISION_RANKED = "ranked_vision"
    private const val KEY_AT = "listed_at"
    private const val BAD = "bad:"
    private const val GOOD = "good:"
    private const val DAY_MS = 24 * 60 * 60 * 1000L
    private const val SKIP_MS = 3 * DAY_MS
}
