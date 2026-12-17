package app.shilex.android.control

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Base64
import app.shilex.android.Diag
import app.shilex.android.ai.AiModelCatalog
import app.shilex.android.ai.AiProvider
import app.shilex.android.ai.AiProviderClient
import app.shilex.android.ai.ProviderReply
import app.shilex.android.data.LiveModels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.ByteArrayOutputStream

/**
 * Click-by-sight for screens with no readable controls (games, canvases, image buttons).
 * Draws an [AimGrid] on a screenshot, asks the configured vision AI which cell holds the
 * target, then repeats with a finer grid on the cells around it. The screenshot goes to
 * the model only for this request and is never stored or logged.
 */
class SightAim(
    private val http: OkHttpClient,
    private val apiKey: String,
    private val model: String = LiveModels.currentVision(),
    private val provider: AiProvider = AiProvider.GEMINI,
    private val customBaseUrl: String = AiProvider.CUSTOM.defaultBaseUrl,
) {
    sealed interface Outcome {
        data class Found(val x: Float, val y: Float, val sees: String) : Outcome
        data object NotFound : Outcome
        data class Failed(val message: String) : Outcome
    }

    suspend fun locate(shot: Bitmap, target: String): Outcome = withContext(Dispatchers.IO) {
        val targetModel = model.removePrefix("models/").ifBlank { AiModelCatalog.defaultModelFor(provider) }
        val caps = AiModelCatalog.detectCapabilities(provider, targetModel)
        if (!caps.imageUnderstanding) {
            return@withContext Outcome.Failed("Selected model ($targetModel) does not support image analysis for tap-by-sight.")
        }
        val coarse = AimGrid.coarse(shot.width.toFloat(), shot.height.toFloat())
        val first = ask(shot, coarse, target, fine = false, targetModel = targetModel) ?: return@withContext Outcome.Failed(FAILED)
        val cell = first.cell?.let(coarse::cell) ?: return@withContext Outcome.NotFound
        Diag.i("sight: coarse ${first.cell}")
        val fine = AimGrid.fine(coarse.around(first.cell)!!)
        val second = ask(shot, fine, target, fine = true, targetModel = targetModel)
        val exact = second?.cell?.let(fine::cell)
        Diag.i("sight: fine ${second?.cell ?: "-"}")
        val final = exact ?: cell
        Outcome.Found(final.centerX, final.centerY, (if (exact != null) second.sees else "").ifEmpty { first.sees })
    }

    private suspend fun ask(
        shot: Bitmap,
        grid: AimGrid,
        target: String,
        fine: Boolean,
        targetModel: String,
    ): AimAnswer? {
        val annotated = draw(shot, grid)
        val imageBytes = try {
            jpeg(annotated)
        } finally {
            annotated.recycle()
        }
        val image = Base64.encodeToString(imageBytes, Base64.NO_WRAP)
        return when (
            val reply = AiProviderClient(http).generate(
                provider = provider,
                apiKey = apiKey,
                model = targetModel,
                systemPrompt = "",
                userPrompt = AimReply.prompt(target, grid, fine),
                imageJpegBase64 = image,
                customBaseUrl = customBaseUrl,
                expectJson = true,
            )
        ) {
            is ProviderReply.Ok -> AimReply.parse(reply.text)
            is ProviderReply.Error -> {
                Diag.w("sight[${provider.id}]: ${reply.code}")
                null
            }
        }
    }

    /** The grid's area cut from [shot], scaled to at most [MAX_SIDE] pixels, with lines and labels. */
    private fun draw(shot: Bitmap, grid: AimGrid): Bitmap {
        val a = grid.area
        val crop = Bitmap.createBitmap(shot, a.left.toInt(), a.top.toInt(), a.width.toInt(), a.height.toInt())
        val scale = minOf(1f, MAX_SIDE / maxOf(a.width, a.height))
        val scaled = Bitmap.createScaledBitmap(crop, (a.width * scale).toInt().coerceAtLeast(1), (a.height * scale).toInt().coerceAtLeast(1), true)
        if (crop !== scaled) crop.recycle()
        val out = scaled.copy(Bitmap.Config.ARGB_8888, true)
        if (out !== scaled) scaled.recycle()
        val canvas = Canvas(out)
        val line = Paint().apply { color = Color.MAGENTA; strokeWidth = 2f; alpha = 200 }
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = LABEL_PX; isFakeBoldText = true }
        val tag = Paint().apply { color = Color.MAGENTA; alpha = 210 }
        for ((label, box) in grid.cells()) {
            val x = (box.left - a.left) * scale
            val y = (box.top - a.top) * scale
            canvas.drawRect(x, y, x + box.width * scale, y + box.height * scale, line.apply { style = Paint.Style.STROKE })
            canvas.drawRect(x, y, x + text.measureText(label) + 6f, y + LABEL_PX + 4f, tag)
            canvas.drawText(label, x + 3f, y + LABEL_PX, text)
        }
        return out
    }

    private fun jpeg(bitmap: Bitmap): ByteArray =
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()

    private companion object {
        const val ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/models"
        const val DEFAULT_MODEL = "gemini-2.5-flash"
        const val MAX_SIDE = 1024f
        const val LABEL_PX = 22f
        const val FAILED = "Gemini couldn't look at the screen just now."
    }
}
