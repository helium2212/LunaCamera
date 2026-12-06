package com.lunacamera.app.color

enum class PhotoColorStyle(val label: String, val badge: String) {
    SENSOR_NATIVE("Tắt bộ lọc (Màu gốc cảm biến)", "MÀU GỐC"),
    CANON_STANDARD("Canon Standard (EOS R)", "CANON STD"),
    CANON_PORTRAIT("Canon Portrait Skin", "CANON PORTRAIT"),
    CANON_FAITHFUL("Canon Faithful Neutral", "CANON NEUTRAL"),
    SONY_CREATIVE_ST("Sony Creative Look ST (Alpha)", "SONY ST"),
    SONY_CREATIVE_FL("Sony Creative Look FL (Film)", "SONY FL"),
    SONY_S_CINETONE("Sony S-Cinetone (Cinema)", "S-CINETONE")
}

enum class VideoColorStyle(val label: String, val badge: String) {
    INSTA360_LUNA_ULTRA_LEICA("Luna Ultra • Leica Vivid", "LEICA VIVID"),
    INSTA360_LUNA_LEICA_NATURAL("Luna Ultra • Leica Natural", "LEICA NATURAL"),
    INSTA360_LUNA_LEICA_CHROME("Luna Ultra • Leica Chrome", "LEICA CHROME"),
    INSTA360_LUNA_PUREVIDEO("Luna Ultra • PureVideo HDR", "PUREVIDEO HDR"),
    INSTA360_LUNA_ILOG("Luna Ultra • I-Log Flat", "LUNA I-LOG")
}

data class ShaderColorParams(
    val modeId: Int, // 0=Canon, 1=Leica Vivid/Natural, 2=PureVideo/Stage, 3=I-Log, 4=Leica Chrome, 5=Sensor Native(Off), 6=Sony ST, 7=Sony FL, 8=Sony S-Cinetone
    val warmth: Float,
    val tintMagenta: Float,
    val contrast: Float,
    val saturation: Float,
    val shadowLift: Float,
    val highlightRollOff: Float,
    val sharpenAmount: Float,
    val cinemaScope235: Boolean = false,
    val videoDenoiseStrength: Float = 0.0f,
    val temporal3dnrStrength: Float = 0.0f
)

object ColorScienceProfiles {

    fun forPhotoPreview(
        style: PhotoColorStyle,
        deviceWarmthBias: Float,
        manualWbWarmthOffset: Float = 0f,
        hdrActive: Boolean = false,
        shadowSliderOffset: Float = 0f
    ): ShaderColorParams {
        if (style == PhotoColorStyle.SENSOR_NATIVE) {
            return ShaderColorParams(
                modeId = 5,
                warmth = manualWbWarmthOffset.coerceIn(-0.18f, 0.22f),
                tintMagenta = 0.0f,
                contrast = 1.00f,
                saturation = 1.00f,
                shadowLift = shadowSliderOffset.coerceIn(-0.18f, 0.30f),
                highlightRollOff = 0.0f,
                sharpenAmount = 0.05f
            )
        }

        val base = when (style) {
            PhotoColorStyle.SENSOR_NATIVE -> ShaderColorParams(5, 0f, 0f, 1.0f, 1.0f, 0f, 0f, 0.05f)
            PhotoColorStyle.CANON_STANDARD -> ShaderColorParams(
                modeId = 0,
                warmth = 0.042f * deviceWarmthBias,
                tintMagenta = 0.016f,
                contrast = 1.07f,
                saturation = 1.08f,
                shadowLift = 0.04f,
                highlightRollOff = 0.14f,
                sharpenAmount = 0.16f
            )
            PhotoColorStyle.CANON_PORTRAIT -> ShaderColorParams(
                modeId = 0,
                warmth = 0.058f * deviceWarmthBias,
                tintMagenta = 0.025f,
                contrast = 1.03f,
                saturation = 1.05f,
                shadowLift = 0.07f,
                highlightRollOff = 0.18f,
                sharpenAmount = 0.08f
            )
            PhotoColorStyle.CANON_FAITHFUL -> ShaderColorParams(
                modeId = 0,
                warmth = 0.018f * deviceWarmthBias,
                tintMagenta = 0.006f,
                contrast = 1.01f,
                saturation = 1.01f,
                shadowLift = 0.05f,
                highlightRollOff = 0.12f,
                sharpenAmount = 0.10f
            )
            PhotoColorStyle.SONY_CREATIVE_ST -> ShaderColorParams(
                modeId = 6,
                warmth = 0.004f,
                tintMagenta = -0.004f,
                contrast = 1.09f,
                saturation = 1.06f,
                shadowLift = 0.03f,
                highlightRollOff = 0.16f,
                sharpenAmount = 0.22f
            )
            PhotoColorStyle.SONY_CREATIVE_FL -> ShaderColorParams(
                modeId = 7,
                warmth = 0.014f,
                tintMagenta = -0.008f,
                contrast = 1.15f,
                saturation = 0.94f,
                shadowLift = 0.02f,
                highlightRollOff = 0.22f,
                sharpenAmount = 0.18f
            )
            PhotoColorStyle.SONY_S_CINETONE -> ShaderColorParams(
                modeId = 8,
                warmth = 0.024f,
                tintMagenta = 0.010f,
                contrast = 1.02f,
                saturation = 0.98f,
                shadowLift = 0.08f,
                highlightRollOff = 0.28f,
                sharpenAmount = 0.12f
            )
        }
        val hdrShadowBoost = if (hdrActive) 0.14f else 0f
        val hdrHighlightBoost = if (hdrActive) 0.20f else 0f
        return base.copy(
            warmth = (base.warmth + manualWbWarmthOffset).coerceIn(-0.18f, 0.22f),
            shadowLift = (base.shadowLift + hdrShadowBoost + shadowSliderOffset).coerceIn(-0.18f, 0.42f),
            highlightRollOff = (base.highlightRollOff + hdrHighlightBoost).coerceAtMost(0.45f)
        )
    }

    fun forVideo(
        style: VideoColorStyle,
        deviceShadowLift: Float,
        manualWbWarmthOffset: Float = 0f,
        hdrActive: Boolean = false,
        stageModeActive: Boolean = false,
        pureVideoModeActive: Boolean = false,
        cinemaScope235: Boolean = false,
        shadowSliderOffset: Float = 0f,
        sensorCasScale: Float = 1.0f,
        sensorHighlightRollBoost: Float = 0.0f,
        videoDenoiseStrength: Float = 0.0f,
        temporal3dnrStrength: Float = 0.0f
    ): ShaderColorParams {
        val effectiveStyle = if (pureVideoModeActive && style != VideoColorStyle.INSTA360_LUNA_ILOG) {
            VideoColorStyle.INSTA360_LUNA_PUREVIDEO
        } else {
            style
        }

        val base = when (effectiveStyle) {
            VideoColorStyle.INSTA360_LUNA_ULTRA_LEICA -> ShaderColorParams(
                modeId = 1,
                warmth = 0.015f,
                tintMagenta = -0.005f,
                contrast = 1.12f,
                saturation = 1.12f,
                shadowLift = deviceShadowLift,
                highlightRollOff = 0.24f,
                sharpenAmount = 0.66f
            )
            VideoColorStyle.INSTA360_LUNA_LEICA_NATURAL -> ShaderColorParams(
                modeId = 1,
                warmth = 0.010f,
                tintMagenta = 0.0f,
                contrast = 1.05f,
                saturation = 1.03f,
                shadowLift = deviceShadowLift * 0.9f,
                highlightRollOff = 0.22f,
                sharpenAmount = 0.54f
            )
            VideoColorStyle.INSTA360_LUNA_LEICA_CHROME -> ShaderColorParams(
                modeId = 4,
                warmth = 0.028f,
                tintMagenta = 0.006f,
                contrast = 1.16f,
                saturation = 0.93f,
                shadowLift = deviceShadowLift * 0.65f,
                highlightRollOff = 0.28f,
                sharpenAmount = 0.50f
            )
            VideoColorStyle.INSTA360_LUNA_PUREVIDEO -> ShaderColorParams(
                modeId = 2,
                warmth = 0.022f,
                tintMagenta = 0.004f,
                contrast = 1.08f,
                saturation = 1.12f,
                shadowLift = (deviceShadowLift + 0.15f).coerceAtMost(0.38f),
                highlightRollOff = 0.30f,
                sharpenAmount = 0.54f
            )
            VideoColorStyle.INSTA360_LUNA_ILOG -> ShaderColorParams(
                modeId = 3,
                warmth = 0.0f,
                tintMagenta = 0.0f,
                contrast = 0.82f,
                saturation = 0.78f,
                shadowLift = 0.24f,
                highlightRollOff = 0.35f,
                sharpenAmount = 0.05f
            )
        }

        val stageHighlightBoost = if (stageModeActive) 0.18f else 0f
        val hdrShadowBoost = if (hdrActive && effectiveStyle != VideoColorStyle.INSTA360_LUNA_ILOG) 0.08f else 0f
        val hdrHighlightBoost = if (hdrActive && effectiveStyle != VideoColorStyle.INSTA360_LUNA_ILOG) 0.12f else 0f

        return base.copy(
            warmth = (base.warmth + manualWbWarmthOffset).coerceIn(-0.18f, 0.22f),
            shadowLift = (base.shadowLift + hdrShadowBoost + shadowSliderOffset).coerceIn(-0.15f, 0.48f),
            highlightRollOff = (base.highlightRollOff + hdrHighlightBoost + stageHighlightBoost + sensorHighlightRollBoost).coerceAtMost(0.60f),
            sharpenAmount = (base.sharpenAmount * sensorCasScale).coerceIn(0.05f, 0.85f),
            cinemaScope235 = cinemaScope235,
            videoDenoiseStrength = (videoDenoiseStrength + (if (pureVideoModeActive) 0.45f else 0f)).coerceIn(0f, 0.85f),
            temporal3dnrStrength = (temporal3dnrStrength + (if (pureVideoModeActive) 0.65f else 0f)).coerceIn(0f, 0.78f)
        )
    }
}
