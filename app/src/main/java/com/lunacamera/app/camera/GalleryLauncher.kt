package com.lunacamera.app.camera

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import com.lunacamera.app.hardware.SupportedHardwareTier

/**
 * Device-specific default gallery launcher (v24.0):
 * - Google Pixel 7a: opens directly in Google Photos (`com.google.android.apps.photos`).
 * - vivo iQOO Z10x 5G (OriginOS 5): opens directly in Album (`com.vivo.gallery`, fallback `com.android.gallery3d`).
 * - Always falls back cleanly to system default viewer if the preferred app is unavailable.
 */
object GalleryLauncher {

    private const val PKG_GOOGLE_PHOTOS = "com.google.android.apps.photos"
    private const val PKG_VIVO_ALBUM = "com.vivo.gallery"
    private const val PKG_AOSP_GALLERY = "com.android.gallery3d"

    fun openMedia(context: Context, mediaUri: Uri?, tier: SupportedHardwareTier) {
        val preferredPackages = when (tier) {
            SupportedHardwareTier.GOOGLE_PIXEL_7A -> listOf(PKG_GOOGLE_PHOTOS)
            SupportedHardwareTier.VIVO_IQOO_Z10X_CN -> listOf(PKG_VIVO_ALBUM, PKG_AOSP_GALLERY)
            SupportedHardwareTier.GENERIC_ANDROID -> emptyList()
        }

        if (mediaUri != null) {
            val mimeType = runCatching { context.contentResolver.getType(mediaUri) }.getOrNull()
                ?: if (mediaUri.toString().contains("video")) "video/mp4" else "image/jpeg"

            for (pkg in preferredPackages) {
                val targeted = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(mediaUri, mimeType)
                    setPackage(pkg)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (tryLaunch(context, targeted)) return
            }

            // Generic fallback for the specific media URI
            val fallback = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(mediaUri, mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (tryLaunch(context, fallback)) return
        }

        // No recent URI yet (or URI launch failed): open the preferred Gallery app directly
        for (pkg in preferredPackages) {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (launchIntent != null && tryLaunch(context, launchIntent)) return

            val viewGallery = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*")
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (tryLaunch(context, viewGallery)) return
        }

        val genericGallery = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        tryLaunch(context, genericGallery)
    }

    private fun tryLaunch(context: Context, intent: Intent): Boolean {
        return try {
            if (intent.resolveActivity(context.packageManager) != null) {
                context.startActivity(intent)
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }
}
