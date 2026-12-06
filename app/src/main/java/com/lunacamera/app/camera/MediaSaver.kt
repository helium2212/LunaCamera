package com.lunacamera.app.camera

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import java.io.BufferedOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class PendingVideoTarget(
    val uri: Uri,
    val pfd: ParcelFileDescriptor
)

object MediaSaver {

    private const val RELATIVE_DIR = "DCIM/LunaCamera"
    private const val IO_BUFFER_BYTES = 262_144 // 256KB aligned for UFS 3.1 flash

    private fun timestamp(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())

    /**
     * Ultra-fast Zero-Intermediate-Buffer Bitmap -> MediaStore direct JPEG save.
     * Fixes Android 14/15 & OriginOS 5 FUSE FileDescriptor close bug that caused save failures!
     */
    fun saveBitmapDirect(
        context: Context,
        bitmap: Bitmap,
        jpegQuality: Int,
        modeTag: String,
        colorProfileTag: String
    ): Uri? {
        val fileName = "LUNA_${modeTag}_${timestamp()}.jpg"
        val resolver = context.contentResolver

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_DIR)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }

        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            val outStream = resolver.openOutputStream(uri, "w")
                ?: throw IllegalStateException("Cannot open MediaStore output stream")
            BufferedOutputStream(outStream, IO_BUFFER_BYTES).use { bos ->
                val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(75, 100), bos)
                if (!ok) throw IllegalStateException("Bitmap.compress returned false")
                bos.flush()
            }

            // Safely attach EXIF on a fresh descriptor AFTER stream is closed; never fail photo save if EXIF throws!
            runCatching {
                resolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                    val exif = ExifInterface(pfd.fileDescriptor)
                    exif.setAttribute(ExifInterface.TAG_SOFTWARE, "Luna Camera ($colorProfileTag)")
                    exif.setAttribute(ExifInterface.TAG_USER_COMMENT, "Luna Camera - $modeTag - $colorProfileTag")
                    exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
                    exif.saveAttributes()
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            }
            uri
        } catch (_: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    /**
     * Rock-solid direct ByteArray -> MediaStore JPEG save (used for fallback / raw bytes).
     */
    fun savePhotoJpeg(
        context: Context,
        jpegBytes: ByteArray,
        modeTag: String,
        colorProfileTag: String
    ): Uri? {
        if (jpegBytes.isEmpty()) return null
        val fileName = "LUNA_${modeTag}_${timestamp()}.jpg"
        val resolver = context.contentResolver

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_DIR)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }

        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            val outStream = resolver.openOutputStream(uri, "w")
                ?: throw IllegalStateException("Cannot open MediaStore output stream")
            BufferedOutputStream(outStream, IO_BUFFER_BYTES).use { bos ->
                bos.write(jpegBytes)
                bos.flush()
            }

            runCatching {
                resolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                    val exif = ExifInterface(pfd.fileDescriptor)
                    exif.setAttribute(ExifInterface.TAG_SOFTWARE, "Luna Camera ($colorProfileTag)")
                    exif.setAttribute(ExifInterface.TAG_USER_COMMENT, "Luna Camera - $modeTag - $colorProfileTag")
                    exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
                    exif.saveAttributes()
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            }
            uri
        } catch (_: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    fun createVideoTarget(context: Context, qualityLabel: String): PendingVideoTarget? {
        val cleanTag = qualityLabel.replace(" ", "_")
        val fileName = "LUNA_VID_${cleanTag}_${timestamp()}.mp4"
        val resolver = context.contentResolver

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_DIR)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }

        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        val pfd = resolver.openFileDescriptor(uri, "rw") ?: run {
            resolver.delete(uri, null, null)
            return null
        }
        return PendingVideoTarget(uri, pfd)
    }

    fun finalizeVideoTarget(context: Context, target: PendingVideoTarget, keepFile: Boolean) {
        runCatching { target.pfd.close() }
        val resolver = context.contentResolver
        if (!keepFile) {
            runCatching { resolver.delete(target.uri, null, null) }
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            runCatching { resolver.update(target.uri, done, null, null) }
        }
    }

    fun queryLatestMediaUri(context: Context): Uri? {
        val projection = arrayOf(MediaStore.Images.Media._ID)
        val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"
        return runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                sortOrder
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(0)
                    Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id.toString())
                } else null
            }
        }.getOrNull()
    }
}
