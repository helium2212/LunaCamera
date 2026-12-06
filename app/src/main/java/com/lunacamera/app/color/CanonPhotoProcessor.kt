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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

object CanonPhotoProcessor {

    data class ProcessOptions(
        val style: PhotoColorStyle,
        val deviceWarmthBias: Float,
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

    fun processJpeg(rawJpegBytes: ByteArray, options: ProcessOptions): ByteArray {
        val exifOrientation = runCatching {
            val exif = ExifInterface(ByteArrayInputStream(rawJpegBytes))
            exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val decodeOpts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = false
        }
        var bitmap = BitmapFactory.decodeByteArray(rawJpegBytes, 0, rawJpegBytes.size, decodeOpts)
            ?: return rawJpegBytes

        bitmap = orientAndMirror(bitmap, exifOrientation, options.mirrorHorizontal)

        if (options.targetStandard12Mp && !options.preserveUncroppedMaxRes) {
            val pixels = bitmap.width.toLong() * bitmap.height.toLong()
            if (pixels > 13_200_000L) {
                val scale = sqrt(12_000_000.0 / pixels.toDouble()).toFloat()
                val newW = (bitmap.width * scale).toInt().coerceAtLeast(1000)
                val newH = (bitmap.height * scale).toInt().coerceAtLeast(1000)
                val scaled = Bitmap.createScaledBitmap(bitmap, newW, newH, true)
                if (scaled !== bitmap) {
                    bitmap.recycle()
                    bitmap = scaled
                }
            }
        }

        val graded = applyCanonColorScience(
            bitmap,
            options.style,
            options.deviceWarmthBias,
            options.applyPortraitEnhancement
        )
        if (graded !== bitmap) {
            bitmap.recycle()
            bitmap = graded
        }

        if (options.applyBokehBlur || options.applyPortraitEnhancement) {
            val strength = if (options.applyBokehBlur) {
                options.bokehStrength.coerceIn(0.25f, 1.0f)
            } else {
                (options.bokehStrength * 0.58f).coerceIn(0.22f, 0.65f)
            }
            val bokehBitmap = applyOpticalPortraitBokeh(
                source = bitmap,
                focusX = options.focusPointNormalizedX,
                focusY = options.focusPointNormalizedY,
                strength = strength,
                isPortraitStudio = options.applyPortraitEnhancement
            )
            if (bokehBitmap !== bitmap) {
                bitmap.recycle()
                bitmap = bokehBitmap
            }
        }

        val out = ByteArrayOutputStream(rawJpegBytes.size)
        bitmap.compress(Bitmap.CompressFormat.JPEG, options.jpegQuality, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    private fun orientAndMirror(src: Bitmap, orientation: Int, mirror: Boolean): Bitmap {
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
        if (matrix.isIdentity) return src
        val transformed = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
        if (transformed !== src) src.recycle()
        return transformed
    }

    private fun applyCanonColorScience(
        src: Bitmap,
        style: PhotoColorStyle,
        warmthBias: Float,
        portraitBoost: Boolean
    ): Bitmap {
        val w = src.width
        val h = src.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)

        val rGain = (1.035f * warmthBias).coerceIn(1.01f, 1.09f)
        val gGain = if (portraitBoost) 0.992f else 0.998f
        val bGain = (0.968f / warmthBias).coerceIn(0.92f, 0.99f)

        val canonMatrix = when (style) {
            PhotoColorStyle.CANON_PORTRAIT -> floatArrayOf(
                rGain * 1.02f, 0.022f, -0.014f, 0f, 3.5f,
                -0.012f, gGain * 1.00f, 0.012f, 0f, 1.5f,
                0.016f, -0.018f, bGain * 1.01f, 0f, 2.0f,
                0f, 0f, 0f, 1f, 0f
            )
            PhotoColorStyle.CANON_FAITHFUL -> floatArrayOf(
                1.015f, 0.008f, -0.006f, 0f, 1.0f,
                -0.005f, 1.002f, 0.005f, 0f, 0.5f,
                0.005f, -0.008f, 0.992f, 0f, 0.5f,
                0f, 0f, 0f, 1f, 0f
            )
            PhotoColorStyle.CANON_STANDARD -> floatArrayOf(
                rGain * 1.03f, 0.018f, -0.020f, 0f, 2.5f,
                -0.016f, gGain * 1.01f, 0.016f, 0f, 0.5f,
                0.012f, -0.022f, bGain * 1.025f, 0f, 1.0f,
                0f, 0f, 0f, 1f, 0f
            )
        }

        val cm = ColorMatrix(canonMatrix)
        val sat = ColorMatrix().apply {
            setSaturation(
                when (style) {
                    PhotoColorStyle.CANON_STANDARD -> 1.07f
                    PhotoColorStyle.CANON_PORTRAIT -> 1.04f
                    PhotoColorStyle.CANON_FAITHFUL -> 1.00f
                }
            )
        }
        cm.postConcat(sat)

        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(cm)
        }
        canvas.drawBitmap(src, 0f, 0f, paint)

        val lutR = IntArray(256)
        val lutG = IntArray(256)
        val lutB = IntArray(256)

        val contrastStrength = when (style) {
            PhotoColorStyle.CANON_STANDARD -> 0.14f
            PhotoColorStyle.CANON_PORTRAIT -> 0.09f
            PhotoColorStyle.CANON_FAITHFUL -> 0.05f
        }

        for (i in 0..255) {
            val x = i / 255f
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

        val rowPixels = IntArray(w)
        for (y in 0 until h) {
            out.getPixels(rowPixels, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val p = rowPixels[x]
                val r = lutR[(p ushr 16) and 0xFF]
                val g = lutG[(p ushr 8) and 0xFF]
                val b = lutB[p and 0xFF]
                var nr = r
                var ng = g
                var nb = b
                if (r > 90 && r > g + 12 && g > b + 8) {
                    nr = min(255, r + 3)
                    nb = min(255, b + 1)
                } else if (g > r + 14 && g > b + 14) {
                    ng = max(0, g - 3)
                    nb = min(255, b + 4)
                }
                rowPixels[x] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
            out.setPixels(rowPixels, 0, w, 0, y, w, 1)
        }

        return out
    }

    private fun applyOpticalPortraitBokeh(
        source: Bitmap,
        focusX: Float,
        focusY: Float,
        strength: Float,
        isPortraitStudio: Boolean
    ): Bitmap {
        val w = source.width
        val h = source.height

        val downScale = (12 + (strength * 14f).toInt()).coerceIn(10, 28)
        val smallW = (w / downScale).coerceAtLeast(32)
        val smallH = (h / downScale).coerceAtLeast(32)
        val tiny = Bitmap.createScaledBitmap(source, smallW, smallH, true)
        val blurredSmall = boxBlurPass(tiny, radius = 2)
        tiny.recycle()
        val blurredFull = Bitmap.createScaledBitmap(blurredSmall, w, h, true)
        blurredSmall.recycle()

        val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val srcRow = IntArray(w)
        val blurRow = IntArray(w)
        val outRow = IntArray(w)

        val cx = focusX.coerceIn(0.15f, 0.85f) * w
        val cy = focusY.coerceIn(0.15f, 0.85f) * h
        val rx = (w * if (isPortraitStudio) 0.30f else 0.25f)
        val ry = (h * if (isPortraitStudio) 0.42f else 0.27f)

        val centerPixel = source.getPixel(cx.toInt().coerceIn(0, w - 1), cy.toInt().coerceIn(0, h - 1))
        val cR = Color.red(centerPixel)
        val cG = Color.green(centerPixel)
        val cB = Color.blue(centerPixel)

        for (y in 0 until h) {
            source.getPixels(srcRow, 0, w, 0, y, w, 1)
            blurredFull.getPixels(blurRow, 0, w, 0, y, w, 1)
            val dy = (y - cy) / ry
            val dy2 = dy * dy

            for (x in 0 until w) {
                val dx = (x - cx) / rx
                val dist = sqrt(dx * dx + dy2)

                var blurAlpha = ((dist - 0.72f) / 0.92f).coerceIn(0f, 1f)
                blurAlpha = blurAlpha * blurAlpha * (3f - 2f * blurAlpha) * strength

                val sp = srcRow[x]
                val sr = (sp ushr 16) and 0xFF
                val sg = (sp ushr 8) and 0xFF
                val sb = sp and 0xFF

                if (dist in 0.68f..1.25f) {
                    val colorDiff = abs(sr - cR) + abs(sg - cG) + abs(sb - cB)
                    if (colorDiff < 85) {
                        blurAlpha *= 0.45f
                    }
                }

                val bp = blurRow[x]
                val br = (bp ushr 16) and 0xFF
                val bg = (bp ushr 8) and 0xFF
                val bb = bp and 0xFF

                val inv = 1f - blurAlpha
                val bgDim = if (isPortraitStudio) 1f - (blurAlpha * 0.08f) else 1f

                val fr = ((sr * inv + br * blurAlpha) * bgDim).toInt().coerceIn(0, 255)
                val fg = ((sg * inv + bg * blurAlpha) * bgDim).toInt().coerceIn(0, 255)
                val fb = ((sb * inv + bb * blurAlpha) * bgDim).toInt().coerceIn(0, 255)
                outRow[x] = (0xFF shl 24) or (fr shl 16) or (fg shl 8) or fb
            }
            result.setPixels(outRow, 0, w, 0, y, w, 1)
        }

        blurredFull.recycle()
        return result
    }

    private fun boxBlurPass(src: Bitmap, radius: Int): Bitmap {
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
                    val luma = (r * 0.3f + g * 0.59f + b * 0.11f)
                    val weight = if (luma > 210f) 1.35f else 1.0f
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
