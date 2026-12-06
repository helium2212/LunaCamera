package com.lunacamera.app.color

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min

enum class AiSceneType(val tag: String) {
    STANDARD("AI Auto"),
    PORTRAIT("AI Chân dung"),
    LANDSCAPE_SKY("AI Phong cảnh"),
    INDOOR_WARM("AI Trong nhà"),
    LOW_LIGHT_NIGHT("AI Đêm")
}

data class AiSceneBoost(
    val scene: AiSceneType,
    val clarityMultiplier: Float,
    val hdrMultiplier: Float,
    val saturationBoost: Float,
    val skyBlueBoost: Float
)

/**
 * Luna Camera v23.0 — Deep AI Scene Intelligence Optimizer.
 *
 * Analyzes a fast 64px proxy (< 2ms) combined with ISO & mode context to automatically adapt
 * clarity, HDR strength, and Canon color richness for each scene type on Pixel 7a & iQOO Z10x.
 */
object GoogleAiSceneOptimizer {

    fun analyze(bitmap: Bitmap, capturedIso: Int, isNightMode: Boolean, isPortrait: Boolean): AiSceneBoost {
        if (isPortrait) {
            return AiSceneBoost(
                scene = AiSceneType.PORTRAIT,
                clarityMultiplier = 0.88f,
                hdrMultiplier = 1.05f,
                saturationBoost = 1.02f,
                skyBlueBoost = 0.0f
            )
        }
        if (isNightMode || capturedIso >= 900) {
            return AiSceneBoost(
                scene = AiSceneType.LOW_LIGHT_NIGHT,
                clarityMultiplier = 1.05f,
                hdrMultiplier = 1.18f,
                saturationBoost = 1.04f,
                skyBlueBoost = 0.0f
            )
        }

        val pw = 64
        val ph = (bitmap.height * pw / bitmap.width).coerceIn(32, 96)
        val small = Bitmap.createScaledBitmap(bitmap, pw, ph, true)
        val pix = IntArray(pw * ph)
        small.getPixels(pix, 0, pw, 0, 0, pw, ph)
        small.recycle()

        var skyPixels = 0
        var greenPixels = 0
        var warmPixels = 0
        val topHalfCount = (ph / 2) * pw

        for (i in pix.indices) {
            val p = pix[i]
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            val sat = if (maxC > 10) (maxC - minC).toFloat() / maxC.toFloat() else 0f

            if (i < topHalfCount && b > r + 18 && b > g + 6 && b > 110) {
                skyPixels++
            }
            if (g > r + 10 && g > b + 12 && sat > 0.18f) {
                greenPixels++
            }
            if (r > b + 24 && r > 100 && sat > 0.22f) {
                warmPixels++
            }
        }

        val n = pix.size.toFloat().coerceAtLeast(1f)
        val skyRatio = skyPixels.toFloat() / topHalfCount.toFloat().coerceAtLeast(1f)
        val greenRatio = greenPixels.toFloat() / n
        val warmRatio = warmPixels.toFloat() / n

        return when {
            skyRatio > 0.16f || greenRatio > 0.22f -> AiSceneBoost(
                scene = AiSceneType.LANDSCAPE_SKY,
                clarityMultiplier = 1.14f,
                hdrMultiplier = 1.12f,
                saturationBoost = 1.06f,
                skyBlueBoost = 0.04f
            )
            warmRatio > 0.28f && capturedIso >= 200 -> AiSceneBoost(
                scene = AiSceneType.INDOOR_WARM,
                clarityMultiplier = 1.02f,
                hdrMultiplier = 1.08f,
                saturationBoost = 1.03f,
                skyBlueBoost = 0.0f
            )
            else -> AiSceneBoost(
                scene = AiSceneType.STANDARD,
                clarityMultiplier = 1.04f,
                hdrMultiplier = 1.04f,
                saturationBoost = 1.02f,
                skyBlueBoost = 0.0f
            )
        }
    }
}
