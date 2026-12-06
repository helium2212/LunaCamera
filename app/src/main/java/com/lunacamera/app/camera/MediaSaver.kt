package com.lunacamera.app.camera

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import java.io.BufferedOutputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class PendingVideoTarget(
    val uri: Uri,
    val pfd: ParcelFileDescriptor
)

object MediaSaver {

    private const val RELATIVE_DIR = "DCIM/LunaCamera"

    private fun timestamp(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())

    /**
     * Zero-copy direct MediaStore photo save (eliminates temp cache file & second disk copy).
     */
    fun savePhotoJpeg(
        context: Context,
        jpegBytes: ByteArray,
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
            resolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                BufferedOutputStream(FileOutputStream(pfd.fileDescriptor), 131072).use { out ->
                    out.write(jpegBytes)
                    out.flush()
                }
                runCatching {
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
