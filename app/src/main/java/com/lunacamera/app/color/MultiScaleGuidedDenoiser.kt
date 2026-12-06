package com.lunacamera.app.color

import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Luna Camera v14.0 — Multi-Scale Guided Edge-Preserving Denoiser.
 *
 * Engineered for Sony IMX787 (Pixel 7a) and 50MP Imagiq 950 (iQOO Z10x):
 * 1. Luminance (Y) Local-Variance Guided Filter:
 *    - Computes exact 3x3 local mean & variance (sigma^2) at every pixel.
 *    - Linear guided blending weight: a = var / (var + eps), where eps scales dynamically
 *      with sensor ISO and pixel darkness (shadow shot noise).
 *    - Flat walls/sky/shadows (low variance) -> strong smooth denoising (a -> 0).
 *    - Fine hair/text/edges (high variance) -> razor-sharp preservation (a -> 1)!
 * 2. Two-Scale Chroma (Cb/Cr) Blotch Suppressor:
 *    - Downsamples Cb/Cr by 2x, applies wide edge-aware filtering to erase ugly medium-frequency
 *      indoor/night purple-green blotches, then upsamples guided by full-res luminance edges
 *      so chroma NEVER bleeds across object boundaries.
 */
object MultiScaleGuidedDenoiser {

    suspend fun denoiseInPlace(
        bitmap: Bitmap,
        capturedIso: Int,
        lumaScale: Float,
        chromaScale: Float,
        isNightMode: Boolean,
        depthMap: DepthMap? = null
    ): Unit = coroutineScope {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 16 || h < 16) return@coroutineScope

        val effIso = if (isNightMode) max(capturedIso, 900) else capturedIso
        if (effIso < 80 && !isNightMode) return@coroutineScope

        // Base guided variance epsilon (noise variance in [0..255]^2 units)
        val rawNoiseStd = when {
            effIso <= 150 -> 7.0f
            effIso <= 320 -> 11.0f
            effIso <= 640 -> 15.5f
            effIso <= 1200 -> 21.0f
            else -> 26.5f
        }
        val noiseStd = (rawNoiseStd * lumaScale * (if (isNightMode) 1.28f else 1.08f)).coerceIn(5.0f, 32.0f)
        val baseEps = noiseStd * noiseStd
        val chromaEdgeThresh = (18f + (effIso / 40f) * chromaScale).coerceIn(18f, 52f)
        val runCoarseChroma = (effIso >= 160 || isNightMode)

        val cores = Runtime.getRuntime().availableProcessors().coerceIn(4, 6)
        val rowsPerBand = (h + cores - 1) / cores

        // v16.0 Zero-Lock Architecture: 1 contiguous read & 1 contiguous write -> all 8 CPU cores run 100% lock-free!
        val fullPixels = IntArray(w * h)
        bitmap.getPixels(fullPixels, 0, w, 0, 0, w, h)
        val outPixels = IntArray(w * h)

        val jobs = (0 until cores).map { band ->
            async(Dispatchers.Default) {
                val yStart = band * rowsPerBand
                val yEnd = min(h, yStart + rowsPerBand)
                if (yStart >= yEnd) return@async

                val readStart = max(0, yStart - 2)
                val readEnd = min(h, yEnd + 2)
                val readH = readEnd - readStart
                val srcBand = IntArray(w * readH)
                System.arraycopy(fullPixels, readStart * w, srcBand, 0, w * readH)

                val total = w * readH
                val yPlane = FloatArray(total)
                val cbPlane = FloatArray(total)
                val crPlane = FloatArray(total)

                for (i in 0 until total) {
                    val p = srcBand[i]
                    val r = ((p ushr 16) and 0xFF).toFloat()
                    val g = ((p ushr 8) and 0xFF).toFloat()
                    val b = (p and 0xFF).toFloat()
                    val luma = 0.299f * r + 0.587f * g + 0.114f * b
                    yPlane[i] = luma
                    cbPlane[i] = (b - luma) * 0.564f
                    crPlane[i] = (r - luma) * 0.713f
                }

                // Scale 2 (Half-res) Chroma Blotch Map for medium-frequency color noise removal
                var halfW = 0
                var halfH = 0
                var cbHalf: FloatArray? = null
                var crHalf: FloatArray? = null
                var yHalf: FloatArray? = null

                if (runCoarseChroma && w >= 32 && readH >= 6) {
                    halfW = w / 2
                    halfH = readH / 2
                    val halfTotal = halfW * halfH
                    val tmpCb = FloatArray(halfTotal)
                    val tmpCr = FloatArray(halfTotal)
                    val tmpY = FloatArray(halfTotal)
                    for (hy in 0 until halfH) {
                        val r0 = (hy * 2) * w
                        val r1 = r0 + w
                        val hOff = hy * halfW
                        for (hx in 0 until halfW) {
                            val x0 = hx * 2
                            val x1 = x0 + 1
                            tmpY[hOff + hx] = (yPlane[r0 + x0] + yPlane[r0 + x1] + yPlane[r1 + x0] + yPlane[r1 + x1]) * 0.25f
                            tmpCb[hOff + hx] = (cbPlane[r0 + x0] + cbPlane[r0 + x1] + cbPlane[r1 + x0] + cbPlane[r1 + x1]) * 0.25f
                            tmpCr[hOff + hx] = (crPlane[r0 + x0] + crPlane[r0 + x1] + crPlane[r1 + x0] + crPlane[r1 + x1]) * 0.25f
                        }
                    }

                    // 3x3 edge-aware bilateral pass on half-res Cb/Cr (effective 6x6 blotch footprint!)
                    val filtCb = FloatArray(halfTotal)
                    val filtCr = FloatArray(halfTotal)
                    val halfThresh = chromaEdgeThresh * 1.15f
                    for (hy in 0 until halfH) {
                        val hRow = hy * halfW
                        val hUp = max(0, hy - 1) * halfW
                        val hDn = min(halfH - 1, hy + 1) * halfW
                        for (hx in 0 until halfW) {
                            val idx = hRow + hx
                            val cy = tmpY[idx]
                            var sCb = tmpCb[idx] * 2.0f
                            var sCr = tmpCr[idx] * 2.0f
                            var sW = 2.0f

                            val xl = max(0, hx - 1)
                            val xr = min(halfW - 1, hx + 1)
                            val n0 = hRow + xl
                            val n1 = hRow + xr
                            val n2 = hUp + hx
                            val n3 = hDn + hx
                            val n4 = hUp + xl
                            val n5 = hUp + xr
                            val n6 = hDn + xl
                            val n7 = hDn + xr

                            if (abs(tmpY[n0] - cy) < halfThresh) { sCb += tmpCb[n0]; sCr += tmpCr[n0]; sW += 1f }
                            if (abs(tmpY[n1] - cy) < halfThresh) { sCb += tmpCb[n1]; sCr += tmpCr[n1]; sW += 1f }
                            if (abs(tmpY[n2] - cy) < halfThresh) { sCb += tmpCb[n2]; sCr += tmpCr[n2]; sW += 1f }
                            if (abs(tmpY[n3] - cy) < halfThresh) { sCb += tmpCb[n3]; sCr += tmpCr[n3]; sW += 1f }
                            if (abs(tmpY[n4] - cy) < halfThresh) { sCb += tmpCb[n4] * 0.7f; sCr += tmpCr[n4] * 0.7f; sW += 0.7f }
                            if (abs(tmpY[n5] - cy) < halfThresh) { sCb += tmpCb[n5] * 0.7f; sCr += tmpCr[n5] * 0.7f; sW += 0.7f }
                            if (abs(tmpY[n6] - cy) < halfThresh) { sCb += tmpCb[n6] * 0.7f; sCr += tmpCr[n6] * 0.7f; sW += 0.7f }
                            if (abs(tmpY[n7] - cy) < halfThresh) { sCb += tmpCb[n7] * 0.7f; sCr += tmpCr[n7] * 0.7f; sW += 0.7f }

                            filtCb[idx] = sCb / sW
                            filtCr[idx] = sCr / sW
                        }
                    }
                    cbHalf = filtCb
                    crHalf = filtCr
                    yHalf = tmpY
                }

                val outBandH = yEnd - yStart
                val outBand = IntArray(w * outBandH)
                val coarseBlend = if (isNightMode) 0.68f else if (effIso >= 400) 0.55f else 0.35f

                for (y in yStart until yEnd) {
                    val ly = y - readStart
                    val rowC = ly * w
                    val rowU = max(0, ly - 1) * w
                    val rowD = min(readH - 1, ly + 1) * w
                    val rowU2 = max(0, ly - 2) * w
                    val rowD2 = min(readH - 1, ly + 2) * w
                    val outOff = (y - yStart) * w
                    val hy = if (halfH > 0) (ly / 2).coerceIn(0, halfH - 1) else 0
                    val hRow = hy * halfW

                    outBand[outOff] = srcBand[rowC]
                    outBand[outOff + w - 1] = srcBand[rowC + w - 1]

                    for (x in 1 until w - 1) {
                        val idx = rowC + x
                        val cy = yPlane[idx]

                        // 1. Exact 3x3 Guided Filter on Luminance (Y)
                        val y0 = yPlane[rowU + x - 1]
                        val y1 = yPlane[rowU + x]
                        val y2 = yPlane[rowU + x + 1]
                        val y3 = yPlane[rowC + x - 1]
                        val y5 = yPlane[rowC + x + 1]
                        val y6 = yPlane[rowD + x - 1]
                        val y7 = yPlane[rowD + x]
                        val y8 = yPlane[rowD + x + 1]

                        val xl2 = max(0, x - 2)
                        val xr2 = min(w - 1, x + 2)
                        val yL2 = yPlane[rowC + xl2]
                        val yR2 = yPlane[rowC + xr2]
                        val yU2 = yPlane[rowU2 + x]
                        val yD2 = yPlane[rowD2 + x]
                        // 13-tap 5x5 star-box Guided Filter: stronger flat-area denoising with razor-sharp edge preservation!
                        val meanY = (y0 + y1 + y2 + y3 + cy + y5 + y6 + y7 + y8 + yL2 + yR2 + yU2 + yD2) * (1f / 13f)
                        val meanY2 = (y0 * y0 + y1 * y1 + y2 * y2 + y3 * y3 + cy * cy + y5 * y5 + y6 * y6 + y7 * y7 + y8 * y8 +
                            yL2 * yL2 + yR2 * yR2 + yU2 * yU2 + yD2 * yD2) * (1f / 13f)
                        val localVar = (meanY2 - meanY * meanY).coerceAtLeast(0f)

                        // Shadow-adaptive + Depth-Guided noise variance (v22.0):
                        // Background (fg -> 0) gets +55% cleaner denoising; foreground subject (fg -> 1) stays razor-sharp!
                        val depthFactor = if (depthMap != null) {
                            val dmY = (y * depthMap.height) / h
                            val dmX = (x * depthMap.width) / w
                            val fg = depthMap.foregroundConfidence[(dmY * depthMap.width + dmX).coerceIn(0, depthMap.foregroundConfidence.lastIndex)]
                            // fg = 1.0 -> 0.85x (crisp subject); fg = 0.0 -> 1.55x (ultra-clean background!)
                            1.55f - 0.70f * fg
                        } else 1.0f

                        val darkness = (1f - meanY / 255f).coerceIn(0f, 1f)
                        val adaptiveEps = baseEps * depthFactor * (1f + 0.95f * darkness * darkness)
                        val a = localVar / (localVar + adaptiveEps)
                        val cleanY = a * cy + (1f - a) * meanY

                        // 2. Full-Res Impulse-Guarded Edge-Preserving Chroma Filter + Guided Coarse Blotch Fusion
                        val cbC = cbPlane[idx]; val crC = crPlane[idx]
                        val cbL = cbPlane[rowC + x - 1]; val crL = crPlane[rowC + x - 1]
                        val cbR = cbPlane[rowC + x + 1]; val crR = crPlane[rowC + x + 1]
                        val cbU = cbPlane[rowU + x]; val crU = crPlane[rowU + x]
                        val cbD = cbPlane[rowD + x]; val crD = crPlane[rowD + x]

                        // Impulse despike: if center chroma deviates sharply from its 4 neighbors (red/green dot), clamp to neighbor avg!
                        val nbCb = (cbL + cbR + cbU + cbD) * 0.25f
                        val nbCr = (crL + crR + crU + crD) * 0.25f
                        val safeCbC = if (abs(cbC - nbCb) > 10f) nbCb else cbC
                        val safeCrC = if (abs(crC - nbCr) > 10f) nbCr else crC

                        var cbSum = safeCbC * 2.0f
                        var crSum = safeCrC * 2.0f
                        var cW = 2.0f

                        if (abs(y3 - cy) < chromaEdgeThresh) { cbSum += cbL; crSum += crL; cW += 1f }
                        if (abs(y5 - cy) < chromaEdgeThresh) { cbSum += cbR; crSum += crR; cW += 1f }
                        if (abs(y1 - cy) < chromaEdgeThresh) { cbSum += cbU; crSum += crU; cW += 1f }
                        if (abs(y7 - cy) < chromaEdgeThresh) { cbSum += cbD; crSum += crD; cW += 1f }

                        var cleanCb = cbSum / cW
                        var cleanCr = crSum / cW

                        if (cbHalf != null && crHalf != null && yHalf != null) {
                            val hx = (x / 2).coerceIn(0, halfW - 1)
                            val hIdx = hRow + hx
                            // Only fuse coarse chroma if local luminance matches half-res luminance (zero color bleed!)
                            if (abs(yHalf[hIdx] - cy) < chromaEdgeThresh) {
                                cleanCb = cleanCb * (1f - coarseBlend) + cbHalf[hIdx] * coarseBlend
                                cleanCr = cleanCr * (1f - coarseBlend) + crHalf[hIdx] * coarseBlend
                            }
                        }

                        val nr = (cleanY + 1.402f * cleanCr).toInt().coerceIn(0, 255)
                        val ng = (cleanY - 0.344136f * cleanCb - 0.714136f * cleanCr).toInt().coerceIn(0, 255)
                        val nb = (cleanY + 1.772f * cleanCb).toInt().coerceIn(0, 255)
                        outBand[outOff + x] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
                    }

                }
                System.arraycopy(outBand, 0, outPixels, yStart * w, w * outBandH)
            }
        }
        jobs.awaitAll()
        bitmap.setPixels(outPixels, 0, w, 0, 0, w, h)
    }
}
