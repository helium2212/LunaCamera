package com.lunacamera.app.camera

import android.graphics.Rect
import android.hardware.camera2.params.Face
import android.hardware.camera2.params.MeteringRectangle
import kotlin.math.abs

/**
 * Luna Camera v14.0 — Smart Autofocus Controller (Face-Priority + Gyro-Motion Smart Unlock).
 *
 * Designed for Pixel 7a Dual-Pixel PDAF and iQOO Z10x PDAF:
 * 1. Face-Priority AF/AE Metering: smoothly tracks the largest detected face without hunting
 *    (uses center-distance hysteresis + 450ms rate limit).
 * 2. Gyro-Triggered Smart Unlock: after user taps to focus, keeps AF locked as long as the
 *    phone stays steady, then automatically releases back to Continuous AF when the user pans
 *    the camera (gyro shake > 0.38 rad/s) or after a 3.2s maximum hold.
 */
class SmartAutofocusController {

    @Volatile
    var isUserTapLocked: Boolean = false
        private set

    private var tapLockTimestampMs: Long = 0L
    private var lastFaceUpdateMs: Long = 0L
    private var lastFaceCenterX: Int = -1
    private var lastFaceCenterY: Int = -1

    fun onUserTapFocus() {
        isUserTapLocked = true
        tapLockTimestampMs = System.currentTimeMillis()
        lastFaceCenterX = -1
        lastFaceCenterY = -1
    }

    fun clearTapLock() {
        isUserTapLocked = false
    }

    /**
     * Returns true when a user tap-to-focus lock should automatically release back to Continuous AF
     * (either because the user moved/panned the phone significantly, or after 3.2s hold).
     */
    fun shouldUnlockTapFocus(gyroShakeRadPerSec: Float, isVideoMode: Boolean): Boolean {
        if (!isUserTapLocked) return false
        val elapsed = System.currentTimeMillis() - tapLockTimestampMs
        val minHoldMs = if (isVideoMode) 600L else 850L
        val maxHoldMs = if (isVideoMode) 2200L else 3500L
        if (elapsed < minHoldMs) return false
        if (elapsed >= maxHoldMs) {
            isUserTapLocked = false
            return true
        }
        // User panned or moved the camera -> immediately hand back to Continuous PDAF!
        if (gyroShakeRadPerSec > 0.38f) {
            isUserTapLocked = false
            return true
        }
        return false
    }

    /**
     * Evaluates live hardware ISP Face Detection output and returns a clamped MeteringRectangle
     * around the primary face if it moved meaningfully since the last update.
     */
    fun computeFaceMeteringIfNeeded(
        faces: Array<Face>?,
        activeArray: Rect?,
        paddingRatio: Float = 0.15f
    ): MeteringRectangle? {
        if (isUserTapLocked || faces.isNullOrEmpty() || activeArray == null) return null
        val now = System.currentTimeMillis()
        if (now - lastFaceUpdateMs < 280L) return null

        val primary = faces.maxByOrNull { f ->
            val b = f.bounds
            b.width().toLong() * b.height().toLong()
        } ?: return null

        val bounds = primary.bounds
        if (bounds.width() < 20 || bounds.height() < 20) return null

        val cx = bounds.centerX().coerceIn(activeArray.left, activeArray.right)
        val cy = bounds.centerY().coerceIn(activeArray.top, activeArray.bottom)

        // Hysteresis: only update ISP AF/AE region if face shifted > 4.5% of sensor dimension
        val moveThreshX = (activeArray.width() * 0.030f).toInt().coerceAtLeast(16)
        val moveThreshY = (activeArray.height() * 0.030f).toInt().coerceAtLeast(16)
        if (lastFaceCenterX >= 0 &&
            abs(cx - lastFaceCenterX) < moveThreshX &&
            abs(cy - lastFaceCenterY) < moveThreshY
        ) {
            return null
        }

        lastFaceUpdateMs = now
        lastFaceCenterX = cx
        lastFaceCenterY = cy

        val padX = (bounds.width() * paddingRatio).toInt()
        val padY = (bounds.height() * paddingRatio).toInt()
        val rect = Rect(
            (bounds.left - padX).coerceAtLeast(activeArray.left),
            (bounds.top - padY).coerceAtLeast(activeArray.top),
            (bounds.right + padX).coerceAtMost(activeArray.right),
            (bounds.bottom + padY).coerceAtMost(activeArray.bottom)
        )
        if (rect.width() <= 0 || rect.height() <= 0) return null
        return MeteringRectangle(rect, MeteringRectangle.METERING_WEIGHT_MAX - 10)
    }
}
