package app.shilex.android.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import app.shilex.android.Diag
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Optional Google Cloud Text-to-Speech synthesis client using a user-provided API key
 * stored encrypted in [app.shilex.android.data.KeyVault]. Keys are sent only in the request
 * header and are never hardcoded or logged. Any failure yields false so callers can fall back
 * immediately to on-device Android TTS for the exact same chunk without repeating earlier audio.
 */
class CloudTtsClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(6, TimeUnit.SECONDS)
        .build(),
) {
    private val generation = AtomicInteger(0)
    private val pauseLock = Object()
    @Volatile private var activeCall: Call? = null
    @Volatile private var activeTrack: AudioTrack? = null
    @Volatile private var userVolume = VoiceVolume.current
    @Volatile private var duckFactor = 1.0f
    @Volatile private var pausedForFocus = false

    private fun effectiveVolume(): Float = (userVolume * duckFactor).coerceIn(0.05f, 1.0f)

    /**
     * Blocking synthesis and full PCM playback of [chunk]. Intended for a single dedicated worker
     * thread. Returns [Result.Completed] only when the full audio payload finishes playing.
     */
    fun speakBlocking(apiKey: String, chunk: SpeechChunk, config: VoiceConfig): Result {
        val gen = generation.get()
        userVolume = config.clampedVolume
        val pcm = fetchPcm(apiKey, chunk, config) ?: return if (gen != generation.get()) Result.Cancelled else Result.Failed
        if (gen != generation.get()) return Result.Cancelled
        return playPcmBlocking(pcm, gen)
    }

    /** Updates output volume live if a cloud utterance is currently playing. */
    fun setVolume(volume: Float) {
        userVolume = volume.coerceIn(VoiceConfig.MIN_VOLUME, VoiceConfig.MAX_VOLUME)
        runCatching { activeTrack?.setVolume(effectiveVolume()) }
    }

    /** Temporarily ducks or restores active Cloud TTS gain during short system sounds. */
    fun setDuckFactor(factor: Float) {
        duckFactor = factor.coerceIn(0.15f, 1.0f)
        runCatching { activeTrack?.setVolume(effectiveVolume()) }
    }

    /** Pauses active Cloud TTS playback during temporary audio focus loss without discarding bytes. */
    fun pauseForFocus() {
        synchronized(pauseLock) {
            pausedForFocus = true
        }
        runCatching { activeTrack?.takeIf { it.playState == AudioTrack.PLAYSTATE_PLAYING }?.pause() }
    }

    /** Resumes paused Cloud TTS playback once audio focus returns. */
    fun resumeFromFocus() {
        synchronized(pauseLock) {
            pausedForFocus = false
            pauseLock.notifyAll()
        }
        runCatching { activeTrack?.takeIf { it.playState == AudioTrack.PLAYSTATE_PAUSED }?.play() }
    }

    /** Immediately stops any in-flight HTTP synthesis or PCM playback. */
    fun stop() {
        generation.incrementAndGet()
        synchronized(pauseLock) {
            pausedForFocus = false
            pauseLock.notifyAll()
        }
        activeCall?.cancel()
        activeCall = null
        val track = activeTrack
        activeTrack = null
        if (track != null) {
            runCatching {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.pause()
                track.flush()
                track.release()
            }
        }
    }

    fun release() = stop()

    private fun fetchPcm(apiKey: String, chunk: SpeechChunk, config: VoiceConfig): ByteArray? {
        val payload = buildRequestJson(chunk.text, chunk.language, config)
        val request = Request.Builder()
            .url(ENDPOINT)
            .header("x-goog-api-key", apiKey)
            .post(payload.toRequestBody(JSON_MEDIA))
            .build()
        val call = http.newCall(request)
        activeCall = call
        return try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    Diag.w("cloud-tts: http ${response.code}, falling back to device voice")
                    return null
                }
                val body = response.body?.string().orEmpty()
                val encoded = runCatching { JSONObject(body).optString("audioContent") }.getOrNull().orEmpty()
                if (encoded.isEmpty()) return null
                stripWavHeader(Base64.getDecoder().decode(encoded))
            }
        } catch (t: Throwable) {
            if (!call.isCanceled()) {
                Diag.w("cloud-tts: ${t.javaClass.simpleName}, falling back to device voice")
            }
            null
        } finally {
            if (activeCall === call) activeCall = null
        }
    }

    private fun playPcmBlocking(pcm: ByteArray, gen: Int): Result {
        if (pcm.size < 2) return Result.Completed
        val minBuf = AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val bufferBytes = maxOf(minBuf * 4, SAMPLE_RATE * 2) // at least 1 s stream cushion
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(bufferBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrElse {
            Diag.w("cloud-tts: AudioTrack init failed (${it.javaClass.simpleName})")
            return Result.Failed
        }
        activeTrack = track
        return try {
            track.setVolume(effectiveVolume())
            if (!pausedForFocus) track.play()
            val bodyResult = writeAll(track, pcm, gen)
            if (bodyResult != Result.Completed) return bodyResult
            // Pad briefly with silence so the HAL finishes outputting the last syllable cleanly.
            val tail = ByteArray(SAMPLE_RATE * TAIL_SILENCE_MS / 1000 * 2)
            val tailResult = writeAll(track, tail, gen)
            if (tailResult != Result.Completed) return tailResult

            val totalFrames = (pcm.size + tail.size).toLong() / 2L
            val maxWaitMs = (pcm.size.toLong() * 500L / SAMPLE_RATE) + 2_500L
            var elapsedPlayingMs = 0L
            var lastTick = SystemClock.elapsedRealtime()
            while (gen == generation.get()) {
                if (pausedForFocus) {
                    if (!waitWhilePaused(gen)) return Result.Cancelled
                    lastTick = SystemClock.elapsedRealtime()
                    continue
                }
                val now = SystemClock.elapsedRealtime()
                elapsedPlayingMs += (now - lastTick).coerceAtLeast(0L)
                lastTick = now
                val played = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                if (played >= totalFrames) break
                if (elapsedPlayingMs > maxWaitMs) {
                    Diag.w("cloud-tts: drain guard elapsed ($elapsedPlayingMs ms, played=$played/$totalFrames)")
                    break
                }
                Thread.sleep(25)
            }
            if (gen == generation.get()) Result.Completed else Result.Cancelled
        } catch (_: InterruptedException) {
            Result.Cancelled
        } catch (t: Throwable) {
            Diag.w("cloud-tts: playback error (${t.javaClass.simpleName})")
            if (gen == generation.get()) Result.Failed else Result.Cancelled
        } finally {
            if (activeTrack === track) activeTrack = null
            runCatching {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.pause()
                track.flush()
                track.release()
            }
        }
    }

    private fun waitWhilePaused(gen: Int): Boolean {
        synchronized(pauseLock) {
            while (pausedForFocus && gen == generation.get()) {
                pauseLock.wait(250L)
            }
        }
        return gen == generation.get()
    }

    private fun writeAll(track: AudioTrack, data: ByteArray, gen: Int): Result {
        var offset = 0
        while (offset < data.size) {
            if (!waitWhilePaused(gen)) return Result.Cancelled
            if (track.playState != AudioTrack.PLAYSTATE_PLAYING && !pausedForFocus) {
                runCatching { track.play() }
            }
            val slice = minOf(WRITE_CHUNK_BYTES, data.size - offset)
            val written = track.write(data, offset, slice, AudioTrack.WRITE_BLOCKING)
            if (written <= 0) {
                return if (gen != generation.get()) {
                    Result.Cancelled
                } else {
                    Diag.w("cloud-tts: AudioTrack write failed (code=$written), triggering fallback")
                    Result.Failed
                }
            }
            offset += written
        }
        return Result.Completed
    }

    enum class Result { Completed, Cancelled, Failed }

    companion object {
        const val SAMPLE_RATE = 24_000
        private const val TAIL_SILENCE_MS = 120
        private const val WRITE_CHUNK_BYTES = 4_800 // 100 ms at 24 kHz mono 16-bit
        private const val ENDPOINT = "https://texttospeech.googleapis.com/v1/text:synthesize"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        /** Builds the Google Cloud Text-to-Speech JSON body (pure, unit-tested). */
        fun buildRequestJson(text: String, language: SpokenLanguage, config: VoiceConfig): String {
            val langCode = language.localeTag
            val voiceName = config.profile.cloudVoiceFor(language)
            return JSONObject()
                .put("input", JSONObject().put("text", text))
                .put(
                    "voice",
                    JSONObject()
                        .put("languageCode", langCode)
                        .put("name", voiceName),
                )
                .put(
                    "audioConfig",
                    JSONObject()
                        .put("audioEncoding", "LINEAR16")
                        .put("sampleRateHertz", SAMPLE_RATE)
                        .put("speakingRate", config.effectiveRate(language).toDouble())
                        .put("pitch", config.cloudPitchSemitones())
                        .put("effectsProfileId", JSONArray().put("handset-class-device")),
                )
                .toString()
        }

        /** Strips a standard RIFF/WAV header if Google Cloud TTS prepends one to LINEAR16 bytes. */
        fun stripWavHeader(bytes: ByteArray): ByteArray {
            if (bytes.size <= 44) return bytes
            val isRiff = bytes[0] == 'R'.code.toByte() &&
                bytes[1] == 'I'.code.toByte() &&
                bytes[2] == 'F'.code.toByte() &&
                bytes[3] == 'F'.code.toByte()
            if (!isRiff) return bytes
            // Scan subchunks safely for "data" rather than assuming a fixed 44-byte offset.
            var pos = 12
            while (pos + 8 <= bytes.size) {
                val isData = bytes[pos] == 'd'.code.toByte() &&
                    bytes[pos + 1] == 'a'.code.toByte() &&
                    bytes[pos + 2] == 't'.code.toByte() &&
                    bytes[pos + 3] == 'a'.code.toByte()
                val size = (bytes[pos + 4].toInt() and 0xFF) or
                    ((bytes[pos + 5].toInt() and 0xFF) shl 8) or
                    ((bytes[pos + 6].toInt() and 0xFF) shl 16) or
                    ((bytes[pos + 7].toInt() and 0xFF) shl 24)
                pos += 8
                if (isData) {
                    val end = if (size > 0) (pos + size).coerceAtMost(bytes.size) else bytes.size
                    return bytes.copyOfRange(pos, end)
                }
                if (size <= 0) break
                pos += size
            }
            return bytes.copyOfRange(44, bytes.size)
        }
    }
}
