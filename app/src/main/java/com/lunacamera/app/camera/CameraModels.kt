package com.lunacamera.app.camera

import android.net.Uri
import com.lunacamera.app.color.PhotoColorStyle
import com.lunacamera.app.color.VideoColorStyle
import com.lunacamera.app.hardware.DeviceProfile
import com.lunacamera.app.hardware.ResolvedCameraTopology

enum class CaptureMode(val shortLabel: String, val displayLabel: String) {
    PHOTO_12MP("Ảnh 12MP+", "Ảnh siêu nét 12MP+"),
    FULL_RES_UNCROPPED("MAX", "Độ phân giải tối đa"),
    ULTRAWIDE("0.5x", "Góc siêu rộng"),
    PORTRAIT("Chân dung", "Chân dung AI"),
    BOKEH("Xóa phông", "Xóa phông quang học"),
    VIDEO("Video", "Quay phim")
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

enum class LunaVideoSubMode(val shortLabel: String, val badgeLabel: String) {
    STANDARD("Video", "LUNA VIDEO"),
    PURE_VIDEO("PureVideo", "PUREVIDEO ĐÊM"),
    STAGE("Stage", "STAGE SÂN KHẤU"),
    TIMESHIFT("TimeShift 5x", "TIMESHIFT 5x")
}

enum class VideoAspectRatio(val label: String) {
    RATIO_16_9("16:9"),
    CINEMA_235("2.35:1")
}

enum class VideoAudioMode(val label: String) {
    ORIGINAL_STEREO("Stereo gốc (48kHz)"),
    VOICE_ENHANCE("Tăng cường giọng nói"),
    WIND_REDUCTION("Lọc gió ngoài trời")
}

enum class FlashMode(val label: String) {
    AUTO("Tự động"),
    ON("Bật"),
    OFF("Tắt")
}

enum class HdrMode(val label: String) {
    AUTO("HDR+ Tự động"),
    ON("HDR+ Nâng cao"),
    OFF("Tắt HDR")
}

enum class ProControlTab(val shortCode: String, val fullName: String) {
    WB("WB", "Cân bằng trắng"),
    FOCUS("MF", "Lấy nét"),
    ISO("ISO", "ISO"),
    SHUTTER("Tốc độ", "Tốc độ màn trập"),
    EV("EV", "Độ sáng")
}

enum class WhiteBalanceOption(val label: String, val kelvin: Int?) {
    AUTO("Tự động", null),
    CLOUDY("Mây 6500K", 6500),
    DAYLIGHT("Nắng 5500K", 5500),
    FLUORESCENT("Đèn tuýp 4200K", 4200),
    TUNGSTEN("Đèn vàng 3000K", 3000)
}

data class ManualControlsState(
    val flashMode: FlashMode = FlashMode.AUTO,
    val hdrMode: HdrMode = HdrMode.ON,
    val whiteBalance: WhiteBalanceOption = WhiteBalanceOption.AUTO,
    val focusNormalized: Float? = null,
    val isoValue: Int? = null,
    val shutterSpeedNs: Long? = null,
    val evCompensationSteps: Int = 0,
    val shadowSliderBias: Float = 0f // Pixel Live Shadows slider (-0.5f .. +0.5f)
) {
    val isAnyManualActive: Boolean
        get() = whiteBalance != WhiteBalanceOption.AUTO ||
            focusNormalized != null ||
            isoValue != null ||
            shutterSpeedNs != null ||
            evCompensationSteps != 0 ||
            kotlin.math.abs(shadowSliderBias) > 0.02f
}

data class CameraSettings(
    val photoColorStyle: PhotoColorStyle = PhotoColorStyle.CANON_STANDARD,
    val videoColorStyle: VideoColorStyle = VideoColorStyle.INSTA360_LUNA_ULTRA_LEICA,
    val videoAspectRatio: VideoAspectRatio = VideoAspectRatio.RATIO_16_9,
    val videoAudioMode: VideoAudioMode = VideoAudioMode.ORIGINAL_STEREO,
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
    val availablePhotoModes: List<CaptureMode> = listOf(
        CaptureMode.PHOTO_12MP,
        CaptureMode.FULL_RES_UNCROPPED,
        CaptureMode.PORTRAIT,
        CaptureMode.BOKEH
    ),
    val currentMode: CaptureMode = CaptureMode.PHOTO_12MP,
    val lastPhotoMode: CaptureMode = CaptureMode.PHOTO_12MP,
    val videoSubMode: LunaVideoSubMode = LunaVideoSubMode.STANDARD,
    val isFrontCamera: Boolean = false,
    val deviceOrientationDeg: Int = 0,
    val videoQuality: VideoQuality = VideoQuality.UHD_4K_30,
    val supportedVideoQualities: List<VideoQuality> = listOf(
        VideoQuality.FHD_30,
        VideoQuality.FHD_60,
        VideoQuality.UHD_4K_30
    ),
    val manualControls: ManualControlsState = ManualControlsState(),
    val activeProTab: ProControlTab = ProControlTab.ISO,
    val showProTray: Boolean = false,
    val showQuickSettings: Boolean = false,
    val showLiveSliders: Boolean = false,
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
