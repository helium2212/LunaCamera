package com.lunacamera.app.color

enum class PhotoColorStyle(val label: String, val badge: String) {
    CANON_STANDARD("Canon Standard (EOS R)", "CANON COLOR"),
    CANON_PORTRAIT("Canon Portrait Skin", "CANON PORTRAIT"),
    CANON_FAITHFUL("Canon Faithful Neutral", "CANON FAITHFUL")
}

enum class VideoColorStyle(val label: String, val badge: String) {
    INSTA360_LUNA_ULTRA_LEICA("Insta360 Luna Ultra (Leica Vivid)", "LUNA ULTRA LEICA"),
    INSTA360_LUNA_PUREVIDEO("Insta360 Luna Ultra (PureVideo HDR)", "LUNA PUREVIDEO"),
    INSTA360_LUNA_ILOG("Insta360 Luna Ultra (I-Log Flat)", "LUNA I-LOG")
}

data class ShaderColorParams(
    val modeId: Int,
    val warmth: Float,
    val tintMagenta: Float,
    val contrast: Float,
    val saturation: Float,
    val shadowLift: Float,
    val highlightRollOff: Float,
    val sharpenAmount: Float
)

object ColorScienceProfiles {

    fun forPhotoPreview(
        style: PhotoColorStyle,
        deviceWarmthBias: Float,
        manualWbWarmthOffset: Float = 0f,
        hdrActive: Boolean = false
    ): ShaderColorParams {
        val base = when (style) {
            PhotoColorStyle.CANON_STANDARD -> ShaderColorParams(
                modeId = 0,
                warmth = 0.045f * deviceWarmthBias,
                tintMagenta = 0.018f,
                contrast = 1.07f,
                saturation = 1.08f,
                shadowLift = 0.04f,
                highlightRollOff = 0.14f,
                sharpenAmount = 0.16f
            )
            PhotoColorStyle.CANON_PORTRAIT -> ShaderColorParams(
                modeId = 0,
                warmth = 0.062f * deviceWarmthBias,
                tintMagenta = 0.028f,
                contrast = 1.03f,
                saturation = 1.05f,
                shadowLift = 0.07f,
                highlightRollOff = 0.18f,
                sharpenAmount = 0.08f
            )
            PhotoColorStyle.CANON_FAITHFUL -> ShaderColorParams(
                modeId = 0,
                warmth = 0.020f * deviceWarmthBias,
                tintMagenta = 0.008f,
                contrast = 1.01f,
                saturation = 1.01f,
                shadowLift = 0.05f,
                highlightRollOff = 0.12f,
                sharpenAmount = 0.10f
            )
        }
        val hdrShadowBoost = if (hdrActive) 0.16f else 0f
        val hdrHighlightBoost = if (hdrActive) 0.20f else 0f
        return base.copy(
            warmth = (base.warmth + manualWbWarmthOffset).coerceIn(-0.18f, 0.22f),
            shadowLift = (base.shadowLift + hdrShadowBoost).coerceAtMost(0.32f),
            highlightRollOff = (base.highlightRollOff + hdrHighlightBoost).coerceAtMost(0.45f)
        )
    }

    fun forVideo(
        style: VideoColorStyle,
        deviceShadowLift: Float,
        manualWbWarmthOffset: Float = 0f,
        hdrActive: Boolean = false
    ): ShaderColorParams {
        val base = when (style) {
            VideoColorStyle.INSTA360_LUNA_ULTRA_LEICA -> ShaderColorParams(
                modeId = 1,
                warmth = 0.015f,
                tintMagenta = -0.005f,
                contrast = 1.11f,
                saturation = 1.11f,
                shadowLift = deviceShadowLift,
                highlightRollOff = 0.24f,
                sharpenAmount = 0.24f
            )
            VideoColorStyle.INSTA360_LUNA_PUREVIDEO -> ShaderColorParams(
                modeId = 2,
                warmth = 0.025f,
                tintMagenta = 0.004f,
                contrast = 1.09f,
                saturation = 1.14f,
                shadowLift = (deviceShadowLift + 0.10f).coerceAtMost(0.34f),
                highlightRollOff = 0.28f,
                sharpenAmount = 0.20f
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
        val hdrShadowBoost = if (hdrActive && style != VideoColorStyle.INSTA360_LUNA_ILOG) 0.10f else 0f
        val hdrHighlightBoost = if (hdrActive && style != VideoColorStyle.INSTA360_LUNA_ILOG) 0.12f else 0f
        return base.copy(
            warmth = (base.warmth + manualWbWarmthOffset).coerceIn(-0.18f, 0.22f),
            shadowLift = (base.shadowLift + hdrShadowBoost).coerceAtMost(0.38f),
            highlightRollOff = (base.highlightRollOff + hdrHighlightBoost).coerceAtMost(0.48f)
        )
    }
}
