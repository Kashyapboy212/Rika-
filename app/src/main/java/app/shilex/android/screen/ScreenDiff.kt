package app.shilex.android.screen

import android.graphics.Bitmap
import kotlin.math.abs

/** Compact 8x8 perceptual fingerprint for comparing consecutive screens without retaining full bitmaps. */
data class ScreenFingerprint(
    val cells: IntArray,
    val width: Int,
    val height: Int,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ScreenFingerprint) return false
        return width == other.width && height == other.height && cells.contentEquals(other.cells)
    }

    override fun hashCode(): Int {
        var result = cells.contentHashCode()
        result = 31 * result + width
        result = 31 * result + height
        return result
    }
}

/** Pure screen-difference utilities, unit-tested without an Android device. */
object ScreenDiff {
    private const val GRID = 8
    private const val MAX_CHANNEL_DIFF = 255f

    /** Builds an 8x8 luma fingerprint from sampled ARGB pixels. */
    fun fingerprint(pixels: IntArray, width: Int, height: Int): ScreenFingerprint {
        if (width <= 0 || height <= 0 || pixels.size < width * height) {
            return ScreenFingerprint(IntArray(GRID * GRID), width.coerceAtLeast(0), height.coerceAtLeast(0))
        }
        val cells = IntArray(GRID * GRID)
        for (gy in 0 until GRID) {
            val py = ((gy + 0.5f) * height / GRID).toInt().coerceIn(0, height - 1)
            for (gx in 0 until GRID) {
                val px = ((gx + 0.5f) * width / GRID).toInt().coerceIn(0, width - 1)
                val argb = pixels[py * width + px]
                val r = (argb ushr 16) and 0xFF
                val g = (argb ushr 8) and 0xFF
                val b = argb and 0xFF
                cells[gy * GRID + gx] = (r * 30 + g * 59 + b * 11) / 100
            }
        }
        return ScreenFingerprint(cells, width, height)
    }

    /** Builds a fingerprint directly from a software [Bitmap] by sampling an 8x8 grid cleanly. */
    fun fingerprint(bitmap: Bitmap): ScreenFingerprint {
        val w = bitmap.width.coerceAtLeast(1)
        val h = bitmap.height.coerceAtLeast(1)
        val cells = IntArray(GRID * GRID)
        for (gy in 0 until GRID) {
            val py = ((gy + 0.5f) * h / GRID).toInt().coerceIn(0, h - 1)
            for (gx in 0 until GRID) {
                val px = ((gx + 0.5f) * w / GRID).toInt().coerceIn(0, w - 1)
                val argb = bitmap.getPixel(px, py)
                val r = (argb ushr 16) and 0xFF
                val g = (argb ushr 8) and 0xFF
                val b = argb and 0xFF
                cells[gy * GRID + gx] = (r * 30 + g * 59 + b * 11) / 100
            }
        }
        return ScreenFingerprint(cells, w, h)
    }

    /** Normalized average luminance delta across the screen, in [0f, 1f]. */
    fun differenceRatio(previous: ScreenFingerprint?, current: ScreenFingerprint): Float {
        if (previous == null) return 1f
        if (previous.width != current.width || previous.height != current.height) return 1f
        val size = minOf(previous.cells.size, current.cells.size)
        if (size == 0) return 1f
        var diffSum = 0
        for (i in 0 until size) {
            diffSum += abs(previous.cells[i] - current.cells[i])
        }
        return (diffSum / (size * MAX_CHANNEL_DIFF)).coerceIn(0f, 1f)
    }

    fun changedSignificantly(
        previous: ScreenFingerprint?,
        current: ScreenFingerprint,
        threshold: Float = 0.045f,
    ): Boolean = differenceRatio(previous, current) >= threshold
}
