package com.lunacamera.app.camera

import android.app.Application
import android.content.Context
import android.view.Surface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lunacamera.app.color.PhotoColorStyle
import com.lunacamera.app.color.VideoColorStyle
import com.lunacamera.app.hardware.DeviceProfile
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class CameraViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext: Context = application.applicationContext
    private val profile = DeviceProfile.detect()
    private val engine = LunaCameraEngine(appContext, profile)

    private val _uiState = MutableStateFlow(buildInitialUiState())
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    private var recordingTimerJob: Job? = null
    private var bannerClearJob: Job? = null
    private var focusHideJob: Job? = null

    init {
        engine.onStatusMessage = { msg -> showBanner(msg) }
        engine.onMediaSaved = { uri ->
            _uiState.update { it.copy(lastCapturedUri = uri) }
        }
        engine.onCapturingChanged = { busy ->
            _uiState.update { it.copy(isCapturing = busy) }
        }
        engine.onShutterFired = {
            _uiState.update { it.copy(shutterFlashTick = System.currentTimeMillis()) }
        }
        engine.onRecordingStateChanged = { recording ->
            _uiState.update { it.copy(isRecording = recording) }
            if (recording) startRecordingMonitor() else stopRecordingMonitor()
        }

        viewModelScope.launch {
            val latest = MediaSaver.queryLatestMediaUri(appContext)
            _uiState.update { it.copy(lastCapturedUri = latest) }
        }
    }

    private fun buildInitialUiState(): CameraUiState {
        val topo = engine.topology
        val photoModes = listOf(
            CaptureMode.PHOTO_12MP,
            CaptureMode.FULL_RES_UNCROPPED,
            CaptureMode.PORTRAIT,
            CaptureMode.BOKEH
        )

        val qualities = buildList {
            add(VideoQuality.FHD_30)
            if (topo.supports1080p60) add(VideoQuality.FHD_60)
            if (topo.supports4k30) add(VideoQuality.UHD_4K_30)
            if (topo.supports4k60) add(VideoQuality.UHD_4K_60)
        }

        val defaultQuality = if (qualities.contains(VideoQuality.UHD_4K_30)) {
            VideoQuality.UHD_4K_30
        } else {
            VideoQuality.FHD_30
        }

        return CameraUiState(
            deviceProfile = profile,
            topology = topo,
            availablePhotoModes = photoModes,
            currentMode = CaptureMode.PHOTO_12MP,
            lastPhotoMode = CaptureMode.PHOTO_12MP,
            videoQuality = defaultQuality,
            supportedVideoQualities = qualities,
            settings = CameraSettings(
                preferHevcVideo = profile.preferHevcFor4k,
                audioBitrateKbps = profile.audioBitrateBps / 1000
            )
        )
    }

    fun updateDeviceOrientation(degrees: Int) {
        if (_uiState.value.deviceOrientationDeg != degrees) {
            _uiState.update { it.copy(deviceOrientationDeg = degrees) }
            engine.updateDeviceOrientation(degrees)
        }
    }

    fun attachSurface(surface: Surface, width: Int, height: Int) {
        engine.attachPreviewSurface(surface, width, height)
    }

    fun onSurfaceSizeChanged(width: Int, height: Int) {
        engine.updatePreviewDimensions(width, height)
    }

    fun releaseCamera() {
        stopRecordingMonitor()
        engine.detachAndClose()
    }

    /**
     * Pixel Camera 9.x bottom segmented pill toggle: [ Ảnh | Video ]
     */
    fun switchMainCategory(toVideo: Boolean) {
        val state = _uiState.value
        if (state.isRecording) return
        val targetMode = if (toVideo) CaptureMode.VIDEO else state.lastPhotoMode
        if (targetMode == state.currentMode) return
        selectMode(targetMode)
    }

    fun selectMode(mode: CaptureMode) {
        val state = _uiState.value
        if (state.isRecording) return
        if (mode == CaptureMode.ULTRAWIDE && state.topology?.effectiveHasUltraWide != true) return

        val forceRear = (mode == CaptureMode.ULTRAWIDE || mode == CaptureMode.FULL_RES_UNCROPPED)
        val nextFront = if (forceRear) false else state.isFrontCamera
        val nextLastPhoto = if (mode != CaptureMode.VIDEO && mode != CaptureMode.ULTRAWIDE) mode else state.lastPhotoMode
        val nextZoom = if (mode == CaptureMode.ULTRAWIDE) {
            state.topology?.ultraWideMinZoomRatio ?: 0.5f
        } else 1.0f

        _uiState.update {
            it.copy(
                currentMode = mode,
                lastPhotoMode = nextLastPhoto,
                isFrontCamera = nextFront,
                zoomRatio = nextZoom,
                showQuickSettings = false
            )
        }
        syncEngine()
    }

    fun toggleFrontRearCamera() {
        val state = _uiState.value
        if (state.isRecording || state.topology?.frontCameraId == null) return
        val nextFront = !state.isFrontCamera
        val nextMode = if (nextFront && (state.currentMode == CaptureMode.ULTRAWIDE || state.currentMode == CaptureMode.FULL_RES_UNCROPPED)) {
            CaptureMode.PHOTO_12MP
        } else {
            state.currentMode
        }
        _uiState.update {
            it.copy(
                isFrontCamera = nextFront,
                currentMode = nextMode,
                zoomRatio = 1.0f
            )
        }
        syncEngine()
    }

    /**
     * Pixel Camera Zoom Pill tap (0.5x on Pixel 7a switches seamlessly to Ultra-Wide lens!)
     */
    fun setZoomPreset(targetZoom: Float) {
        val state = _uiState.value
        val hasUw = !state.isFrontCamera && state.topology?.effectiveHasUltraWide == true

        if (targetZoom < 0.9f && hasUw) {
            if (state.currentMode != CaptureMode.VIDEO && state.currentMode != CaptureMode.ULTRAWIDE) {
                selectMode(CaptureMode.ULTRAWIDE)
                return
            }
        } else if (targetZoom >= 1.0f && state.currentMode == CaptureMode.ULTRAWIDE) {
            val backMode = state.lastPhotoMode
            _uiState.update { it.copy(currentMode = backMode, zoomRatio = targetZoom) }
            syncEngine()
            engine.setZoomRatio(targetZoom)
            return
        }

        val minZ = if (hasUw) state.topology?.ultraWideMinZoomRatio ?: 0.5f else 1.0f
        val clamped = targetZoom.coerceIn(minZ, state.maxZoomRatio)
        _uiState.update { it.copy(zoomRatio = clamped) }
        engine.setZoomRatio(clamped)
    }

    fun selectVideoSubMode(subMode: LunaVideoSubMode) {
        val state = _uiState.value
        if (state.isRecording) return
        val nextQuality = if (subMode == LunaVideoSubMode.PURE_VIDEO &&
            state.videoQuality == VideoQuality.UHD_4K_60 &&
            state.supportedVideoQualities.contains(VideoQuality.UHD_4K_30)
        ) {
            VideoQuality.UHD_4K_30
        } else {
            state.videoQuality
        }
        val nextZoom = if (subMode == LunaVideoSubMode.STAGE && state.zoomRatio < 1.9f) 2.0f else state.zoomRatio
        _uiState.update {
            it.copy(
                videoSubMode = subMode,
                videoQuality = nextQuality,
                zoomRatio = nextZoom
            )
        }
        syncEngine()
        engine.setZoomRatio(nextZoom)
        showBanner("Luna Ultra: ${subMode.badgeLabel}")
    }

    fun selectVideoQuality(quality: VideoQuality) {
        val state = _uiState.value
        if (state.isRecording) return
        if (!state.supportedVideoQualities.contains(quality)) {
            showBanner("${profile.displayName} không hỗ trợ phần cứng ${quality.label}fps")
            return
        }
        _uiState.update { it.copy(videoQuality = quality) }
        syncEngine()
    }

    fun onShutterPressed() {
        val state = _uiState.value
        if (state.currentMode == CaptureMode.VIDEO) {
            if (state.isRecording) engine.stopVideoRecording() else engine.startVideoRecording()
        } else {
            if (!state.isCapturing) engine.capturePhoto()
        }
    }

    fun setFlashMode(mode: FlashMode) {
        updateManual { it.copy(flashMode = mode) }
    }

    fun setHdrMode(mode: HdrMode) {
        updateManual { it.copy(hdrMode = mode) }
        showBanner(mode.label)
    }

    fun setShowQuickSettings(show: Boolean) {
        _uiState.update {
            it.copy(
                showQuickSettings = show,
                showProTray = if (show) false else it.showProTray,
                showLiveSliders = if (show) false else it.showLiveSliders
            )
        }
    }

    fun setShowProTray(show: Boolean) {
        _uiState.update {
            it.copy(
                showProTray = show,
                showQuickSettings = if (show) false else it.showQuickSettings,
                showLiveSliders = if (show) false else it.showLiveSliders
            )
        }
    }

    fun selectProTab(tab: ProControlTab) {
        _uiState.update { it.copy(activeProTab = tab) }
    }

    fun toggleLiveSliders() {
        _uiState.update {
            val next = !it.showLiveSliders
            it.copy(
                showLiveSliders = next,
                showQuickSettings = if (next) false else it.showQuickSettings,
                showProTray = if (next) false else it.showProTray
            )
        }
    }

    fun resetAllManualToAuto() {
        val flash = _uiState.value.manualControls.flashMode
        val hdr = _uiState.value.manualControls.hdrMode
        val reset = ManualControlsState(flashMode = flash, hdrMode = hdr)
        _uiState.update { it.copy(manualControls = reset) }
        engine.updateManualControls(reset)
        showBanner("Đã đặt lại thông số về Tự động")
    }

    fun setWhiteBalance(option: WhiteBalanceOption) {
        updateManual { it.copy(whiteBalance = option) }
    }

    fun setManualFocus(norm: Float?) {
        updateManual { it.copy(focusNormalized = norm) }
    }

    fun setManualIso(iso: Int?) {
        updateManual { it.copy(isoValue = iso) }
    }

    fun setManualShutterNs(ns: Long?) {
        updateManual { it.copy(shutterSpeedNs = ns) }
    }

    fun setEvSteps(steps: Int) {
        updateManual { it.copy(evCompensationSteps = steps) }
    }

    fun setShadowSliderBias(bias: Float) {
        updateManual { it.copy(shadowSliderBias = bias.coerceIn(-0.5f, 0.5f)) }
    }

    fun setBokehAperture(aperture: Float) {
        val clamped = aperture.coerceIn(1.4f, 5.6f)
        _uiState.update { it.copy(bokehApertureValue = clamped) }
        engine.updateBokehAperture(clamped)
    }

    fun updateZoom(scaleFactor: Float) {
        val state = _uiState.value
        val minZ = if (!state.isFrontCamera && state.topology?.effectiveHasUltraWide == true) {
            state.topology.ultraWideMinZoomRatio
        } else 1.0f
        val next = (state.zoomRatio * scaleFactor).coerceIn(minZ, state.maxZoomRatio)
        _uiState.update { it.copy(zoomRatio = next) }
        engine.setZoomRatio(next)
    }

    fun tapToFocus(normX: Float, normY: Float) {
        engine.triggerTapFocus(normX, normY)
        _uiState.update {
            it.copy(
                focusReticle = FocusReticleState(
                    normalizedX = normX,
                    normalizedY = normY,
                    visible = true,
                    locked = true
                ),
                showQuickSettings = false
            )
        }
        focusHideJob?.cancel()
        focusHideJob = viewModelScope.launch {
            delay(2200)
            _uiState.update { it.copy(focusReticle = it.focusReticle.copy(visible = false)) }
        }
    }

    fun setShowSettingsSheet(show: Boolean) {
        _uiState.update {
            it.copy(
                showSettingsSheet = show,
                showQuickSettings = if (show) false else it.showQuickSettings
            )
        }
    }

    fun updatePhotoColorStyle(style: PhotoColorStyle) {
        updateSettings { it.copy(photoColorStyle = style) }
    }

    fun updateVideoColorStyle(style: VideoColorStyle) {
        updateSettings { it.copy(videoColorStyle = style) }
    }

    fun updateVideoAspectRatio(ratio: VideoAspectRatio) {
        updateSettings { it.copy(videoAspectRatio = ratio) }
    }

    fun updateVideoAudioMode(mode: VideoAudioMode) {
        updateSettings { it.copy(videoAudioMode = mode) }
    }

    fun updateAudioBitrate(kbps: Int) {
        updateSettings { it.copy(audioBitrateKbps = kbps) }
    }

    fun toggleHevc(enabled: Boolean) {
        updateSettings { it.copy(preferHevcVideo = enabled) }
    }

    fun toggleGridLines(enabled: Boolean) {
        updateSettings { it.copy(showGridLines = enabled) }
    }

    fun toggleMirrorFront(enabled: Boolean) {
        updateSettings { it.copy(mirrorFrontPhoto = enabled) }
    }

    fun toggleStabilization(enabled: Boolean) {
        updateSettings { it.copy(enableStabilization = enabled) }
    }

    private fun updateManual(transform: (ManualControlsState) -> ManualControlsState) {
        val next = transform(_uiState.value.manualControls)
        _uiState.update { it.copy(manualControls = next) }
        engine.updateManualControls(next)
    }

    private fun updateSettings(transform: (CameraSettings) -> CameraSettings) {
        val next = transform(_uiState.value.settings)
        _uiState.update { it.copy(settings = next) }
        engine.updateSettings(next)
    }

    private fun syncEngine() {
        val s = _uiState.value
        engine.reconfigure(
            mode = s.currentMode,
            videoSubMode = s.videoSubMode,
            frontCamera = s.isFrontCamera,
            videoQuality = s.videoQuality,
            manual = s.manualControls,
            settings = s.settings,
            bokehAperture = s.bokehApertureValue
        )
    }

    private fun showBanner(message: String) {
        _uiState.update { it.copy(statusBanner = message) }
        bannerClearJob?.cancel()
        bannerClearJob = viewModelScope.launch {
            delay(2000)
            _uiState.update { it.copy(statusBanner = null) }
        }
    }

    private fun startRecordingMonitor() {
        recordingTimerJob?.cancel()
        recordingTimerJob = viewModelScope.launch {
            val startMs = System.currentTimeMillis()
            while (true) {
                val elapsedSec = (System.currentTimeMillis() - startMs) / 1000L
                val audioLvl = engine.getCurrentAudioAmplitudeNormalized()
                _uiState.update {
                    it.copy(
                        recordingDurationSec = elapsedSec,
                        audioLevelNormalized = audioLvl
                    )
                }
                delay(150)
            }
        }
    }

    private fun stopRecordingMonitor() {
        recordingTimerJob?.cancel()
        recordingTimerJob = null
        _uiState.update { it.copy(recordingDurationSec = 0L, audioLevelNormalized = 0f) }
    }

    override fun onCleared() {
        super.onCleared()
        releaseCamera()
    }
}
