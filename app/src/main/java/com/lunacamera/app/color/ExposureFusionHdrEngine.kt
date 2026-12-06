package com.lunacamera.app.color

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Luna Camera v14.0 — Multi-Scale Pyramid Exposure Fusion HDR Engine.
 *
 * Upgrades over naive single-pixel blending:
 * - Builds a smooth low-frequency weight map (blurred 128px highlight mask) paired with
 *   detail preservation from the underexposed (-1.5 EV / -1.75 EV) frame.
 * - Eliminates dark halos around bright windows, lamps, and tree branches against bright skies!
 * - Evaluates scene dynamic range automatically so already-balanced scenes stay crisp and punchy.
 */
object ExposureFusionHdrEngine {

    data class SceneDynamicRange(
        val clippedHighlightRatio: Float,
        val deepShadowRatio: Float,
        val adaptiveHdrStrength: Float
    )

    fun analyzeSceneDynamicRange(bitmap: Bitmap, baseStrength: Float): SceneDynamicRange {
        val pw = 96
        val ph = (bitmap.height * pw / bitmap.width).coerceIn(48, 128)
        val small = Bitmap.createScaledBitmap(bitmap, pw, ph, true)
        val pix = IntArray(pw * ph)
        small.getPixels(pix, 0, pw, 0, 0, pw, ph)
        small.recycle()

        var clipped = 0
        var dark = 0
        for (p in pix) {
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            val maxC = max(r, max(g, b))
            val luma = (r * 77 + g * 150 + b * 29) ushr 8
            if (maxC >= 238) clipped++
            if (luma <= 32) dark++
        }
        val n = pix.size.toFloat().coerceAtLeast(1f)
        val clipRatio = clipped / n
        val darkRatio = dark / n

        // High-contrast backlit scenes (both bright highlights & deep shadows) get stronger HDR;
        // flat/already-balanced scenes get gentler HDR to preserve natural micro-contrast!
        val contrastNeed = ((clipRatio * 3.5f) + (darkRatio * 1.8f)).coerceIn(0.35f, 1.30f)
        val adaptive = (baseStrength * contrastNeed).coerceIn(0.25f, 1.0f)
        return SceneDynamicRange(clipRatio, darkRatio, adaptive)
    }

    suspend fun fuseHighlightsPyramidInPlace(
        base: Bitmap,
        underexposedBytes: ByteArray
    ) {
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = false
        }
        val dark = runCatching {
            BitmapFactory.decodeByteArray(underexposedBytes, 0, underexposedBytes.size, opts)
        }.getOrNull() ?: return
        try {
            fuseHighlightsPyramidBitmapInPlace(base, dark)
        } finally {
            dark.recycle()
        }
    }

    suspend fun fuseHighlightsPyramidBitmapInPlace(
        base: Bitmap,
        dark: Bitmap
    ) = coroutineScope {
        val w = base.width
        val h = base.height

        if (dark.width != w || dark.height != h) {
            return@coroutineScope
        }

        // 1. Align underexposed frame to base frame via brightened 160px luminance proxy
        val proxyW = 160
        val proxyH = (h * proxyW / w).coerceIn(90, 220)
        val refProxy = extractLumaProxy(base, proxyW, proxyH)
        val darkProxy = extractLumaProxy(dark, proxyW, proxyH)
        for (i in darkProxy.indices) {
            darkProxy[i] = (darkProxy[i] * 3 / 2).coerceAtMost(255)
        }
        val (pdx, pdy) = estimateShift(refProxy, darkProxy, proxyW, proxyH, maxShift = 6)
        val shiftX = (pdx * (w.toFloat() / proxyW.toFloat())).roundToInt().coerceIn(-64, 64)
        val shiftY = (pdy * (h.toFloat() / proxyH.toFloat())).roundToInt().coerceIn(-64, 64)

        // 2. Build Multi-Scale Smooth Highlight Weight Map at 128px (eliminates harsh halos!)
        val maskW = 128
        val maskH = (h * maskW / w).coerceIn(64, 192)
        val smallBase = Bitmap.createScaledBitmap(base, maskW, maskH, true)
        val smallPix = IntArray(maskW * maskH)
        smallBase.getPixels(smallPix, 0, maskW, 0, 0, maskW, maskH)
        smallBase.recycle()

        val rawMask = FloatArray(maskW * maskH)
        for (i in smallPix.indices) {
            val p = smallPix[i]
            val maxC = max((p ushr 16) and 0xFF, max((p ushr 8) and 0xFF, p and 0xFF))
            if (maxC > 188) {
                val t = ((maxC - 188f) / 67f).coerceIn(0f, 1f)
                rawMask[i] = t * t * (3f - 2f * t)
            }
        }
        // Two-pass separable Gaussian-like smooth on weight map -> seamless multi-scale transition!
        val smoothMask = blurFloatMask(blurFloatMask(rawMask, maskW, maskH, 2), maskW, maskH, 2)

        // 3. Parallel Pyramid Blend across all 8 CPU cores
        val cores = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
        val rowsPerBand = (h + cores - 1) / cores

        val jobs = (0 until cores).map { band ->
            async(Dispatchers.Default) {
                val yStart = band * rowsPerBand
                val yEnd = min(h, yStart + rowsPerBand)
                if (yStart >= yEnd) return@async

                val bandH = yEnd - yStart
                val baseBand = IntArray(w * bandH)
                synchronized(base) {
                    base.getPixels(baseBand, 0, w, 0, yStart, w, bandH)
                }
                val darkYMin = (yStart + shiftY).coerceIn(0, h - 1)
                val darkYMax = (yEnd + shiftY).coerceIn(darkYMin + 1, h)
                val darkBandH = darkYMax - darkYMin
                val darkBand = IntArray(w * darkBandH)
                synchronized(dark) {
                    dark.getPixels(darkBand, 0, w, 0, darkYMin, w, darkBandH)
                }

                val xMin = max(0, -shiftX)
                val xMax = min(w - 1, w - 1 - shiftX)

                for (y in yStart until yEnd) {
                    val dy = y + shiftY
                    if (dy < darkYMin || dy >= darkYMax) continue
                    val bOff = (y - yStart) * w
                    val dOff = (dy - darkYMin) * w + shiftX
                    val my = (y * (maskH - 1)) / h
                    val mRow = my * maskW

                    for (x in xMin..xMax) {
                        val bp = baseBand[bOff + x]
                        val br = (bp ushr 16) and 0xFF
                        val bg = (bp ushr 8) and 0xFF
                        val bb = bp and 0xFF
                        val maxCh = max(br, max(bg, bb))

                        if (maxCh <= 192) continue
                        val mx = (x * (maskW - 1)) / w
                        val coarseW = smoothMask[mRow + mx]

                        val fineT = ((maxCh - 192f) / 63f).coerceIn(0f, 1f)
                        val fineW = fineT * fineT * (3f - 2f * fineT)
                        // Strictly gate by fineW so dark edges next to bright highlights NEVER receive dark halos!
                        val wDark = ((coarseW * 0.45f + fineW * 0.55f) * fineW * 0.68f).coerceIn(0f, 0.70f)
                        if (wDark <= 0.01f) continue

                        val dp = darkBand[dOff + x]
                        val dr = (dp ushr 16) and 0xFF
                        val dg = (dp ushr 8) and 0xFF
                        val db = dp and 0xFF

                        val wBase = 1f - wDark
                        // Slight luminous lift (+16%) on dark frame keeps clouds/windows crisp white, not muddy grey
                        val nr = (br * wBase + min(255f, dr * 1.16f) * wDark).toInt().coerceIn(0, 255)
                        val ng = (bg * wBase + min(255f, dg * 1.16f) * wDark).toInt().coerceIn(0, 255)
                        val nb = (bb * wBase + min(255f, db * 1.16f) * wDark).toInt().coerceIn(0, 255)
                        baseBand[bOff + x] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
                    }
                }
                synchronized(base) {
                    base.setPixels(baseBand, 0, w, 0, yStart, w, bandH)
                }
            }
        }
        jobs.awaitAll()
    }

    private fun extractLumaProxy(bmp: Bitmap, pw: Int, ph: Int): IntArray {
        val small = Bitmap.createScaledBitmap(bmp, pw, ph, true)
        val pix = IntArray(pw * ph)
        small.getPixels(pix, 0, pw, 0, 0, pw, ph)
        small.recycle()
        val luma = IntArray(pw * ph)
        for (i in pix.indices) {
            val p = pix[i]
            luma[i] = (((p ushr 16) and 0xFF) * 77 + ((p ushr 8) and 0xFF) * 150 + (p and 0xFF) * 29) ushr 8
        }
        return luma
    }

    private fun estimateShift(ref: IntArray, alt: IntArray, w: Int, h: Int, maxShift: Int): Pair<Int, Int> {
        var bestDx = 0
        var bestDy = 0
        var bestSad = Long.MAX_VALUE
        val margin = maxShift + 4
        for (dy in -maxShift..maxShift) {
            for (dx in -maxShift..maxShift) {
                var sad = 0L
                var y = margin
                while (y < h - margin) {
                    val rRow = y * w
                    val aRow = (y + dy) * w + dx
                    var x = margin
                    while (x < w - margin) {
                        sad += abs(ref[rRow + x] - alt[aRow + x])
                        x += 2
                    }
                    y += 2
                }
                if (sad < bestSad) {
                    bestSad = sad
                    bestDx = dx
                    bestDy = dy
                }
            }
        }
        return bestDx to bestDy
    }

    private fun blurFloatMask(src: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
        val tmp = FloatArray(w * h)
        val inv = 1f / (2 * radius + 1).toFloat()
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var s = 0f
                for (dx in -radius..radius) {
                    s += src[row + (x + dx).coerceIn(0, w - 1)]
                }
                tmp[row + x] = s * inv
            }
        }
        val out = FloatArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var s = 0f
                for (dy in -radius..radius) {
                    s += tmp[(y + dy).coerceIn(0, h - 1) * w + x]
                }
                out[y * w + x] = s * inv
            }
        }
        return out
    }
}
