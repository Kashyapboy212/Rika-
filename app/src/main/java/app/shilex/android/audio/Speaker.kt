package app.shilex.android.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.SystemClock
import app.shilex.android.Diag
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToLong

/**
 * Buffered PCM stream player for Gemini Live voice replies. Runs completely independently of UI
 * lifecycle on a single worker thread with jitter buffering, audio-focus ducking and pause/resume,
 * dead-track rebuilding across audio routing shifts, and guaranteed trailing DSP flush padding.
 */
class Speaker {
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "speaker") }
    private val pauseLock = Object()

    @Volatile private var track: AudioTrack? = null
    @Volatile private var trackRate = 0
    @Volatile private var volume = VoiceVolume.current
    @Volatile private var duckFactor = 1.0f
    @Volatile private var speed = 1.0f
    @Volatile private var pitch = 1.0f
    @Volatile private var pausedForFocus = false
    @Volatile private var pausedAtMs = 0L

    // A 16 kHz copy of everything written to the track, for the echo canceller (TalkOver).
    private val ring = ShortArray(RING)
    private var ringWritten = 0L // samples since the track was created or flushed
    private var resamplePos = 0.0

    // Bumped by flush() / release(); queued writes from an earlier turn are dropped immediately.
    @Volatile private var generation = 0
    @Volatile private var framesWritten = 0L // writer-thread frame counter since track creation/flush
    @Volatile private var audibleUntil = 0L
    @Volatile private var lastDrainTouchAt = 0L
    private val pendingBytes = AtomicLong(0L)

    // A reply runs from its first PCM chunk until endReply() (server TurnComplete) or flush().
    @Volatile private var replyOpen = false
    @Volatile private var gaps = 0
    private var underrunsSeen = 0 // speaker thread only

    val isPausedForFocus: Boolean get() = pausedForFocus

    private fun effectiveVolume(): Float = (volume * duckFactor).coerceIn(0.05f, 1.0f)

    fun setVolume(level: Float) {
        volume = level.coerceIn(VoiceConfig.MIN_VOLUME, VoiceConfig.MAX_VOLUME)
        val applied = effectiveVolume()
        writer.execute { runCatching { track?.setVolume(applied) } }
    }

    /** Temporarily attenuates or restores output gain during transient system audio ducking. */
    fun setDuckFactor(factor: Float) {
        duckFactor = factor.coerceIn(0.15f, 1.0f)
        val applied = effectiveVolume()
        runCatching { track?.setVolume(applied) }
    }

    /** Pauses hardware output and freezes drain deadlines during temporary audio-focus loss. */
    fun pauseForFocus() {
        synchronized(pauseLock) {
            if (pausedForFocus) return
            pausedForFocus = true
            pausedAtMs = SystemClock.elapsedRealtime()
        }
        runCatching {
            track?.takeIf { it.playState == AudioTrack.PLAYSTATE_PLAYING }?.pause()
        }
    }

    /** Resumes hardware output after focus returns, extending drain deadlines by the paused duration. */
    fun resumeFromFocus() {
        val pausedDuration: Long
        synchronized(pauseLock) {
            if (!pausedForFocus) return
            pausedForFocus = false
            pausedDuration = if (pausedAtMs > 0L) (SystemClock.elapsedRealtime() - pausedAtMs).coerceAtLeast(0L) else 0L
            pausedAtMs = 0L
            if (audibleUntil > 0L) audibleUntil += pausedDuration
            if (lastDrainTouchAt > 0L) lastDrainTouchAt += pausedDuration
            pauseLock.notifyAll()
        }
        runCatching {
            track?.takeIf { it.playState == AudioTrack.PLAYSTATE_PAUSED }?.play()
        }
    }

    /**
     * Adjusts Live PCM speed and pitch gently when the user drags Settings away from 1.0×.
     * Kept bounded for natural speech clarity; devices rejecting PlaybackParams keep 1.0× safely.
     */
    fun setSpeedAndPitch(rate: Float, voicePitch: Float) {
        speed = rate.coerceIn(VoiceConfig.MIN_RATE, VoiceConfig.MAX_RATE)
        pitch = voicePitch.coerceIn(VoiceConfig.MIN_PITCH, VoiceConfig.MAX_PITCH)
        writer.execute { track?.let(::applyPlaybackParams) }
    }

    fun play(pcm: ByteArray, sampleRate: Int) {
        if (pcm.isEmpty() || sampleRate <= 0) return
        val gen = generation
        val first = !replyOpen
        replyOpen = true
        val now = SystemClock.elapsedRealtime()
        val rawDurationMs = pcm.size / 2L * 1000L / sampleRate
        val durationMs = (rawDurationMs / speed.coerceAtLeast(VoiceConfig.MIN_RATE)).roundToLong()
        audibleUntil = maxOf(audibleUntil, now) + durationMs + if (first) LEAD_IN_MS else 0L
        lastDrainTouchAt = now
        pendingBytes.addAndGet(pcm.size.toLong())
        writer.execute {
            try {
                if (gen != generation) return@execute
                val out = trackFor(sampleRate)
                if (first) {
                    // Brief silence lead-in cushions initial network jitter before audio playback begins.
                    val lead = ByteArray((sampleRate * LEAD_IN_MS / 1000L).toInt() * 2)
                    writeAll(out, lead, sampleRate, gen)
                } else if (out.underrunCount > underrunsSeen) {
                    gaps++
                }
                writeAll(track ?: out, pcm, sampleRate, gen)
                underrunsSeen = track?.underrunCount ?: underrunsSeen
                lastDrainTouchAt = SystemClock.elapsedRealtime()
            } catch (t: Throwable) {
                Diag.w("speaker: write failed (${t.javaClass.simpleName})")
            } finally {
                decrementPending(pcm.size.toLong())
            }
        }
    }

    /** Marks that the server finished streaming this reply and always queues trailing flush padding in order. */
    fun endReply() {
        if (!replyOpen) return
        val gen = generation
        replyOpen = false
        val now = SystemClock.elapsedRealtime()
        audibleUntil = maxOf(audibleUntil, now) + TAIL_PAD_MS
        pendingBytes.addAndGet(TAIL_SENTINEL_BYTES)
        writer.execute {
            try {
                if (gen != generation) return@execute
                val out = track ?: return@execute
                val rate = trackRate
                if (rate <= 0) return@execute
                val tail = ByteArray((rate * TAIL_PAD_MS / 1000L).toInt() * 2)
                writeAll(out, tail, rate, gen)
                lastDrainTouchAt = SystemClock.elapsedRealtime()
            } catch (t: Throwable) {
                Diag.w("speaker: tail flush failed (${t.javaClass.simpleName})")
            } finally {
                decrementPending(TAIL_SENTINEL_BYTES)
            }
        }
    }

    private fun decrementPending(delta: Long) {
        pendingBytes.addAndGet(-delta).let { remaining ->
            if (remaining < 0L) pendingBytes.set(0L)
        }
    }

    /** Times the speaker ran dry in the middle of a reply since the last call. */
    fun takeGaps(): Int = gaps.also { gaps = 0 }

    /** True while audio bytes are paused, queued to write, playing from hardware buffers, or within [tailMs]. */
    fun isAudible(tailMs: Long = DEFAULT_TAIL_MS): Boolean {
        if (pausedForFocus && (replyOpen || pendingBytes.get() > 0L || audibleUntil > 0L)) return true
        val now = SystemClock.elapsedRealtime()
        if (pendingBytes.get() > 0L) return true
        if (now < audibleUntil + tailMs) return true
        val t = track
        val rate = trackRate
        if (t != null && rate > 0 && framesWritten > 0L) {
            val played = t.playbackHeadPosition.toLong() and 0xFFFFFFFFL
            val remainingFrames = framesWritten - played
            if (remainingFrames > 0L) {
                // Guard against OEM tracks whose playbackHeadPosition freezes after end-of-stream.
                val expectedMaxEnd = maxOf(audibleUntil, lastDrainTouchAt) + HARDWARE_STALL_GUARD_MS
                if (now < expectedMaxEnd) return true
            }
        }
        return false
    }

    /** True if the server is still streaming chunks for the active reply OR buffered audio hasn't finished draining. */
    fun isBusy(tailMs: Long = DEFAULT_TAIL_MS): Boolean = replyOpen || isAudible(tailMs)

    fun flush(reason: String = "flush") {
        val wasBusy = replyOpen || pendingBytes.get() > 0L || audibleUntil > SystemClock.elapsedRealtime()
        if (wasBusy) {
            Diag.i("speaker: flushing active audio ($reason, pendingBytes=${pendingBytes.get()})")
        }
        generation++
        audibleUntil = 0L
        lastDrainTouchAt = 0L
        replyOpen = false
        pendingBytes.set(0L)
        synchronized(pauseLock) {
            pausedForFocus = false
            pausedAtMs = 0L
            pauseLock.notifyAll()
        }
        writer.execute {
            track?.run {
                runCatching {
                    if (playState == AudioTrack.PLAYSTATE_PLAYING) pause()
                    flush()
                    play()
                }
            }
            framesWritten = 0L
            clearRing() // the track's position starts again at 0
        }
    }

    fun release(reason: String = "release") {
        Diag.i("speaker: releasing AudioTrack ($reason)")
        generation++
        audibleUntil = 0L
        lastDrainTouchAt = 0L
        replyOpen = false
        pendingBytes.set(0L)
        synchronized(pauseLock) {
            pausedForFocus = false
            pausedAtMs = 0L
            pauseLock.notifyAll()
        }
        writer.execute {
            releaseTrackNow()
        }
    }

    private fun releaseTrackNow() {
        runCatching {
            track?.pause()
            track?.flush()
            track?.release()
        }
        track = null
        trackRate = 0
        framesWritten = 0L
        clearRing()
    }

    private fun waitWhilePaused(gen: Int): Boolean {
        synchronized(pauseLock) {
            while (pausedForFocus && gen == generation) {
                try {
                    pauseLock.wait(250L)
                } catch (_: InterruptedException) {
                    return false
                }
            }
        }
        return gen == generation
    }

    private fun writeAll(initial: AudioTrack, data: ByteArray, rate: Int, gen: Int) {
        var out = initial
        var offset = 0
        var rebuilt = false
        while (offset < data.size) {
            if (!waitWhilePaused(gen)) return
            if (out.playState != AudioTrack.PLAYSTATE_PLAYING && !pausedForFocus) {
                Diag.i("speaker: track playState=${out.playState}, resuming playback")
                runCatching { out.play() }
            }
            val slice = minOf(WRITE_SLICE_BYTES, data.size - offset)
            val written = out.write(data, offset, slice, AudioTrack.WRITE_BLOCKING)
            if (written == AudioTrack.ERROR_DEAD_OBJECT && !rebuilt && gen == generation) {
                rebuilt = true
                Diag.w("speaker: AudioTrack dead object during write, rebuilding track")
                releaseTrackNow()
                out = trackFor(rate)
                continue
            }
            if (written <= 0) {
                Diag.w("speaker: AudioTrack write aborted (code=$written, offset=$offset/${data.size})")
                return
            }
            val chunk = if (offset == 0 && written == data.size) data else data.copyOfRange(offset, offset + written)
            keep(chunk, rate)
            framesWritten += written / 2L
            offset += written
        }
    }

    private fun trackFor(rate: Int): AudioTrack {
        track?.let { existing ->
            if (trackRate == rate && existing.state == AudioTrack.STATE_INITIALIZED) return existing
            releaseTrackNow()
        }
        val minBuffer = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val twoSecondsBytes = rate * 2 * 2
        val created = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(maxOf(minBuffer * 8, twoSecondsBytes))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        created.setVolume(effectiveVolume())
        applyPlaybackParams(created)
        if (!pausedForFocus) created.play()
        framesWritten = 0L
        clearRing()
        track = created
        trackRate = rate
        underrunsSeen = 0
        return created
    }

    private fun applyPlaybackParams(target: AudioTrack) {
        runCatching {
            val params = PlaybackParams()
                .setSpeed(speed)
                .setPitch(pitch)
            target.playbackParams = params
        }
    }

    /**
     * What the speaker played, at 16 kHz, ending [backSamples] before the sample playing now
     * (silence where nothing played). For the echo canceller; any thread.
     */
    fun reference(out: ShortArray, backSamples: Int) {
        val t = track
        val rate = trackRate
        if (t == null || rate == 0) {
            out.fill(0)
            return
        }
        val playing = (t.playbackHeadPosition.toLong() and 0xFFFFFFFFL) * REF_RATE / rate
        synchronized(ring) {
            val start = playing - backSamples - out.size
            for (i in out.indices) {
                val at = start + i
                out[i] = if (at >= 0 && at < ringWritten && at >= ringWritten - RING) ring[(at % RING).toInt()] else 0
            }
        }
    }

    /** Writer thread: appends [pcm] (16-bit, [rate] Hz) to the ring at 16 kHz. */
    private fun keep(pcm: ByteArray, rate: Int) {
        val n = pcm.size / 2
        if (n == 0) return
        val step = rate.toDouble() / REF_RATE
        synchronized(ring) {
            var pos = resamplePos
            while (pos < n - 1) {
                val i = pos.toInt()
                val a = sample(pcm, i)
                val b = sample(pcm, i + 1)
                ring[(ringWritten % RING).toInt()] = (a + (b - a) * (pos - i)).toInt().toShort()
                ringWritten++
                pos += step
            }
            resamplePos = (pos - n).coerceAtLeast(0.0)
        }
    }

    private fun clearRing() = synchronized(ring) {
        ringWritten = 0
        resamplePos = 0.0
    }

    private fun sample(pcm: ByteArray, i: Int): Int = (pcm[2 * i].toInt() and 0xFF) or (pcm[2 * i + 1].toInt() shl 8)

    private companion object {
        const val REF_RATE = 16_000
        const val RING = REF_RATE * 4 // 4 s
        const val LEAD_IN_MS = 220L
        const val TAIL_PAD_MS = 140L
        const val TAIL_SENTINEL_BYTES = 2L
        const val DEFAULT_TAIL_MS = 450L
        const val HARDWARE_STALL_GUARD_MS = 3_000L
        const val WRITE_SLICE_BYTES = 4_096
    }
}
