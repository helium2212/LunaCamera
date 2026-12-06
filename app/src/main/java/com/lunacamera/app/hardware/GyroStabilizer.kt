package com.lunacamera.app.hardware

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

data class StabilizedPose(
    val offsetX: Float,
    val offsetY: Float,
    val rollDeg: Float,
    val velYawRadPerSec: Float,
    val velPitchRadPerSec: Float
)

/**
 * SuperSteady 2-Stage Cascaded Gyroscope Software EIS Engine (v19.0).
 *
 * Engineered for maximum stabilization strength on vivo iQOO Z10x 5G (no OIS):
 * 1. Adaptive 2-Stage High-Pass Trajectory Filter:
 *    - Long time-constant (tau = 0.65s) when holding still or walking -> locks the horizon
 *      and absorbs heavy footsteps/hand-shake like a physical gimbal.
 *    - Automatically tightens tau to 0.30s during intentional fast panning -> zero rubber-band lag!
 * 2. Expanded SuperSteady Margin (+/- 0.175 NDC, +/- 5.5 deg roll) matched to 1.22x GPU overscan.
 * 3. 32-Slot Timestamp Ring Buffer synced to ~35ms ISP pipeline latency.
 * 4. Instantaneous Shake Detector (`shakeMagnitudeRadPerSec`) for Anti-Blur Photo Shutter Control.
 */
class GyroStabilizer(context: Context) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val gyroSensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE_UNCALIBRATED)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

    @Volatile
    var isEnabled: Boolean = false
        private set

    @Volatile
    var shakeMagnitudeRadPerSec: Float = 0f
        private set

    @Volatile
    private var ndcGainX: Float = 2.45f
    @Volatile
    private var ndcGainY: Float = 1.48f

    private var lastTimestampNs: Long = 0L
    private var integratedYawRad: Float = 0f
    private var integratedPitchRad: Float = 0f
    private var integratedRollRad: Float = 0f

    // Second-stage output smoothing to eliminate micro-jitter
    private var smoothOffX: Float = 0f
    private var smoothOffY: Float = 0f
    private var smoothRollDeg: Float = 0f
    private var smoothVelYaw: Float = 0f
    private var smoothVelPitch: Float = 0f

    private val ringLock = Any()
    private val ringSize = 32
    private val ringTs = LongArray(ringSize)
    private val ringOffX = FloatArray(ringSize)
    private val ringOffY = FloatArray(ringSize)
    private val ringRoll = FloatArray(ringSize)
    private val ringVelYaw = FloatArray(ringSize)
    private val ringVelPitch = FloatArray(ringSize)
    private var ringHead = 0
    private var ringCount = 0

    fun setOpticalFov(focalLengthMm: Float, sensorWidthMm: Float, sensorHeightMm: Float) {
        if (focalLengthMm <= 0f || sensorWidthMm <= 0f || sensorHeightMm <= 0f) return
        val halfTanX = (sensorHeightMm * 0.5f) / focalLengthMm
        val halfTanY = (sensorWidthMm * 0.5f) / focalLengthMm
        if (halfTanX > 0.1f && halfTanY > 0.1f) {
            ndcGainX = (1.0f / halfTanX).coerceIn(1.3f, 3.8f)
            ndcGainY = (1.0f / halfTanY).coerceIn(1.1f, 3.2f)
        }
    }

    fun start() {
        if (gyroSensor == null || isEnabled) return
        reset()
        isEnabled = true
        sensorManager.registerListener(this, gyroSensor, SensorManager.SENSOR_DELAY_FASTEST)
    }

    fun stop() {
        if (!isEnabled) return
        isEnabled = false
        sensorManager.unregisterListener(this)
        reset()
    }

    fun reset() {
        lastTimestampNs = 0L
        integratedYawRad = 0f
        integratedPitchRad = 0f
        integratedRollRad = 0f
        smoothOffX = 0f
        smoothOffY = 0f
        smoothRollDeg = 0f
        smoothVelYaw = 0f
        smoothVelPitch = 0f
        shakeMagnitudeRadPerSec = 0f
        synchronized(ringLock) {
            ringHead = 0
            ringCount = 0
        }
    }

    fun sampleDelayedPose(ispLatencyNs: Long = 35_000_000L): StabilizedPose {
        synchronized(ringLock) {
            if (ringCount == 0) {
                return StabilizedPose(0f, 0f, 0f, 0f, 0f)
            }
            val latestIdx = (ringHead - 1 + ringSize) % ringSize
            val targetTs = ringTs[latestIdx] - ispLatencyNs

            var bestIdx = latestIdx
            var bestDiff = Long.MAX_VALUE
            val count = ringCount.coerceAtMost(ringSize)
            for (i in 0 until count) {
                val idx = (ringHead - 1 - i + ringSize) % ringSize
                val diff = abs(ringTs[idx] - targetTs)
                if (diff < bestDiff) {
                    bestDiff = diff
                    bestIdx = idx
                }
            }
            return StabilizedPose(
                offsetX = ringOffX[bestIdx],
                offsetY = ringOffY[bestIdx],
                rollDeg = ringRoll[bestIdx],
                velYawRadPerSec = ringVelYaw[bestIdx],
                velPitchRadPerSec = ringVelPitch[bestIdx]
            )
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!isEnabled) return
        val type = event.sensor.type
        if (type != Sensor.TYPE_GYROSCOPE_UNCALIBRATED && type != Sensor.TYPE_GYROSCOPE) return

        val ts = event.timestamp
        if (lastTimestampNs == 0L) {
            lastTimestampNs = ts
            return
        }
        val dt = (ts - lastTimestampNs) * 1e-9f
        lastTimestampNs = ts
        if (dt <= 0f || dt > 0.1f) return

        val wx = if (type == Sensor.TYPE_GYROSCOPE_UNCALIBRATED && event.values.size >= 6) {
            event.values[0] - event.values[3]
        } else {
            event.values[0]
        }
        val wy = if (type == Sensor.TYPE_GYROSCOPE_UNCALIBRATED && event.values.size >= 6) {
            event.values[1] - event.values[4]
        } else {
            event.values[1]
        }
        val wz = if (type == Sensor.TYPE_GYROSCOPE_UNCALIBRATED && event.values.size >= 6) {
            event.values[2] - event.values[5]
        } else {
            event.values[2]
        }

        smoothVelPitch = smoothVelPitch * 0.55f + wx * 0.45f
        smoothVelYaw = smoothVelYaw * 0.55f + wy * 0.45f

        val mag = sqrt(wx * wx + wy * wy + wz * wz)
        // Fast attack, smooth release shake meter for instant Photo Anti-Shake reaction
        shakeMagnitudeRadPerSec = if (mag > shakeMagnitudeRadPerSec) {
            shakeMagnitudeRadPerSec * 0.35f + mag * 0.65f
        } else {
            shakeMagnitudeRadPerSec * 0.80f + mag * 0.20f
        }

        // Adaptive SuperSteady time constant:
        // Strong gimbal lock (0.65s) during hand-shake/walking, nimble (0.30s) during intentional panning!
        val panSpeed = abs(wy) + abs(wx)
        val tau = if (panSpeed > 0.85f) 0.30f else 0.65f
        val decay = exp((-dt / tau).toDouble()).toFloat()

        integratedPitchRad = integratedPitchRad * decay + wx * dt
        integratedYawRad = integratedYawRad * decay + wy * dt
        integratedRollRad = integratedRollRad * decay + wz * dt

        // SuperSteady 1.22x overscan safe bounds (+/- 0.175 NDC, +/- 5.5 deg roll)
        val maxShift = 0.175f
        val rawOffX = (integratedYawRad * ndcGainX).coerceIn(-maxShift, maxShift)
        val rawOffY = (-integratedPitchRad * ndcGainY).coerceIn(-maxShift, maxShift)
        val rawRoll = Math.toDegrees(integratedRollRad.toDouble()).toFloat().coerceIn(-5.5f, 5.5f)

        // Stage-2 output smoothing (kills high-frequency sensor quantization noise)
        smoothOffX = smoothOffX * 0.30f + rawOffX * 0.70f
        smoothOffY = smoothOffY * 0.30f + rawOffY * 0.70f
        smoothRollDeg = smoothRollDeg * 0.30f + rawRoll * 0.70f

        synchronized(ringLock) {
            ringTs[ringHead] = ts
            ringOffX[ringHead] = smoothOffX
            ringOffY[ringHead] = smoothOffY
            ringRoll[ringHead] = smoothRollDeg
            ringVelYaw[ringHead] = smoothVelYaw
            ringVelPitch[ringHead] = smoothVelPitch
            ringHead = (ringHead + 1) % ringSize
            if (ringCount < ringSize) ringCount++
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // Not needed
    }
}
