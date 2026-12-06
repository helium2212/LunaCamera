package com.lunacamera.app.camera

import android.net.Uri
import com.lunacamera.app.color.PhotoColorStyle
import com.lunacamera.app.color.VideoColorStyle
import com.lunacamera.app.hardware.DeviceProfile
import com.lunacamera.app.hardware.ResolvedCameraTopology

enum class CaptureMode(val shortLabel: String, val displayLabel: String) {
    PHOTO_12MP("12MP", "Ảnh thường 12MP"),
    FULL_RES_UNCROPPED("MAX", "Độ phân giải tối đa"),
    ULTRAWIDE("0.5x", "Góc siêu rộng"),
    PORTRAIT("CHÂN DUNG", "Chân dung"),
    BOKEH("XÓA PHÔNG", "Xóa phông"),
    VIDEO("VIDEO", "Quay phim")
}

enum class VideoQuality(
    val width: Int,
    val height: Int,
    val fps: Int,
    val label: String
) {
    FHD_30(1920, 1080, 30, "1080p 30"),
    FHD_60(1920, 1080, 60, "1080p 60"),
    UHD_4K_30(3840, 2160, 30, "4K 30"),
    UHD_4K_60(3840, 2160, 60, "4K 60")
}

enum class FlashMode(val label: String) {
    AUTO("AUTO"),
    ON("BẬT"),
    OFF("TẮT")
}

enum class HdrMode(val label: String) {
    AUTO("AUTO"),
    ON("BẬT"),
    OFF("TẮT")
}

enum class LumiaDialType(val shortCode: String, val fullName: String) {
    WB("WB", "Cân bằng trắng"),
    FOCUS("MF", "Lấy nét"),
    ISO("ISO", "ISO"),
    SHUTTER("S", "Tốc độ màn trập"),
    EV("EV", "Bù sáng")
}

enum class WhiteBalanceOption(val label: String, val kelvin: Int?) {
    AUTO("AUTO", null),
    CLOUDY("Mây 6500K", 6500),
    DAYLIGHT("Nắng 5500K", 5500),
    FLUORESCENT("Đèn tuýp 4200K", 4200),
    TUNGSTEN("Đèn vàng 3000K", 3000)
}

data class ManualControlsState(
    val flashMode: FlashMode = FlashMode.AUTO,
    val hdrMode: HdrMode = HdrMode.AUTO,
    val whiteBalance: WhiteBalanceOption = WhiteBalanceOption.AUTO,
    val focusNormalized: Float? = null,
    val isoValue: Int? = null,
    val shutterSpeedNs: Long? = null,
    val evCompensationSteps: Int = 0
) {
    val isAnyManualActive: Boolean
        get() = whiteBalance != WhiteBalanceOption.AUTO ||
            focusNormalized != null ||
            isoValue != null ||
            shutterSpeedNs != null ||
            evCompensationSteps != 0
}

data class CameraSettings(
    val photoColorStyle: PhotoColorStyle = PhotoColorStyle.CANON_STANDARD,
    val videoColorStyle: VideoColorStyle = VideoColorStyle.INSTA360_LUNA_ULTRA_LEICA,
    val audioBitrateKbps: Int = 256,
    val preferHevcVideo: Boolean = true,
    val showGridLines: Boolean = true,
    val mirrorFrontPhoto: Boolean = false,
    val enableStabilization: Boolean = true
)

data class FocusReticleState(
    val normalizedX: Float = 0.5f,
    val normalizedY: Float = 0.5f,
    val visible: Boolean = false,
    val locked: Boolean = false
)

data class CameraUiState(
    val deviceProfile: DeviceProfile = DeviceProfile.detect(),
    val topology: ResolvedCameraTopology? = null,
    val availableModes: List<CaptureMode> = listOf(
        CaptureMode.PHOTO_12MP,
        CaptureMode.FULL_RES_UNCROPPED,
        CaptureMode.PORTRAIT,
        CaptureMode.BOKEH,
        CaptureMode.VIDEO
    ),
    val currentMode: CaptureMode = CaptureMode.PHOTO_12MP,
    val isFrontCamera: Boolean = false,
    val deviceOrientationDeg: Int = 0, // 0, 90, 180, 270 from OrientationEventListener
    val videoQuality: VideoQuality = VideoQuality.UHD_4K_30,
    val supportedVideoQualities: List<VideoQuality> = listOf(
        VideoQuality.FHD_30,
        VideoQuality.FHD_60,
        VideoQuality.UHD_4K_30
    ),
    val manualControls: ManualControlsState = ManualControlsState(),
    val activeDial: LumiaDialType? = null,
    val allDialsExpanded: Boolean = false,
    val bokehApertureValue: Float = 2.0f,
    val zoomRatio: Float = 1.0f,
    val maxZoomRatio: Float = 8.0f,
    val isCapturing: Boolean = false,
    val shutterFlashTick: Long = 0L,
    val isRecording: Boolean = false,
    val recordingDurationSec: Long = 0L,
    val audioLevelNormalized: Float = 0f,
    val lastCapturedUri: Uri? = null,
    val statusBanner: String? = null,
    val focusReticle: FocusReticleState = FocusReticleState(),
    val settings: CameraSettings = CameraSettings(),
    val showSettingsSheet: Boolean = false
)
