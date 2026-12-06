package com.lunacamera.app.hardware

/**
 * Per-sensor hardware calibration profile (v21.0 — Dedicated Samsung ISOCELL JN1 & Sony IMX787 Tuning).
 *
 * Physical sensor calibration:
 * - Google Pixel 7a:
 *     * Main: Sony IMX787 64MP (1/1.73 inch, 0.8um / 1.6um Quad-Bayer, f/1.89, OIS, Dual-Pixel PDAF)
 *     * UW:   Sony IMX712 13MP (1/3.06 inch, 1.12um, f/2.2, 120 deg)
 *     * Front: Sony IMX712 13MP (1/3.06 inch, f/2.2)
 * - vivo iQOO Z10x 5G:
 *     * Main: Samsung ISOCELL JN1 (S5KJN1) 50MP (1/2.76 inch, 0.64um / 1.28um 4-in-1 Tetrapixel,
 *             f/1.8, Double Super PD, Smart-ISO, ISOCELL 2.0 CFA, no OIS, Imagiq 950 ISP)
 *     * Front: 8MP CMOS (f/2.05)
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
    val greenCastTrim: Float,
    val highlightShoulderKnee: Float,
    val shadowChromaSuppressThreshold: Int,
    val sharpenNoiseGateOffset: Int,
    val hdrUnderExposureEv: Float,
    val videoCasScale: Float,
    val videoShadowLift: Float,
    val videoHighlightRollBoost: Float,
    val videoTemporal3dnrIsoThreshold: Int,
    val afMeteringPaddingRatio: Float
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
                        photoSharpenScale = 0.76f,
                        clarityScale = 0.85f,
                        dehazeScale = 0.90f,
                        canonWarmthBias = 1.05f,
                        greenCastTrim = 1.000f,
                        highlightShoulderKnee = 0.76f,
                        shadowChromaSuppressThreshold = 58,
                        sharpenNoiseGateOffset = 1,
                        hdrUnderExposureEv = 1.4f,
                        videoCasScale = 0.82f,
                        videoShadowLift = 0.14f,
                        videoHighlightRollBoost = 0.03f,
                        videoTemporal3dnrIsoThreshold = 200,
                        afMeteringPaddingRatio = 0.18f
                    )
                    isUltraWide -> SensorTuningProfile(
                        sensorIdLabel = "Sony IMX712 Ultra-Wide 13MP (1/3.06 inch f/2.2)",
                        allowMultiFrameMerge = false,
                        lumaDenoiseScale = 0.85f,
                        chromaDenoiseScale = 1.36f,
                        photoSharpenScale = 1.18f,
                        clarityScale = 1.15f,
                        dehazeScale = 1.12f,
                        canonWarmthBias = 1.04f,
                        greenCastTrim = 0.996f,
                        highlightShoulderKnee = 0.75f,
                        shadowChromaSuppressThreshold = 60,
                        sharpenNoiseGateOffset = 2,
                        hdrUnderExposureEv = 1.6f,
                        videoCasScale = 1.15f,
                        videoShadowLift = 0.16f,
                        videoHighlightRollBoost = 0.05f,
                        videoTemporal3dnrIsoThreshold = 180,
                        afMeteringPaddingRatio = 0.18f
                    )
                    else -> SensorTuningProfile(
                        sensorIdLabel = "Sony IMX787 Main 64MP (1/1.73 inch 0.8um f/1.89 OIS)",
                        allowMultiFrameMerge = true,
                        lumaDenoiseScale = 0.62f,
                        chromaDenoiseScale = 0.92f,
                        photoSharpenScale = 0.94f,
                        clarityScale = 1.02f,
                        dehazeScale = 0.98f,
                        canonWarmthBias = 1.03f,
                        greenCastTrim = 1.000f,
                        highlightShoulderKnee = 0.79f,
                        shadowChromaSuppressThreshold = 54,
                        sharpenNoiseGateOffset = 0,
                        hdrUnderExposureEv = 1.5f,
                        videoCasScale = 0.96f,
                        videoShadowLift = 0.13f,
                        videoHighlightRollBoost = 0.02f,
                        videoTemporal3dnrIsoThreshold = 220,
                        afMeteringPaddingRatio = 0.15f
                    )
                }

                SupportedHardwareTier.VIVO_IQOO_Z10X_CN -> when {
                    isFrontCamera -> SensorTuningProfile(
                        // Dedicated OmniVision OV08D10 (8MP 3264x2448, 1/4 inch, 1.12um, f/2.05, 1080p@30fps):
                        // - 1.12um pixels on f/2.05 -> clean skin-safe luma denoise (0.86x) + strong chroma denoise (1.52x)
                        // - Soft highlight knee (0.72) + -1.65 EV HDR to protect backlit windows behind selfies
                        // - Canon Portrait warm rose-peach (1.065x) + subtle green trim (0.988x) for natural skin tones
                        sensorIdLabel = "OmniVision OV08D10 Front 8MP (1/4 inch 1.12um f/2.05)",
                        allowMultiFrameMerge = false,
                        lumaDenoiseScale = 0.86f,
                        chromaDenoiseScale = 1.52f,
                        photoSharpenScale = 0.72f,
                        clarityScale = 0.84f,
                        dehazeScale = 0.94f,
                        canonWarmthBias = 1.065f,
                        greenCastTrim = 0.988f,
                        highlightShoulderKnee = 0.72f,
                        shadowChromaSuppressThreshold = 66,
                        sharpenNoiseGateOffset = 2,
                        hdrUnderExposureEv = 1.65f,
                        videoCasScale = 0.84f,
                        videoShadowLift = 0.20f,
                        videoHighlightRollBoost = 0.07f,
                        videoTemporal3dnrIsoThreshold = 150,
                        afMeteringPaddingRatio = 0.22f
                    )
                    else -> SensorTuningProfile(
                        // Dedicated Samsung ISOCELL JN1 (S5KJN1) 1/2.76" 0.64um / 1.28um Tetrapixel calibration:
                        // - Earlier 0.71 highlight shoulder + -1.90 EV HDR bracket to protect JN1's smaller full-well capacity
                        // - Stronger 2-scale chroma denoise (1.58x) + shadow chroma suppression (< 68) for 0.64um shadow noise
                        // - 0.986 green trim to counter ISOCELL 2.0 + Imagiq 950 cool-green indoor cast
                        // - Wider AF metering window (0.24) to help Double Super PD lock reliably in dim light
                        sensorIdLabel = "Samsung ISOCELL JN1 50MP (1/2.76 inch 0.64um Tetrapixel f/1.8)",
                        allowMultiFrameMerge = false,
                        lumaDenoiseScale = 0.88f,
                        chromaDenoiseScale = 1.62f,
                        photoSharpenScale = 1.08f,
                        clarityScale = 1.14f,
                        dehazeScale = 1.12f,
                        canonWarmthBias = 1.075f,
                        greenCastTrim = 0.986f,
                        highlightShoulderKnee = 0.71f,
                        shadowChromaSuppressThreshold = 68,
                        sharpenNoiseGateOffset = 3,
                        hdrUnderExposureEv = 1.90f,
                        videoCasScale = 1.16f,
                        videoShadowLift = 0.21f,
                        videoHighlightRollBoost = 0.10f,
                        videoTemporal3dnrIsoThreshold = 160,
                        afMeteringPaddingRatio = 0.24f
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
                    greenCastTrim = 1.000f,
                    highlightShoulderKnee = 0.76f,
                    shadowChromaSuppressThreshold = 58,
                    sharpenNoiseGateOffset = 0,
                    hdrUnderExposureEv = 1.5f,
                    videoCasScale = 1.00f,
                    videoShadowLift = profile.lunaUltraShadowLift,
                    videoHighlightRollBoost = 0.03f,
                    videoTemporal3dnrIsoThreshold = 200,
                    afMeteringPaddingRatio = 0.16f
                )
            }
        }
    }
}
