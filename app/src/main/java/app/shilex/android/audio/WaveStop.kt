package app.shilex.android.audio

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.shilex.android.Diag

/**
 * Pure gesture timing filter for [WaveStop]. Requires a settled far baseline, skips sensor noise
 * right after playback starts, and confirms only a deliberate far → near → far pass so virtual
 * proximity spikes from screen touches, shade pulls, or pocket cover never cut speech short.
 */
internal class WaveGestureDetector(
    private val warmupMs: Long = DEFAULT_WARMUP_MS,
    private val minNearMs: Long = DEFAULT_MIN_NEAR_MS,
    private val maxNearMs: Long = DEFAULT_MAX_NEAR_MS,
) {
    sealed class Outcome {
        data object Ignore : Outcome()
        data class Rejected(val reason: String) : Outcome()
        data class Confirmed(val heldMs: Long) : Outcome()
    }

    private var startedAtMs = 0L
    private var sawFar = false
    private var nearSinceMs: Long? = null

    fun reset(nowMs: Long) {
        startedAtMs = nowMs
        sawFar = false
        nearSinceMs = null
    }

    fun onReading(near: Boolean, nowMs: Long): Outcome {
        if (!near) {
            val downAt = nearSinceMs
            nearSinceMs = null
            if (!sawFar) {
                sawFar = true
                return Outcome.Ignore
            }
            if (downAt == null) return Outcome.Ignore
            val heldMs = (nowMs - downAt).coerceAtLeast(0L)
            return when {
                heldMs < minNearMs -> Outcome.Rejected("brief proximity spike (${heldMs} ms)")
                heldMs > maxNearMs -> Outcome.Rejected("sustained proximity cover (${heldMs} ms)")
                else -> Outcome.Confirmed(heldMs)
            }
        }
        if (!sawFar) return Outcome.Ignore
        if (nowMs - startedAtMs < warmupMs) {
            return Outcome.Rejected("proximity glitch during warmup (${nowMs - startedAtMs} ms)")
        }
        if (nearSinceMs == null) {
            nearSinceMs = nowMs
        }
        return Outcome.Ignore
    }

    companion object {
        const val DEFAULT_WARMUP_MS = 400L
        const val DEFAULT_MIN_NEAR_MS = 140L
        const val DEFAULT_MAX_NEAR_MS = 850L
    }
}

/**
 * Wave a hand over the top of the phone to cut a reply off: the proximity sensor, watched
 * only while a reply plays. Uses [WaveGestureDetector] to reject accidental touch/virtual
 * proximity events while the user operates the phone or pulls down the notification shade.
 */
class WaveStop(context: Context, private val onWave: () -> Unit) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val proximity: Sensor? = sensors?.getDefaultSensor(Sensor.TYPE_PROXIMITY)
    private val detector = WaveGestureDetector()
    private var watching = false

    val available: Boolean get() = proximity != null

    private val main = Handler(Looper.getMainLooper())

    /** Watches while [on]; costs nothing otherwise. Any thread. */
    fun watch(on: Boolean) {
        main.post { set(on) }
    }

    private fun set(on: Boolean) {
        if (on == watching || proximity == null) return
        watching = on
        detector.reset(SystemClock.elapsedRealtime())
        if (on) {
            sensors?.registerListener(this, proximity, SensorManager.SENSOR_DELAY_UI)
        } else {
            sensors?.unregisterListener(this)
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!watching || event.values.isEmpty()) return
        val threshold = (proximity?.maximumRange ?: NEAR_CM).coerceAtMost(NEAR_CM)
        val near = event.values[0] < threshold
        when (val outcome = detector.onReading(near, SystemClock.elapsedRealtime())) {
            WaveGestureDetector.Outcome.Ignore -> Unit
            is WaveGestureDetector.Outcome.Rejected -> Diag.i("reply: ignored ${outcome.reason}")
            is WaveGestureDetector.Outcome.Confirmed -> {
                Diag.i("reply: deliberate wave seen (${outcome.heldMs} ms)")
                onWave()
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private companion object {
        const val NEAR_CM = 5f
    }
}
