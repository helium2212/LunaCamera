package com.lunacamera.app.hardware

/**
 * Per-sensor hardware calibration profile.
 * Separately tunes denoising, sharpening (CAS), dehaze/clarity, HDR highlight bracketing,
 * and Canon/Insta360 Luna Ultra color matrices for every individual physical sensor on:
 * - Google Pixel 7a: Sony IMX787 (1/1.73", 0.8um, f/1.89, OIS), Sony IMX712 UW (1/3.06", 1.12um, f/2.2), Sony IMX712 Front (13MP)
 * - vivo iQOO Z10x 5G: Samsung ISOCELL S5KJN1 (1/2.76", 0.64um, f/1.8, gyro-EIS), 8MP Front (f/2.05)
 */
data class SensorTuningProfile(
    val sensorIdLabel: String,
    val allowMultiFrameMerge: Boolean,
    val lumaDenoiseScale: Float,
    val chromaDenoiseScale: Float,
    val photoSharpenScale: Float,
    val clarityScale: Float,
    val dehazeScale: Float,
    val canonWarmthBias: Float,
    val hdrUnderExposureEv: Float,
    val videoCasScale: Float,
    val videoShadowLift: Float,
    val videoHighlightRollBoost: Float
) {
    companion object {
        fun resolve(
            profile: DeviceProfile,
            isFrontCamera: Boolean,
            isUltraWide: Boolean
        ): SensorTuningProfile {
            return when (profile.tier) {
                SupportedHardwareTier.GOOGLE_PIXEL_7A -> when {
                    isFrontCamera -> SensorTuningProfile(
                        sensorIdLabel = "Sony IMX712 Front 13MP (1/3.06 inch f/2.2)",
                        allowMultiFrameMerge = false,
                        lumaDenoiseScale = 0.78f,
                        chromaDenoiseScale = 1.18f,
                        photoSharpenScale = 0.76f, // Gentle on portrait skin
                        clarityScale = 0.85f,
                        dehazeScale = 0.90f,
                        canonWarmthBias = 1.05f,
                        hdrUnderExposureEv = 1.4f,
                        videoCasScale = 0.82f,
                        videoShadowLift = 0.14f,
                        videoHighlightRollBoost = 0.03f
                    )
                    isUltraWide -> SensorTuningProfile(
                        sensorIdLabel = "Sony IMX712 Ultra-Wide 13MP (1/3.06 inch f/2.2)",
                        allowMultiFrameMerge = false,
                        lumaDenoiseScale = 0.85f,
                        chromaDenoiseScale = 1.36f,
                        photoSharpenScale = 1.18f, // Crisp wide-angle edges matching IMX787
                        clarityScale = 1.15f,
                        dehazeScale = 1.12f, // Counter 120-deg wide lens glare
                        canonWarmthBias = 1.04f,
                        hdrUnderExposureEv = 1.6f,
                        videoCasScale = 1.15f,
                        videoShadowLift = 0.16f,
                        videoHighlightRollBoost = 0.05f
                    )
                    else -> SensorTuningProfile(
                        sensorIdLabel = "Sony IMX787 Main 64MP (1/1.73 inch 0.8µm f/1.89 OIS)",
                        allowMultiFrameMerge = true,
                        lumaDenoiseScale = 0.65f,
                        chromaDenoiseScale = 0.92f,
                        photoSharpenScale = 0.94f,
                        clarityScale = 1.02f,
                        dehazeScale = 0.98f,
                        canonWarmthBias = 1.03f,
                        hdrUnderExposureEv = 1.5f,
                        videoCasScale = 0.96f,
                        videoShadowLift = 0.13f,
                        videoHighlightRollBoost = 0.02f
                    )
                }

                SupportedHardwareTier.VIVO_IQOO_Z10X_CN -> when {
                    isFrontCamera -> SensorTuningProfile(
                        sensorIdLabel = "iQOO Z10x Front 8MP (f/2.05)",
                        allowMultiFrameMerge = false,
                        lumaDenoiseScale = 0.80f,
                        chromaDenoiseScale = 1.38f,
                        photoSharpenScale = 0.74f,
                        clarityScale = 0.88f,
                        dehazeScale = 0.95f,
                        canonWarmthBias = 1.07f,
                        hdrUnderExposureEv = 1.5f,
                        videoCasScale = 0.88f,
                        videoShadowLift = 0.18f,
                        videoHighlightRollBoost = 0.05f
                    )
                    else -> SensorTuningProfile(
                        sensorIdLabel = "Samsung ISOCELL S5KJN1 50MP (1/2.76 inch 0.64µm f/1.8)",
                        allowMultiFrameMerge = false,
                        lumaDenoiseScale = 0.82f,
                        chromaDenoiseScale = 1.48f,
                        photoSharpenScale = 1.14f,
                        clarityScale = 1.16f,
                        dehazeScale = 1.14f,
                        canonWarmthBias = 1.08f, // Counter MediaTek/OriginOS cool-cyan indoor WB cast
                        hdrUnderExposureEv = 1.75f, // Deeper -1.75 EV bracket to expand JN1 highlight headroom
                        videoCasScale = 1.18f, // Boost Dimensity 7300 video crispness
                        videoShadowLift = 0.20f,
                        videoHighlightRollBoost = 0.08f
                    )
                }

                SupportedHardwareTier.GENERIC_ANDROID -> SensorTuningProfile(
                    sensorIdLabel = if (isFrontCamera) "Front Camera Sensor" else "Main Camera Sensor",
                    allowMultiFrameMerge = false,
                    lumaDenoiseScale = 0.78f,
                    chromaDenoiseScale = 1.10f,
                    photoSharpenScale = 1.00f,
                    clarityScale = 1.00f,
                    dehazeScale = 1.00f,
                    canonWarmthBias = profile.canonWarmthBias,
                    hdrUnderExposureEv = 1.5f,
                    videoCasScale = 1.00f,
                    videoShadowLift = profile.lunaUltraShadowLift,
                    videoHighlightRollBoost = 0.03f
                )
            }
        }
    }
}
