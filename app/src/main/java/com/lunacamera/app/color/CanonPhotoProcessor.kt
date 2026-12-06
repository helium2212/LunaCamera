package com.lunacamera.app.color

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import androidx.exifinterface.media.ExifInterface
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Luna Camera v4.0 Computational Photography Engine.
 *
 * Inspired by flagship smartphone pipelines (Google Pixel HDR+, Apple Smart HDR, Vivo/iQOO MFNR):
 * 1. Multi-Frame Noise Reduction (MFNR) Burst Merge with per-pixel motion/ghost rejection.
 * 2. YCbCr Chroma-Only Denoising (eliminates ugly color noise while preserving fine luminance texture).
 * 3. Adaptive Black-Point Dehaze (removes lens haze/veiling glare for crystal-clear "trong trẻo" output).
 * 4. Edge-Aware Unsharp Mask & Micro-Contrast Clarity (sharpens real edges without amplifying flat noise).
 * 5. Canon EOS Color Science + Smart Local Tone-Mapping HDR + Offline ML Kit AI Portrait/Bokeh.
 */
object CanonPhotoProcessor {

    data class ProcessOptions(
        val style: PhotoColorStyle,
        val deviceWarmthBias: Float,
        val manualWbWarmthOffset: Float = 0f,
        val enableSmartHdr: Boolean = true,
        val hdrStrength: Float = 0.65f,
        val targetStandard12Mp: Boolean,
        val preserveUncroppedMaxRes: Boolean,
        val applyPortraitEnhancement: Boolean,
        val applyBokehBlur: Boolean,
        val bokehStrength: Float,
        val mirrorHorizontal: Boolean,
        val focusPointNormalizedX: Float = 0.5f,
        val focusPointNormalizedY: Float = 0.45f,
        val jpegQuality: Int = 96
    )

    private val aiSegmenter by lazy {
        val opts = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .build()
        Segmentation.getClient(opts)
    }

    suspend fun processBurst(frames: List<ByteArray>, options: ProcessOptions): ByteArray {
        if (frames.isEmpty()) return ByteArray(0)
        return try {
            processBurstInternal(frames, options)
        } catch (_: OutOfMemoryError) {
            System.gc()
            frames.first()
        } catch (_: Exception) {
            frames.first()
        }
    }

    suspend fun processJpeg(rawJpegBytes: ByteArray, options: ProcessOptions): ByteArray {
        return processBurst(listOf(rawJpegBytes), options)
    }

    private suspend fun processBurstInternal(frames: List<ByteArray>, options: ProcessOptions): ByteArray {
        val baseBytes = frames.first()
        val exifOrientation = runCatching {
            val exif = ExifInterface(ByteArrayInputStream(baseBytes))
            exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val decodeOpts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = true
        }
        var bitmap = BitmapFactory.decodeByteArray(baseBytes, 0, baseBytes.size, decodeOpts)
            ?: return baseBytes

        // Stage 0: Multi-Frame Noise Reduction (MFNR) Burst Merge (if 2..4 frames captured)
        if (frames.size > 1 && !options.preserveUncroppedMaxRes) {
            mergeBurstFramesInPlace(bitmap, frames.drop(1))
        }

        bitmap = orientAndMirrorMutable(bitmap, exifOrientation, options.mirrorHorizontal)

        if (options.targetStandard12Mp && !options.preserveUncroppedMaxRes) {
            val pixels = bitmap.width.toLong() * bitmap.height.toLong()
            if (pixels > 13_200_000L) {
                val scale = sqrt(12_000_000.0 / pixels.toDouble()).toFloat()
                val newW = (bitmap.width * scale).toInt().coerceAtLeast(1000)
                val newH = (bitmap.height * scale).toInt().coerceAtLeast(1000)
                val scaled = Bitmap.createScaledBitmap(bitmap, newW, newH, true)
                if (scaled !== bitmap) {
                    bitmap.recycle()
                    bitmap = ensureMutable(scaled)
                }
            }
        }

        // Stage 1: YCbCr Chroma-Only Denoising (kills color speckle, keeps luminance sharp)
        // Skip on 50MP/64MP to keep RAM & speed optimal
        if (!options.preserveUncroppedMaxRes) {
            applyChromaDenoiseParallel(bitmap)
        }

        // Stage 2: Native Skia Canon Color Matrix + Saturation
        applyNativeCanonMatrixInPlace(
            bitmap = bitmap,
            style = options.style,
            warmthBias = options.deviceWarmthBias,
            wbOffset = options.manualWbWarmthOffset,
            portraitBoost = options.applyPortraitEnhancement
        )

        // Stage 3: Adaptive Dehaze + Parallel Smart Local HDR + Canon Filmic LUT + Edge-Aware Sharpening
        applyParallelDehazeHdrCanonAndSharpen(
            bitmap = bitmap,
            style = options.style,
            portraitBoost = options.applyPortraitEnhancement,
            enableSmartHdr = options.enableSmartHdr,
            hdrStrength = options.hdrStrength,
            isMaxRes = options.preserveUncroppedMaxRes
        )

        // Stage 4: Offline AI Subject Segmentation Portrait / Optical Bokeh
        if (options.applyBokehBlur || options.applyPortraitEnhancement) {
            val strength = if (options.applyBokehBlur) {
                options.bokehStrength.coerceIn(0.28f, 1.0f)
            } else {
                (options.bokehStrength * 0.62f).coerceIn(0.24f, 0.70f)
            }
            applyAiOrOpticalBokehParallel(
                bitmap = bitmap,
                focusX = options.focusPointNormalizedX,
                focusY = options.focusPointNormalizedY,
                strength = strength,
                isPortraitStudio = options.applyPortraitEnhancement
            )
        }

        val out = ByteArrayOutputStream(baseBytes.size.coerceAtLeast(65536))
        bitmap.compress(Bitmap.CompressFormat.JPEG, options.jpegQuality, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    /**
     * Robust Motion-Aware Multi-Frame Stacking (MFNR):
     * Sequentially decodes each additional burst frame (1 at a time -> low peak RAM!)
     * and merges pixels that match the reference frame within a noise threshold,
     * rejecting moving objects or hand-shake ghosting automatically.
     */
    private suspend fun mergeBurstFramesInPlace(
        reference: Bitmap,
        extraFrames: List<ByteArray>
    ) = coroutineScope {
        val w = reference.width
        val h = reference.height
        val cores = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
        val rowsPerBand = (h + cores - 1) / cores

        var mergedCount = 1f
        for (frameBytes in extraFrames) {
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inMutable = false
            }
            val alt = runCatching {
                BitmapFactory.decodeByteArray(frameBytes, 0, frameBytes.size, opts)
            }.getOrNull() ?: continue

            if (alt.width != w || alt.height != h) {
                alt.recycle()
                continue
            }

            val baseWeight = mergedCount
            val jobs = (0 until cores).map { band ->
                async(Dispatchers.Default) {
                    val yStart = band * rowsPerBand
                    val yEnd = min(h, yStart + rowsPerBand)
                    if (yStart >= yEnd) return@async

                    val refRow = IntArray(w)
                    val altRow = IntArray(w)
                    for (y in yStart until yEnd) {
                        synchronized(reference) {
                            reference.getPixels(refRow, 0, w, 0, y, w, 1)
                        }
                        synchronized(alt) {
                            alt.getPixels(altRow, 0, w, 0, y, w, 1)
                        }
                        for (x in 0 until w) {
                            val rp = refRow[x]
                            val ap = altRow[x]
                            val rr = (rp ushr 16) and 0xFF
                            val rg = (rp ushr 8) and 0xFF
                            val rb = rp and 0xFF

                            val ar = (ap ushr 16) and 0xFF
                            val ag = (ap ushr 8) and 0xFF
                            val ab = ap and 0xFF

                            // Robust motion/ghost rejection:
                            // Small diff (< 26) -> pure sensor noise -> merge with full weight 1.0
                            // Medium diff (26..58) -> falloff weight
                            // Large diff (> 58) -> motion/shake -> reject (weight 0.0) to keep image razor sharp!
                            val diff = max(abs(rr - ar), max(abs(rg - ag), abs(rb - ab)))
                            if (diff < 58) {
                                val wAlt = if (diff <= 26) 1.0f else (58 - diff) / 32.0f
                                val invSum = 1f / (baseWeight + wAlt)
                                val nr = ((rr * baseWeight + ar * wAlt) * invSum + 0.5f).toInt().coerceIn(0, 255)
                                val ng = ((rg * baseWeight + ag * wAlt) * invSum + 0.5f).toInt().coerceIn(0, 255)
                                val nb = ((rb * baseWeight + ab * wAlt) * invSum + 0.5f).toInt().coerceIn(0, 255)
                                refRow[x] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
                            }
                        }
                        synchronized(reference) {
                            reference.setPixels(refRow, 0, w, 0, y, w, 1)
                        }
                    }
                }
            }
            jobs.awaitAll()
            alt.recycle()
            mergedCount += 1f
        }
    }

    /**
     * Fast YCbCr Chroma-Only Denoising:
     * Smooths horizontal & vertical color noise (Cb/Cr) using a 5-tap edge-preserving filter
     * while leaving Luminance (Y) 100% untouched -> clean, smooth shadows with zero blurriness!
     */
    private suspend fun applyChromaDenoiseParallel(bitmap: Bitmap) = coroutineScope {
        val w = bitmap.width
        val h = bitmap.height
        val cores = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
        val rowsPerBand = (h + cores - 1) / cores

        val jobs = (0 until cores).map { band ->
            async(Dispatchers.Default) {
                val yStart = band * rowsPerBand
                val yEnd = min(h, yStart + rowsPerBand)
                if (yStart >= yEnd) return@async

                val row = IntArray(w)
                val yArr = FloatArray(w)
                val cbArr = FloatArray(w)
                val crArr = FloatArray(w)

                for (y in yStart until yEnd) {
                    synchronized(bitmap) {
                        bitmap.getPixels(row, 0, w, 0, y, w, 1)
                    }
                    for (x in 0 until w) {
                        val p = row[x]
                        val r = ((p ushr 16) and 0xFF).toFloat()
                        val g = ((p ushr 8) and 0xFF).toFloat()
                        val b = (p and 0xFF).toFloat()
                        val luma = 0.299f * r + 0.587f * g + 0.114f * b
                        yArr[x] = luma
                        cbArr[x] = (b - luma) * 0.564f
                        crArr[x] = (r - luma) * 0.713f
                    }

                    for (x in 2 until w - 2) {
                        val cy = yArr[x]
                        var cbSum = cbArr[x] * 2f
                        var crSum = crArr[x] * 2f
                        var wSum = 2f

                        for (dx in -2..2) {
                            if (dx == 0) continue
                            val nx = x + dx
                            // Only average chroma from neighbors with similar luminance (prevents color bleeding across edges)
                            if (abs(yArr[nx] - cy) < 22f) {
                                cbSum += cbArr[nx]
                                crSum += crArr[nx]
                                wSum += 1f
                            }
                        }

                        val fCb = cbSum / wSum
                        val fCr = crSum / wSum
                        val nr = (cy + 1.402f * fCr).toInt().coerceIn(0, 255)
                        val ng = (cy - 0.344136f * fCb - 0.714136f * fCr).toInt().coerceIn(0, 255)
                        val nb = (cy + 1.772f * fCb).toInt().coerceIn(0, 255)
                        row[x] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
                    }

                    synchronized(bitmap) {
                        bitmap.setPixels(row, 0, w, 0, y, w, 1)
                    }
                }
            }
        }
        jobs.awaitAll()
    }

    private fun ensureMutable(bmp: Bitmap): Bitmap {
        if (bmp.isMutable) return bmp
        val copy = bmp.copy(Bitmap.Config.ARGB_8888, true)
        bmp.recycle()
        return copy
    }

    private fun orientAndMirrorMutable(src: Bitmap, orientation: Int, mirror: Boolean): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        }
        if (mirror) {
            matrix.postScale(-1f, 1f)
        }
        if (matrix.isIdentity) return ensureMutable(src)
        val transformed = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
        if (transformed !== src) src.recycle()
        return ensureMutable(transformed)
    }

    private fun applyNativeCanonMatrixInPlace(
        bitmap: Bitmap,
        style: PhotoColorStyle,
        warmthBias: Float,
        wbOffset: Float,
        portraitBoost: Boolean
    ) {
        val effectiveWarmth = (warmthBias + wbOffset).coerceIn(0.88f, 1.24f)
        val rGain = (1.032f * effectiveWarmth).coerceIn(0.96f, 1.12f)
        val gGain = if (portraitBoost) 0.992f else 0.998f
        val bGain = (0.970f / effectiveWarmth).coerceIn(0.88f, 1.06f)

        val canonArray = when (style) {
            PhotoColorStyle.CANON_PORTRAIT -> floatArrayOf(
                rGain * 1.02f, 0.020f, -0.012f, 0f, 2.5f,
                -0.010f, gGain * 1.00f, 0.010f, 0f, 1.0f,
                0.014f, -0.016f, bGain * 1.01f, 0f, 1.2f,
                0f, 0f, 0f, 1f, 0f
            )
            PhotoColorStyle.CANON_FAITHFUL -> floatArrayOf(
                1.014f * (1f + wbOffset * 0.5f), 0.008f, -0.006f, 0f, 0.5f,
                -0.005f, 1.002f, 0.005f, 0f, 0.2f,
                0.005f, -0.008f, 0.992f * (1f - wbOffset * 0.5f), 0f, 0.2f,
                0f, 0f, 0f, 1f, 0f
            )
            PhotoColorStyle.CANON_STANDARD -> floatArrayOf(
                rGain * 1.028f, 0.018f, -0.018f, 0f, 1.8f,
                -0.015f, gGain * 1.008f, 0.015f, 0f, 0.4f,
                0.011f, -0.020f, bGain * 1.022f, 0f, 0.8f,
                0f, 0f, 0f, 1f, 0f
            )
        }

        val cm = ColorMatrix(canonArray)
        val satBoost = when (style) {
            PhotoColorStyle.CANON_STANDARD -> 1.08f
            PhotoColorStyle.CANON_PORTRAIT -> 1.05f
            PhotoColorStyle.CANON_FAITHFUL -> 1.01f
        }
        cm.postConcat(ColorMatrix().apply { setSaturation(satBoost) })

        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(cm)
        }
        canvas.drawBitmap(bitmap, 0f, 0f, paint)
    }

    /**
     * Combined Crystal-Clear Dehaze + Smart Multi-Scale Local HDR + Canon Filmic LUT +
     * Edge-Aware Micro-Contrast & Fine Unsharp Mask.
     */
    private suspend fun applyParallelDehazeHdrCanonAndSharpen(
        bitmap: Bitmap,
        style: PhotoColorStyle,
        portraitBoost: Boolean,
        enableSmartHdr: Boolean,
        hdrStrength: Float,
        isMaxRes: Boolean
    ) = coroutineScope {
        val w = bitmap.width
        val h = bitmap.height

        // Build tiny 96px proxy for BOTH Adaptive Black-Point Dehaze histogram AND Smart Local HDR map
        val hdrMapW = 96
        val hdrMapH = (h * 96 / w).coerceIn(48, 160)
        val small = Bitmap.createScaledBitmap(bitmap, hdrMapW, hdrMapH, true)
        val smallPix = IntArray(hdrMapW * hdrMapH)
        small.getPixels(smallPix, 0, hdrMapW, 0, 0, hdrMapW, hdrMapH)

        // Compute 1.5% dark-floor percentile to strip optical lens haze ("trong trẻo" clarity!)
        val hist = IntArray(256)
        for (p in smallPix) {
            val luma = (((p ushr 16) and 0xFF) * 77 + ((p ushr 8) and 0xFF) * 150 + (p and 0xFF) * 29) ushr 8
            hist[luma.coerceIn(0, 255)]++
        }
        val targetDarkCount = (smallPix.size * 0.015f).toInt().coerceAtLeast(1)
        var acc = 0
        var blackFloor = 0
        for (i in 0..42) { // cap at 42 so bright high-key scenes never get over-darkened
            acc += hist[i]
            if (acc >= targetDarkCount) {
                blackFloor = i
                break
            }
        }
        // Gently pull black floor down by 65% of measured haze for clean, deep, crystal-clear blacks
        val dehazeBlackPoint = (blackFloor * 0.65f) / 255f
        val dehazeScale = 1f / (1f - dehazeBlackPoint).coerceAtLeast(0.82f)

        var hdrLumaMap: FloatArray? = null
        if (enableSmartHdr && hdrStrength > 0.05f) {
            val blurred = fastBoxBlurSmall(small, radius = 3)
            val bPix = IntArray(hdrMapW * hdrMapH)
            blurred.getPixels(bPix, 0, hdrMapW, 0, 0, hdrMapW, hdrMapH)
            blurred.recycle()
            val lumaArr = FloatArray(hdrMapW * hdrMapH)
            for (i in bPix.indices) {
                val p = bPix[i]
                val r = (p ushr 16) and 0xFF
                val g = (p ushr 8) and 0xFF
                val b = p and 0xFF
                lumaArr[i] = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
            }
            hdrLumaMap = lumaArr
        }
        small.recycle()

        val contrastStrength = when (style) {
            PhotoColorStyle.CANON_STANDARD -> 0.16f
            PhotoColorStyle.CANON_PORTRAIT -> 0.11f
            PhotoColorStyle.CANON_FAITHFUL -> 0.07f
        }

        // Precompute fused Dehaze + Canon Filmic S-Curve LUT
        val lutR = IntArray(256)
        val lutG = IntArray(256)
        val lutB = IntArray(256)
        for (i in 0..255) {
            val rawX = i / 255f
            val x = ((rawX - dehazeBlackPoint) * dehazeScale).coerceIn(0f, 1f)
            val sCurve = x + contrastStrength * (x * (1f - x) * (2f * x - 1f))
            val rolled = if (sCurve > 0.78f) {
                0.78f + (1f - 0.78f) * (1f - exp(-((sCurve - 0.78f) / 0.24f).toDouble()).toFloat())
            } else {
                sCurve
            }
            val rVal = (rolled + 0.008f * x * (1f - x)).coerceIn(0f, 1f)
            val gVal = (rolled + (if (portraitBoost) 0.003f else 0.0f) * x * (1f - x)).coerceIn(0f, 1f)
            val bVal = (rolled - 0.005f * x * (1f - x) + 0.004f * (1f - x).pow(2)).coerceIn(0f, 1f)

            lutR[i] = (rVal * 255f + 0.5f).toInt().coerceIn(0, 255)
            lutG[i] = (gVal * 255f + 0.5f).toInt().coerceIn(0, 255)
            lutB[i] = (bVal * 255f + 0.5f).toInt().coerceIn(0, 255)
        }

        val cores = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
        val rowsPerBand = (h + cores - 1) / cores
        val shadowGain = 0.38f * hdrStrength
        val highlightCompress = 0.28f * hdrStrength
        val sharpenAmount = if (portraitBoost) 0.28f else if (isMaxRes) 0.35f else 0.48f

        val jobs = (0 until cores).map { band ->
            async(Dispatchers.Default) {
                val yStart = band * rowsPerBand
                val yEnd = min(h, yStart + rowsPerBand)
                if (yStart >= yEnd) return@async

                val prevRow = IntArray(w)
                val currRow = IntArray(w)
                val nextRow = IntArray(w)
                val outRow = IntArray(w)
                val map = hdrLumaMap

                for (y in yStart until yEnd) {
                    val yPrev = max(0, y - 1)
                    val yNext = min(h - 1, y + 1)
                    synchronized(bitmap) {
                        bitmap.getPixels(prevRow, 0, w, 0, yPrev, w, 1)
                        bitmap.getPixels(currRow, 0, w, 0, y, w, 1)
                        bitmap.getPixels(nextRow, 0, w, 0, yNext, w, 1)
                    }

                    val my = if (map != null) (y * (hdrMapH - 1)) / h else 0
                    val mapRowOff = my * hdrMapW

                    for (x in 0 until w) {
                        val p = currRow[x]
                        var r = (p ushr 16) and 0xFF
                        var g = (p ushr 8) and 0xFF
                        var b = p and 0xFF

                        // 1. Edge-Aware Unsharp Mask (sharpens real edges & fine details, ignores flat noise!)
                        if (x in 1 until w - 1) {
                            val pl = currRow[x - 1]
                            val pr = currRow[x + 1]
                            val pu = prevRow[x]
                            val pd = nextRow[x]

                            val cLuma = (r * 77 + g * 150 + b * 29) ushr 8
                            val avgLuma = (
                                (((pl ushr 16) and 0xFF) * 77 + ((pl ushr 8) and 0xFF) * 150 + (pl and 0xFF) * 29) +
                                (((pr ushr 16) and 0xFF) * 77 + ((pr ushr 8) and 0xFF) * 150 + (pr and 0xFF) * 29) +
                                (((pu ushr 16) and 0xFF) * 77 + ((pu ushr 8) and 0xFF) * 150 + (pu and 0xFF) * 29) +
                                (((pd ushr 16) and 0xFF) * 77 + ((pd ushr 8) and 0xFF) * 150 + (pd and 0xFF) * 29)
                            ) ushr 10

                            val detail = cLuma - avgLuma
                            val absDetail = abs(detail)
                            // Threshold = 6 prevents flat-area sensor noise from being sharpened!
                            if (absDetail in 6..64) {
                                val delta = (detail * sharpenAmount).toInt().coerceIn(-22, 22)
                                r = (r + delta).coerceIn(0, 255)
                                g = (g + delta).coerceIn(0, 255)
                                b = (b + delta).coerceIn(0, 255)
                            }
                        }

                        // 2. Smart Local Tone-Mapping HDR
                        if (map != null) {
                            val mx = (x * (hdrMapW - 1)) / w
                            val localLuma = map[mapRowOff + mx]
                            val gain = if (localLuma < 0.48f) {
                                1f + shadowGain * ((0.48f - localLuma) / 0.48f).pow(1.6f)
                            } else if (localLuma > 0.68f) {
                                1f - highlightCompress * ((localLuma - 0.68f) / 0.32f).pow(1.4f)
                            } else {
                                1f
                            }
                            if (gain != 1f) {
                                r = (r * gain).toInt().coerceIn(0, 255)
                                g = (g * gain).toInt().coerceIn(0, 255)
                                b = (b * gain).toInt().coerceIn(0, 255)
                            }
                        }

                        // 3. Fused Dehaze + Canon Filmic LUT + Selective Skin/Emerald polish
                        var nr = lutR[r]
                        var ng = lutG[g]
                        var nb = lutB[b]
                        if (nr > 90 && nr > ng + 12 && ng > nb + 8) {
                            nr = min(255, nr + 3)
                            nb = min(255, nb + 1)
                        } else if (ng > nr + 14 && ng > nb + 14) {
                            ng = max(0, ng - 3)
                            nb = min(255, nb + 4)
                        }
                        outRow[x] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
                    }

                    synchronized(bitmap) {
                        bitmap.setPixels(outRow, 0, w, 0, y, w, 1)
                    }
                }
            }
        }
        jobs.awaitAll()
    }

    private fun computeAiSubjectMask(bitmap: Bitmap): Triple<Int, Int, FloatArray>? {
        val maxSide = 448
        val scale = maxSide.toFloat() / max(bitmap.width, bitmap.height).toFloat()
        val proxyW = (bitmap.width * scale).toInt().coerceAtLeast(64)
        val proxyH = (bitmap.height * scale).toInt().coerceAtLeast(64)
        val proxy = Bitmap.createScaledBitmap(bitmap, proxyW, proxyH, true)

        return try {
            val input = InputImage.fromBitmap(proxy, 0)
            val mask = Tasks.await(aiSegmenter.process(input), 2200L, TimeUnit.MILLISECONDS)
            val mw = mask.width
            val mh = mask.height
            val buf = mask.buffer
            buf.rewind()
            val total = mw * mh
            val conf = FloatArray(total)
            var fgCount = 0
            for (i in 0 until total) {
                val v = buf.float.coerceIn(0f, 1f)
                conf[i] = v
                if (v > 0.55f) fgCount++
            }
            val coverage = fgCount.toFloat() / total.toFloat()
            if (coverage in 0.03f..0.94f) Triple(mw, mh, conf) else null
        } catch (_: Exception) {
            null
        } finally {
            if (proxy !== bitmap) proxy.recycle()
        }
    }

    private suspend fun applyAiOrOpticalBokehParallel(
        bitmap: Bitmap,
        focusX: Float,
        focusY: Float,
        strength: Float,
        isPortraitStudio: Boolean
    ) = coroutineScope {
        val w = bitmap.width
        val h = bitmap.height

        val aiMask = computeAiSubjectMask(bitmap)

        val downScale = (14 + (strength * 14f).toInt()).coerceIn(12, 30)
        val smallW = (w / downScale).coerceAtLeast(36)
        val smallH = (h / downScale).coerceAtLeast(36)
        val tiny = Bitmap.createScaledBitmap(bitmap, smallW, smallH, true)
        val blurredSmall = fastBoxBlurSmall(tiny, radius = 2, boostHighlights = true)
        tiny.recycle()

        val blurRefW = (w / 2).coerceAtLeast(64)
        val blurRefH = (h / 2).coerceAtLeast(64)
        val blurRef = Bitmap.createScaledBitmap(blurredSmall, blurRefW, blurRefH, true)
        blurredSmall.recycle()

        val cx = focusX.coerceIn(0.15f, 0.85f) * w
        val cy = focusY.coerceIn(0.15f, 0.85f) * h
        val rx = w * if (isPortraitStudio) 0.30f else 0.25f
        val ry = h * if (isPortraitStudio) 0.42f else 0.27f
        val centerPixel = bitmap.getPixel(cx.toInt().coerceIn(0, w - 1), cy.toInt().coerceIn(0, h - 1))
        val cR = Color.red(centerPixel)
        val cG = Color.green(centerPixel)
        val cB = Color.blue(centerPixel)

        val cores = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
        val rowsPerBand = (h + cores - 1) / cores

        val jobs = (0 until cores).map { band ->
            async(Dispatchers.Default) {
                val yStart = band * rowsPerBand
                val yEnd = min(h, yStart + rowsPerBand)
                if (yStart >= yEnd) return@async

                val srcRow = IntArray(w)
                val blurRow = IntArray(blurRefW)

                for (y in yStart until yEnd) {
                    synchronized(bitmap) {
                        bitmap.getPixels(srcRow, 0, w, 0, y, w, 1)
                    }
                    val by = (y * blurRefH / h).coerceIn(0, blurRefH - 1)
                    synchronized(blurRef) {
                        blurRef.getPixels(blurRow, 0, blurRefW, 0, by, blurRefW, 1)
                    }

                    val dy = (y - cy) / ry
                    val dy2 = dy * dy
                    val maskY = if (aiMask != null) (y.toFloat() / h.toFloat()) * (aiMask.second - 1) else 0f

                    for (x in 0 until w) {
                        var blurAlpha: Float
                        if (aiMask != null) {
                            val maskX = (x.toFloat() / w.toFloat()) * (aiMask.first - 1)
                            val fgConf = sampleMaskBilinear(aiMask.third, aiMask.first, aiMask.second, maskX, maskY)
                            val bgWeight = (1f - ((fgConf - 0.22f) / 0.56f).coerceIn(0f, 1f))
                            blurAlpha = (bgWeight * bgWeight * (3f - 2f * bgWeight)) * strength
                        } else {
                            val dx = (x - cx) / rx
                            val dist = sqrt(dx * dx + dy2)
                            blurAlpha = ((dist - 0.72f) / 0.92f).coerceIn(0f, 1f)
                            blurAlpha = blurAlpha * blurAlpha * (3f - 2f * blurAlpha) * strength
                            val sp = srcRow[x]
                            if (dist in 0.68f..1.25f) {
                                val colorDiff = abs(((sp ushr 16) and 0xFF) - cR) +
                                    abs(((sp ushr 8) and 0xFF) - cG) +
                                    abs((sp and 0xFF) - cB)
                                if (colorDiff < 85) blurAlpha *= 0.45f
                            }
                        }

                        if (blurAlpha <= 0.005f) continue

                        val sp = srcRow[x]
                        val sr = (sp ushr 16) and 0xFF
                        val sg = (sp ushr 8) and 0xFF
                        val sb = sp and 0xFF

                        val bx = (x * blurRefW / w).coerceIn(0, blurRefW - 1)
                        val bp = blurRow[bx]
                        val br = (bp ushr 16) and 0xFF
                        val bg = (bp ushr 8) and 0xFF
                        val bb = bp and 0xFF

                        val inv = 1f - blurAlpha
                        val bgDim = if (isPortraitStudio) 1f - (blurAlpha * 0.07f) else 1f
                        val fr = ((sr * inv + br * blurAlpha) * bgDim).toInt().coerceIn(0, 255)
                        val fg = ((sg * inv + bg * blurAlpha) * bgDim).toInt().coerceIn(0, 255)
                        val fb = ((sb * inv + bb * blurAlpha) * bgDim).toInt().coerceIn(0, 255)
                        srcRow[x] = (0xFF shl 24) or (fr shl 16) or (fg shl 8) or fb
                    }
                    synchronized(bitmap) {
                        bitmap.setPixels(srcRow, 0, w, 0, y, w, 1)
                    }
                }
            }
        }
        jobs.awaitAll()
        blurRef.recycle()
    }

    private fun sampleMaskBilinear(
        mask: FloatArray,
        mw: Int,
        mh: Int,
        fx: Float,
        fy: Float
    ): Float {
        val x0 = fx.toInt().coerceIn(0, mw - 1)
        val y0 = fy.toInt().coerceIn(0, mh - 1)
        val x1 = (x0 + 1).coerceAtMost(mw - 1)
        val y1 = (y0 + 1).coerceAtMost(mh - 1)
        val tx = (fx - x0).coerceIn(0f, 1f)
        val ty = (fy - y0).coerceIn(0f, 1f)

        val v00 = mask[y0 * mw + x0]
        val v10 = mask[y0 * mw + x1]
        val v01 = mask[y1 * mw + x0]
        val v11 = mask[y1 * mw + x1]

        val top = v00 + (v10 - v00) * tx
        val bot = v01 + (v11 - v01) * tx
        return top + (bot - top) * ty
    }

    private fun fastBoxBlurSmall(src: Bitmap, radius: Int, boostHighlights: Boolean = false): Bitmap {
        val w = src.width
        val h = src.height
        val pix = IntArray(w * h)
        src.getPixels(pix, 0, w, 0, 0, w, h)
        val tmp = IntArray(w * h)

        for (y in 0 until h) {
            val rowOff = y * w
            for (x in 0 until w) {
                var rAcc = 0f
                var gAcc = 0f
                var bAcc = 0f
                var wAcc = 0f
                for (dx in -radius..radius) {
                    val nx = (x + dx).coerceIn(0, w - 1)
                    val p = pix[rowOff + nx]
                    val r = (p ushr 16) and 0xFF
                    val g = (p ushr 8) and 0xFF
                    val b = p and 0xFF
                    val weight = if (boostHighlights && (r * 0.3f + g * 0.59f + b * 0.11f) > 210f) 1.38f else 1.0f
                    rAcc += r * weight
                    gAcc += g * weight
                    bAcc += b * weight
                    wAcc += weight
                }
                tmp[rowOff + x] = (0xFF shl 24) or
                    ((rAcc / wAcc).toInt().coerceIn(0, 255) shl 16) or
                    ((gAcc / wAcc).toInt().coerceIn(0, 255) shl 8) or
                    (bAcc / wAcc).toInt().coerceIn(0, 255)
            }
        }

        val out = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var rAcc = 0
                var gAcc = 0
                var bAcc = 0
                var count = 0
                for (dy in -radius..radius) {
                    val ny = (y + dy).coerceIn(0, h - 1)
                    val p = tmp[ny * w + x]
                    rAcc += (p ushr 16) and 0xFF
                    gAcc += (p ushr 8) and 0xFF
                    bAcc += p and 0xFF
                    count++
                }
                out[y * w + x] = (0xFF shl 24) or
                    ((rAcc / count) shl 16) or
                    ((gAcc / count) shl 8) or
                    (bAcc / count)
            }
        }

        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(out, 0, w, 0, 0, w, h)
        }
    }
}
