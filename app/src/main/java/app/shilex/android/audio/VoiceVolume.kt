package app.shilex.android.audio

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import app.shilex.android.data.Settings
import kotlin.math.roundToInt

/**
 * RIKA AI's output volume as a share of the device's audio volume (applied across Gemini's voice,
 * on-phone replies, previews, and read-out alerts without changing music or video volume).
 */
object VoiceVolume {
    const val LEVEL = VoiceConfig.DEFAULT_VOLUME

    @Volatile
    var current: Float = VoiceConfig.DEFAULT_VOLUME
        private set

    fun sync(context: Context): Float = update(Settings(context).voiceVolume)

    fun update(level: Float): Float {
        val clamped = level.coerceIn(VoiceConfig.MIN_VOLUME, VoiceConfig.MAX_VOLUME)
        current = clamped
        return clamped
    }

    /** ToneGenerator loudness (0..100) scaled gently with the user's chosen voice volume. */
    fun toneLevel(): Int = (24 + current * 42f).roundToInt().coerceIn(20, 68)

    /** Parameters bundle passed to [TextToSpeech.speak] using the configured voice loudness. */
    fun ttsParams(volume: Float = current): Bundle = Bundle().apply {
        putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume.coerceIn(VoiceConfig.MIN_VOLUME, VoiceConfig.MAX_VOLUME))
    }
}
