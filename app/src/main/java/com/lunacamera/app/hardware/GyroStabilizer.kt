package com.lunacamera.app.hardware

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.exp

/**
 * Real-time High-Frequency Gyroscope Software EIS (Electronic Image Stabilization).
 * Specifically engineered for non-OIS hardware like vivo iQOO Z10x 5G (Dimensity 7300)
 * and as a hybrid software stabilizer during video recording.
 *
 * How it works:
 * - Reads hardware Gyroscope (rad/s) at SENSOR_DELAY_FASTEST (~200Hz).
 * - Integrates angular velocity into pitch/yaw/roll displacement.
 * - Applies a smooth exponential high-pass decay filter: cancels high-frequency hand shake
 *   instantly while smoothly following intentional camera panning!
 * - Clamps offsets strictly within the 1.14x GPU overscan margin so black borders NEVER appear.
 */
class GyroStabilizer(context: Context) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val gyroSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

    @Volatile
    var isEnabled: Boolean = false
        private set

    // Normalized OpenGL NDC translation offsets (-0.095 .. +0.095) and roll correction (degrees)
    @Volatile
    var offsetX: Float = 0f
        private set

    @Volatile
    var offsetY: Float = 0f
        private set

    @Volatile
    var rollDeg: Float = 0f
        private set

    private var lastTimestampNs: Long = 0L
    private var integratedYawRad: Float = 0f
    private var integratedPitchRad: Float = 0f
    private var integratedRollRad: Float = 0f

    fun start() {
        if (gyroSensor == null) return
        reset()
        isEnabled = true
        sensorManager.registerListener(this, gyroSensor, SensorManager.SENSOR_DELAY_FASTEST)
    }

    fun stop() {
        isEnabled = false
        sensorManager.unregisterListener(this)
        reset()
    }

    fun reset() {
        lastTimestampNs = 0L
        integratedYawRad = 0f
        integratedPitchRad = 0f
        integratedRollRad = 0f
        offsetX = 0f
        offsetY = 0f
        rollDeg = 0f
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!isEnabled || event.sensor.type != Sensor.TYPE_GYROSCOPE) return

        val ts = event.timestamp
        if (lastTimestampNs == 0L) {
            lastTimestampNs = ts
            return
        }
        val dt = (ts - lastTimestampNs) * 1e-9f
        lastTimestampNs = ts
        if (dt <= 0f || dt > 0.1f) return

        // Gyroscope axes in portrait phone coordinates:
        // values[0] = pitch (tilt up/down), values[1] = yaw (pan left/right), values[2] = roll
        val wx = event.values[0]
        val wy = event.values[1]
        val wz = event.values[2]

        // Exponential decay (tau = 0.28s): removes hand-shake jitter while smoothly tracking intentional panning
        val decay = exp((-dt / 0.28f).toDouble()).toFloat()
        integratedPitchRad = integratedPitchRad * decay + wx * dt
        integratedYawRad = integratedYawRad * decay + wy * dt
        integratedRollRad = integratedRollRad * decay + wz * dt

        // Map radians to normalized screen space (assuming ~65 deg HFOV -> ~1.13 rad)
        // Strict clamp within +/- 0.088 NDC (safe inside 1.14x overscan crop margin!)
        val maxShift = 0.088f
        offsetX = (-integratedYawRad * 1.45f).coerceIn(-maxShift, maxShift)
        offsetY = (integratedPitchRad * 1.45f).coerceIn(-maxShift, maxShift)
        rollDeg = Math.toDegrees(-integratedRollRad.toDouble()).toFloat().coerceIn(-3.5f, 3.5f)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // Not needed
    }
}
