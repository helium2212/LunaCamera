package com.lunacamera.app.hardware

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * High-Frequency Gyroscope Engine (TDD Sections 4.2 & 5):
 * - Reads TYPE_GYROSCOPE_UNCALIBRATED (fallback TYPE_GYROSCOPE) at SENSOR_DELAY_FASTEST (~200Hz).
 * - Powers 3-axis Software Gyro-EIS (offsetX, offsetY, rollDeg) with smooth high-pass decay.
 * - Exposes instantaneous angular velocity (velYawRadPerSec, velPitchRadPerSec) for
 *   12-strip Rolling Shutter Compensation (jello-effect removal) in OpenGL ES 3.0.
 * - Exposes smoothed shakeMagnitudeRadPerSec for iQOO Z10x 1/20s (50ms) Gyro Shutter Lock.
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
    var offsetX: Float = 0f
        private set

    @Volatile
    var offsetY: Float = 0f
        private set

    @Volatile
    var rollDeg: Float = 0f
        private set

    @Volatile
    var velYawRadPerSec: Float = 0f
        private set

    @Volatile
    var velPitchRadPerSec: Float = 0f
        private set

    @Volatile
    var shakeMagnitudeRadPerSec: Float = 0f
        private set

    private var lastTimestampNs: Long = 0L
    private var integratedYawRad: Float = 0f
    private var integratedPitchRad: Float = 0f
    private var integratedRollRad: Float = 0f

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
        offsetX = 0f
        offsetY = 0f
        rollDeg = 0f
        velYawRadPerSec = 0f
        velPitchRadPerSec = 0f
        shakeMagnitudeRadPerSec = 0f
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

        // Subtract drift bias if uncalibrated gyro provides values[3..5]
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

        // Low-pass smooth instantaneous angular velocity for Rolling Shutter Mesh Warp
        velPitchRadPerSec = velPitchRadPerSec * 0.65f + wx * 0.35f
        velYawRadPerSec = velYawRadPerSec * 0.65f + wy * 0.35f

        val mag = sqrt(wx * wx + wy * wy + wz * wz)
        shakeMagnitudeRadPerSec = shakeMagnitudeRadPerSec * 0.75f + mag * 0.25f

        // Exponential high-pass decay (tau = 0.28s): cancels hand shake while following smooth panning
        val decay = exp((-dt / 0.28f).toDouble()).toFloat()
        integratedPitchRad = integratedPitchRad * decay + wx * dt
        integratedYawRad = integratedYawRad * decay + wy * dt
        integratedRollRad = integratedRollRad * decay + wz * dt

        val maxShift = 0.088f
        offsetX = (-integratedYawRad * 1.45f).coerceIn(-maxShift, maxShift)
        offsetY = (integratedPitchRad * 1.45f).coerceIn(-maxShift, maxShift)
        rollDeg = Math.toDegrees(-integratedRollRad.toDouble()).toFloat().coerceIn(-3.5f, 3.5f)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // Not needed
    }
}
