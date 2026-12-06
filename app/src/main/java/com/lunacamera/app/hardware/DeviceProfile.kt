package com.lunacamera.app.hardware

import android.os.Build

enum class SupportedHardwareTier {
    GOOGLE_PIXEL_7A,
    VIVO_IQOO_Z10X_CN,
    GENERIC_ANDROID
}

/**
 * Deep hardware optimization profile tailored for:
 * - Google Pixel 7a (lynx / Tensor G2 / IMX787 64MP + IMX712 13MP Ultra-Wide + IMX712 13MP Front)
 * - vivo iQOO Z10x 5G China Version with OriginOS 5 (V2445A / MediaTek Dimensity 7300 / 50MP + 2MP Depth, NO Ultra-Wide)
 * - Generic Android fallback using runtime Camera2 probing
 */
data class DeviceProfile(
    val tier: SupportedHardwareTier,
    val displayName: String,
    val socName: String,
    val mainSensorName: String,
    val maxFullResMegapixels: Int,
    val standardPhotoMegapixels: Int,
    val hasUltraWideCamera: Boolean,
    val ultraWideZoomRatio: Float,
    val supports4k60Hardware: Boolean,
    val supports1080p60Hardware: Boolean,
    val preferHevcFor4k: Boolean,
    val videoBitrate4k60: Int,
    val videoBitrate4k30: Int,
    val videoBitrate1080p60: Int,
    val videoBitrate1080p30: Int,
    val audioSampleRateHz: Int,
    val audioBitrateBps: Int,
    val enableOisByDefault: Boolean,
    val enableEisByDefault: Boolean,
    val usePreviewStabilizationApi33: Boolean,
    val originOsEdgeModeWorkaround: Boolean,
    val skipAuxMonochromeDepthCameras: Boolean,
    val canonWarmthBias: Float,
    val lunaUltraShadowLift: Float
) {
    companion object {
        fun detect(): DeviceProfile {
            val manufacturer = Build.MANUFACTURER.orEmpty().lowercase()
            val brand = Build.BRAND.orEmpty().lowercase()
            val model = Build.MODEL.orEmpty().lowercase()
            val device = Build.DEVICE.orEmpty().lowercase()
            val product = Build.PRODUCT.orEmpty().lowercase()
            val hardware = Build.HARDWARE.orEmpty().lowercase()

            // Google Pixel 7a detection (codename: lynx)
            val isPixel7a = device == "lynx" ||
                product.contains("lynx") ||
                model.contains("pixel 7a")

            // vivo iQOO Z10x 5G China ver (V2445A / PD2445 / iQOO Z10x / OriginOS 5 / Dimensity 7300)
            val isIqooZ10x = model.contains("v2445") ||
                model.contains("z10x") ||
                device.contains("pd2445") ||
                product.contains("pd2445") ||
                ((manufacturer.contains("vivo") || brand.contains("iqoo")) &&
                    (model.contains("2445") || hardware.contains("mt6878")))

            return when {
                isPixel7a -> DeviceProfile(
                    tier = SupportedHardwareTier.GOOGLE_PIXEL_7A,
                    displayName = "Google Pixel 7a (Tensor G2 Pro)",
                    socName = "Google Tensor G2",
                    mainSensorName = "Sony IMX787 64MP + IMX712 13MP UW",
                    maxFullResMegapixels = 64,
                    standardPhotoMegapixels = 12,
                    hasUltraWideCamera = true,
                    ultraWideZoomRatio = 0.5f,
                    supports4k60Hardware = true,
                    supports1080p60Hardware = true,
                    preferHevcFor4k = true,
                    videoBitrate4k60 = 85_000_000,
                    videoBitrate4k30 = 55_000_000,
                    videoBitrate1080p60 = 32_000_000,
                    videoBitrate1080p30 = 20_000_000,
                    audioSampleRateHz = 48_000,
                    audioBitrateBps = 256_000,
                    enableOisByDefault = true,
                    enableEisByDefault = true,
                    usePreviewStabilizationApi33 = true,
                    originOsEdgeModeWorkaround = false,
                    skipAuxMonochromeDepthCameras = false,
                    canonWarmthBias = 1.04f,
                    lunaUltraShadowLift = 0.14f
                )

                isIqooZ10x -> DeviceProfile(
                    tier = SupportedHardwareTier.VIVO_IQOO_Z10X_CN,
                    displayName = "iQOO Z10x 5G CN (OriginOS 5)",
                    socName = "MediaTek Dimensity 7300 (MT6878)",
                    mainSensorName = "50MP f/1.8 Main + 2MP Depth (No UW)",
                    maxFullResMegapixels = 50,
                    standardPhotoMegapixels = 12,
                    hasUltraWideCamera = false,
                    ultraWideZoomRatio = 1.0f,
                    supports4k60Hardware = false,
                    supports1080p60Hardware = true,
                    preferHevcFor4k = true,
                    videoBitrate4k60 = 65_000_000,
                    videoBitrate4k30 = 48_000_000,
                    videoBitrate1080p60 = 28_000_000,
                    videoBitrate1080p30 = 18_000_000,
                    audioSampleRateHz = 48_000,
                    audioBitrateBps = 256_000,
                    enableOisByDefault = true,
                    enableEisByDefault = true,
                    usePreviewStabilizationApi33 = false,
                    originOsEdgeModeWorkaround = true,
                    skipAuxMonochromeDepthCameras = true,
                    canonWarmthBias = 1.07f,
                    lunaUltraShadowLift = 0.18f
                )

                else -> DeviceProfile(
                    tier = SupportedHardwareTier.GENERIC_ANDROID,
                    displayName = "${Build.MANUFACTURER} ${Build.MODEL}",
                    socName = Build.HARDWARE,
                    mainSensorName = "Camera2 Adaptive Sensor",
                    maxFullResMegapixels = 50,
                    standardPhotoMegapixels = 12,
                    hasUltraWideCamera = true,
                    ultraWideZoomRatio = 0.6f,
                    supports4k60Hardware = true,
                    supports1080p60Hardware = true,
                    preferHevcFor4k = true,
                    videoBitrate4k60 = 75_000_000,
                    videoBitrate4k30 = 50_000_000,
                    videoBitrate1080p60 = 28_000_000,
                    videoBitrate1080p30 = 18_000_000,
                    audioSampleRateHz = 48_000,
                    audioBitrateBps = 256_000,
                    enableOisByDefault = true,
                    enableEisByDefault = true,
                    usePreviewStabilizationApi33 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
                    originOsEdgeModeWorkaround = manufacturer.contains("vivo"),
                    skipAuxMonochromeDepthCameras = true,
                    canonWarmthBias = 1.03f,
                    lunaUltraShadowLift = 0.15f
                )
            }
        }
    }
}
