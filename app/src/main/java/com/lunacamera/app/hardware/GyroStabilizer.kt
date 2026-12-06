package com.lunacamera.app.hardware

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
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
 * Precision 3-Axis Gyroscope Software EIS Engine (v13.0).
 *
 * Key fixes for vivo iQOO Z10x 5G (and non-OIS hardware):
 * 1. Corrected Android Right-Handed Sensor Axis Sign Conventions:
 *    - Positive Yaw (wy, rear camera pans right) -> world moves left -> shift image RIGHT (+offsetX).
 *    - Positive Pitch (wx, rear camera tilts down) -> world moves up -> shift image DOWN (-offsetY).
 *    - Positive Roll (wz, phone turns CCW) -> world turns CW -> rotate image CCW (+rollDeg).
 * 2. 32-Slot Timestamp Ring Buffer: matches ~35ms Camera2 ISP pipeline delay so stabilization
 *    cancels shake strictly in-phase with the frame being rendered.
 * 3. Exact Optical FOV Gain: converts radians directly to OpenGL NDC using the camera's real
 *    focal length and physical sensor dimensions (tan(FOV/2)).
 * 4. Critically-damped high-pass trajectory smoothing (tau = 0.45s) inside 1.18x overscan margin.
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

    // Optical NDC gain = 1 / tan(FOV/2) in portrait orientation (updated from CameraCharacteristics)
    @Volatile
    private var ndcGainX: Float = 2.45f
    @Volatile
    private var ndcGainY: Float = 1.48f

    private var lastTimestampNs: Long = 0L
    private var integratedYawRad: Float = 0f
    private var integratedPitchRad: Float = 0f
    private var integratedRollRad: Float = 0f
    private var smoothVelYaw: Float = 0f
    private var smoothVelPitch: Float = 0f

    // Lock-free-style synchronized 32-entry ring buffer (~160ms history at 200Hz)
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
        // In portrait orientation, camera sensor height is horizontal on screen and sensor width is vertical
        val halfTanX = (sensorHeightMm * 0.5f) / focalLengthMm
        val halfTanY = (sensorWidthMm * 0.5f) / focalLengthMm
        if (halfTanX > 0.1f && halfTanY > 0.1f) {
            ndcGainX = (1.0f / halfTanX).coerceIn(1.2f, 3.6f)
            ndcGainY = (1.0f / halfTanY).coerceIn(1.0f, 3.0f)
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
        smoothVelYaw = 0f
        smoothVelPitch = 0f
        shakeMagnitudeRadPerSec = 0f
        synchronized(ringLock) {
            ringHead = 0
            ringCount = 0
        }
    }

    /**
     * Samples the stabilized pose delayed by `ispLatencyNs` (~35ms) to match the exact exposure
     * moment of the Camera2 frame arriving on SurfaceTexture.
     */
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
                val diff = kotlin.math.abs(ringTs[idx] - targetTs)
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

        // Low-pass smooth angular velocity for Rolling Shutter Mesh Warp
        smoothVelPitch = smoothVelPitch * 0.60f + wx * 0.40f
        smoothVelYaw = smoothVelYaw * 0.60f + wy * 0.40f

        val mag = sqrt(wx * wx + wy * wy + wz * wz)
        shakeMagnitudeRadPerSec = shakeMagnitudeRadPerSec * 0.72f + mag * 0.28f

        // Smooth high-pass decay (tau = 0.45s): absorbs walking & hand-shake jitter while smoothly tracking panning
        val decay = exp((-dt / 0.45f).toDouble()).toFloat()
        integratedPitchRad = integratedPitchRad * decay + wx * dt
        integratedYawRad = integratedYawRad * decay + wy * dt
        integratedRollRad = integratedRollRad * decay + wz * dt

        // Corrected right-handed signs & exact optical FOV gain (clamped safely inside 1.18x overscan!)
        val maxShift = 0.140f
        val offX = (integratedYawRad * ndcGainX).coerceIn(-maxShift, maxShift)
        val offY = (-integratedPitchRad * ndcGainY).coerceIn(-maxShift, maxShift)
        val roll = Math.toDegrees(integratedRollRad.toDouble()).toFloat().coerceIn(-4.2f, 4.2f)

        synchronized(ringLock) {
            ringTs[ringHead] = ts
            ringOffX[ringHead] = offX
            ringOffY[ringHead] = offY
            ringRoll[ringHead] = roll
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
