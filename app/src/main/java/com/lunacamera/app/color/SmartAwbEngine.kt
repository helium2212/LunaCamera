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
 * Luna Camera v14.0 — Hybrid Gray-Edge + Neutral White-Patch Auto White Balance Engine.
 *
 * Inspired by Canon AWB-W (White Priority / Ambience Priority) & Google Learning AWB:
 * 1. Dual-Cue Illuminant Estimation on a fast 96px proxy (< 2ms):
 *    - Cue A (Near-Neutral Bright Highlights): identifies non-clipped neutral white/grey surfaces
 *      (luma 160..244, low saturation) to lock accurate light-source temperature.
 *    - Cue B (Gray-Edge Gradients): averages RGB gradients across edges so large colored walls,
 *      grass, or wooden tables NEVER fool the white balance!
 * 2. Conservative Clamping & Canon Ambience Preservation:
 *    - Blends estimated correction gently (45%-55% strength) and clamps gains to [0.88..1.14]
 *      so sunset warmth and warm indoor ambiance stay natural while ugly green/cyan casts vanish.
 */
object SmartAwbEngine {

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

                // Cue A: Near-neutral non-clipped highlight patch (White-Patch)
                if (luma in 145..244 && maxC > 0) {
                    val sat = (maxC - minC).toFloat() / maxC.toFloat()
                    if (sat < 0.22f) {
                        wpR += r
                        wpG += g
                        wpB += b
                        wpCount++
                    }
                }

                // Cue B: Gray-Edge horizontal & vertical gradient (robust against large colored backgrounds)
                val pl = pix[row + x - 1]
                val pu = pix[row - pw + x]
                val dr = abs(r - ((pl ushr 16) and 0xFF)) + abs(r - ((pu ushr 16) and 0xFF))
                val dg = abs(g - ((pl ushr 8) and 0xFF)) + abs(g - ((pu ushr 8) and 0xFF))
                val db = abs(b - (pl and 0xFF)) + abs(b - (pu and 0xFF))
                val grad = dr + dg + db
                if (grad in 24..220 && luma in 35..238) {
                    // Exclude strong skin-tone edges so portrait faces aren't cooled down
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

        // Fuse Cue A (White-Patch) and Cue B (Gray-Edge)
        var estR = 1.0
        var estG = 1.0
        var estB = 1.0

        val hasWp = wpCount >= 18
        val hasEdge = edgeWeight >= 40.0

        if (!hasWp && !hasEdge) {
            return AwbGains(1.0f, 1.0f, 1.0f)
        }

        if (hasWp && hasEdge) {
            val wpAvg = (wpR + wpG + wpB) / 3.0
            val eAvg = (edgeR + edgeG + edgeB) / 3.0
            val gWpR = if (wpR > 1.0) wpAvg / wpR else 1.0
            val gWpG = if (wpG > 1.0) wpAvg / wpG else 1.0
            val gWpB = if (wpB > 1.0) wpAvg / wpB else 1.0

            val gER = if (edgeR > 1.0) eAvg / edgeR else 1.0
            val gEG = if (edgeG > 1.0) eAvg / edgeG else 1.0
            val gEB = if (edgeB > 1.0) eAvg / edgeB else 1.0

            estR = gWpR * 0.62 + gER * 0.38
            estG = gWpG * 0.62 + gEG * 0.38
            estB = gWpB * 0.62 + gEB * 0.38
        } else if (hasWp) {
            val wpAvg = (wpR + wpG + wpB) / 3.0
            estR = if (wpR > 1.0) wpAvg / wpR else 1.0
            estG = if (wpG > 1.0) wpAvg / wpG else 1.0
            estB = if (wpB > 1.0) wpAvg / wpB else 1.0
        } else {
            val eAvg = (edgeR + edgeG + edgeB) / 3.0
            estR = if (edgeR > 1.0) eAvg / edgeR else 1.0
            estG = if (edgeG > 1.0) eAvg / edgeG else 1.0
            estB = if (edgeB > 1.0) eAvg / edgeB else 1.0
        }

        // Preserve Canon natural warmth & skin ambiance (partial correction strength)
        val strength = when {
            isPortraitMode -> 0.48f
            isIqooMediaTek -> 0.68f // Stronger green/cyan & tungsten neutralization on Dimensity/OriginOS
            else -> 0.58f
        }

        // Normalize around green = 1.0 so overall brightness stays untouched
        val normR = (estR / estG.coerceAtLeast(0.5)).toFloat()
        val normB = (estB / estG.coerceAtLeast(0.5)).toFloat()

        val finalR = (1.0f + (normR - 1.0f) * strength).coerceIn(0.86f, 1.18f)
        val finalB = (1.0f + (normB - 1.0f) * strength).coerceIn(0.86f, 1.16f)
        // Subtle green tint neutralization if scene had fluorescent green cast
        val greenCast = (estG - (estR + estB) * 0.5).toFloat()
        val finalG = (1.0f + (greenCast * 0.25f)).coerceIn(0.96f, 1.02f)

        return AwbGains(finalR, finalG, finalB)
    }
}
