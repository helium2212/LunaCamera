package com.lunacamera.app.color

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class AwbGains(
    val rGain: Float,
    val gGain: Float,
    val bGain: Float
)

/**
 * Luna Camera v25.0 — Temporally-Consistent Hybrid AWB Refinement Engine.
 *
 * Fixes shot-to-shot color inconsistency caused by stateless per-frame AWB swings:
 * 1. Continuous Smooth Cue Blending: eliminates the hard `wpCount >= 18` switching cliff that
 *    previously caused abrupt warm/cool jumps when a white wall entered or left the frame.
 * 2. Conservative Refinement Clamping ([0.95..1.06]): respects the hardware ISP's temporally-stable
 *    AWB while gently trimming residual indoor green/cyan casts without over-correcting.
 * 3. 25-Second Temporal EMA Lock: smoothly anchors consecutive shots in the same lighting so
 *    shot #1, #2, #3... have rock-solid, consistent color balance!
 */
object SmartAwbEngine {

    private val lock = Any()
    private var lastShotTimeMs: Long = 0L
    private var prevR: Float = 1.0f
    private var prevG: Float = 1.0f
    private var prevB: Float = 1.0f

    fun resetTemporalMemory() {
        synchronized(lock) {
            lastShotTimeMs = 0L
            prevR = 1.0f
            prevG = 1.0f
            prevB = 1.0f
        }
    }

    fun estimateRefinementGains(
        bitmap: Bitmap,
        isPortraitMode: Boolean,
        isIqooMediaTek: Boolean
    ): AwbGains {
        val w = bitmap.width
        val h = bitmap.height
        val pw = 96
        val ph = (h * pw / w).coerceIn(48, 128)
        val proxy = Bitmap.createScaledBitmap(bitmap, pw, ph, true)
        val pix = IntArray(pw * ph)
        proxy.getPixels(pix, 0, pw, 0, 0, pw, ph)
        proxy.recycle()

        var wpR = 0.0
        var wpG = 0.0
        var wpB = 0.0
        var wpCount = 0

        var edgeR = 0.0
        var edgeG = 0.0
        var edgeB = 0.0
        var edgeWeight = 0.0

        for (y in 1 until ph - 1) {
            val row = y * pw
            for (x in 1 until pw - 1) {
                val p = pix[row + x]
                val r = (p ushr 16) and 0xFF
                val g = (p ushr 8) and 0xFF
                val b = p and 0xFF

                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))
                val luma = (r * 77 + g * 150 + b * 29) ushr 8

                // Cue A: Near-neutral non-clipped highlight patch
                if (luma in 145..244 && maxC > 0) {
                    val sat = (maxC - minC).toFloat() / maxC.toFloat()
                    if (sat < 0.20f) {
                        wpR += r
                        wpG += g
                        wpB += b
                        wpCount++
                    }
                }

                // Cue B: Gray-Edge gradient
                val pl = pix[row + x - 1]
                val pu = pix[row - pw + x]
                val dr = abs(r - ((pl ushr 16) and 0xFF)) + abs(r - ((pu ushr 16) and 0xFF))
                val dg = abs(g - ((pl ushr 8) and 0xFF)) + abs(g - ((pu ushr 8) and 0xFF))
                val db = abs(b - (pl and 0xFF)) + abs(b - (pu and 0xFF))
                val grad = dr + dg + db
                if (grad in 24..220 && luma in 35..238) {
                    val isLikelySkin = (r > 95 && r > g + 14 && g > b + 10)
                    if (!isLikelySkin) {
                        edgeR += dr
                        edgeG += dg
                        edgeB += db
                        edgeWeight += 1.0
                    }
                }
            }
        }

        // Smooth continuous confidence weights (ZERO hard switching cliffs!)
        val wpConf = (wpCount / 40.0).coerceIn(0.0, 1.0)
        val edgeConf = (edgeWeight / 80.0).coerceIn(0.0, 1.0)
        val totalConf = wpConf * 0.60 + edgeConf * 0.40
        if (totalConf < 0.12) {
            return applyTemporalSmoothing(1.0f, 1.0f, 1.0f)
        }

        val wpAvg = (wpR + wpG + wpB) / 3.0
        val gWpR = if (wpR > 1.0) wpAvg / wpR else 1.0
        val gWpG = if (wpG > 1.0) wpAvg / wpG else 1.0
        val gWpB = if (wpB > 1.0) wpAvg / wpB else 1.0

        val eAvg = (edgeR + edgeG + edgeB) / 3.0
        val gER = if (edgeR > 1.0) eAvg / edgeR else 1.0
        val gEG = if (edgeG > 1.0) eAvg / edgeG else 1.0
        val gEB = if (edgeB > 1.0) eAvg / edgeB else 1.0

        val wWp = wpConf * 0.60
        val wEdge = edgeConf * 0.40
        val invTotal = 1.0 / (wWp + wEdge).coerceAtLeast(1e-6)

        val estR = (gWpR * wWp + gER * wEdge) * invTotal
        val estG = (gWpG * wWp + gEG * wEdge) * invTotal
        val estB = (gWpB * wWp + gEB * wEdge) * invTotal

        // Subtle, rock-solid correction strength (respects hardware ISP AWB so colors never drift wildly!)
        val baseStrength = when {
            isPortraitMode -> 0.18f
            isIqooMediaTek -> 0.30f
            else -> 0.22f
        }
        val effStrength = (baseStrength * totalConf.toFloat()).coerceIn(0.0f, 0.30f)

        val normR = (estR / estG.coerceAtLeast(0.5)).toFloat()
        val normB = (estB / estG.coerceAtLeast(0.5)).toFloat()

        val rawR = (1.0f + (normR - 1.0f) * effStrength).coerceIn(0.95f, 1.06f)
        val rawB = (1.0f + (normB - 1.0f) * effStrength).coerceIn(0.95f, 1.06f)
        val greenCast = (estG - (estR + estB) * 0.5).toFloat()
        val rawG = (1.0f + (greenCast * 0.16f * totalConf.toFloat())).coerceIn(0.98f, 1.015f)

        return applyTemporalSmoothing(rawR, rawG, rawB)
    }

    private fun applyTemporalSmoothing(r: Float, g: Float, b: Float): AwbGains {
        synchronized(lock) {
            val now = System.currentTimeMillis()
            val dt = now - lastShotTimeMs
            val outR: Float
            val outG: Float
            val outB: Float

            if (lastShotTimeMs > 0L && dt in 0L..25_000L) {
                // Consecutive shots within 25s: blend 60% previous anchor + 40% new -> consistent gallery!
                outR = prevR * 0.60f + r * 0.40f
                outG = prevG * 0.60f + g * 0.40f
                outB = prevB * 0.60f + b * 0.40f
            } else {
                outR = r
                outG = g
                outB = b
            }
            prevR = outR
            prevG = outG
            prevB = outB
            lastShotTimeMs = now
            return AwbGains(outR, outG, outB)
        }
    }
}
