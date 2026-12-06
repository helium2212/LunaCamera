package com.lunacamera.app.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.RggbChannelVector
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Range
import android.util.Size
import android.view.Surface
import com.lunacamera.app.color.CanonPhotoProcessor
import com.lunacamera.app.color.ColorScienceProfiles
import com.lunacamera.app.color.LunaGlVideoRenderer
import com.lunacamera.app.hardware.CameraDeviceResolver
import com.lunacamera.app.hardware.DeviceProfile
import com.lunacamera.app.hardware.ResolvedCameraTopology
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.Executor
import kotlin.math.abs

class LunaCameraEngine(
    private val context: Context,
    private val profile: DeviceProfile
) {
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    val topology: ResolvedCameraTopology = CameraDeviceResolver.resolve(cameraManager, profile)

    private val glRenderer = LunaGlVideoRenderer()
    private val processingScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var previewRequestBuilder: CaptureRequest.Builder? = null
    private var imageReader: ImageReader? = null
    private var currentCharacteristics: CameraCharacteristics? = null
    private var currentCameraId: String = topology.mainBackCameraId

    private var previewDisplaySurface: Surface? = null
    private var previewDisplayWidth: Int = 1080
    private var previewDisplayHeight: Int = 1920
    private var glCameraInputSurface: Surface? = null

    private var mediaRecorder: MediaRecorder? = null
    private var pendingVideoTarget: PendingVideoTarget? = null
    private var isRecordingInternal: Boolean = false

    private var currentMode: CaptureMode = CaptureMode.PHOTO_12MP
    private var isFrontCamera: Boolean = false
    private var currentVideoQuality: VideoQuality = VideoQuality.UHD_4K_30
    private var currentManual: ManualControlsState = ManualControlsState()
    private var currentSettings: CameraSettings = CameraSettings()
    private var currentZoomRatio: Float = 1.0f
    private var lastFocusNormX: Float = 0.5f
    private var lastFocusNormY: Float = 0.45f
    private var currentBokehAperture: Float = 2.0f

    var onStatusMessage: ((String) -> Unit)? = null
    var onMediaSaved: ((Uri) -> Unit)? = null
    var onCapturingChanged: ((Boolean) -> Unit)? = null
    var onRecordingStateChanged: ((Boolean) -> Unit)? = null

    fun startThread() {
        if (cameraThread == null) {
            cameraThread = HandlerThread("LunaCamera2Thread").apply { start() }
            cameraHandler = Handler(cameraThread!!.looper)
        }
    }

    fun attachPreviewSurface(surface: Surface, width: Int, height: Int) {
        previewDisplaySurface = surface
        previewDisplayWidth = width
        previewDisplayHeight = height
        startThread()
        openCameraForCurrentConfig()
    }

    fun updatePreviewDimensions(width: Int, height: Int) {
        previewDisplayWidth = width
        previewDisplayHeight = height
        glRenderer.updatePreviewSize(width, height)
    }

    fun detachAndClose() {
        if (isRecordingInternal) {
            stopVideoRecording()
        }
        closeCameraInternal()
        glRenderer.release()
        previewDisplaySurface = null
        cameraThread?.quitSafely()
        cameraThread = null
        cameraHandler = null
    }

    fun reconfigure(
        mode: CaptureMode,
        frontCamera: Boolean,
        videoQuality: VideoQuality,
        manual: ManualControlsState,
        settings: CameraSettings,
        bokehAperture: Float
    ) {
        val needsReopen = mode != currentMode ||
            frontCamera != isFrontCamera ||
            (mode == CaptureMode.VIDEO && videoQuality != currentVideoQuality)

        currentMode = mode
        isFrontCamera = frontCamera
        currentVideoQuality = videoQuality
        currentManual = manual
        currentSettings = settings
        currentBokehAperture = bokehAperture

        updateShaderForCurrentMode()
        glRenderer.setFrontMirrored(frontCamera)

        if (needsReopen && previewDisplaySurface != null) {
            currentZoomRatio = if (mode == CaptureMode.ULTRAWIDE && topology.ultraWideViaLogicalZoom && !frontCamera) {
                topology.ultraWideMinZoomRatio
            } else {
                1.0f
            }
            openCameraForCurrentConfig()
        } else {
            applyLiveControlsToPreview()
        }
    }

    fun updateManualControls(manual: ManualControlsState) {
        currentManual = manual
        applyLiveControlsToPreview()
    }

    fun updateSettings(settings: CameraSettings) {
        currentSettings = settings
        updateShaderForCurrentMode()
        applyLiveControlsToPreview()
    }

    fun updateBokehAperture(aperture: Float) {
        currentBokehAperture = aperture
    }

    fun setZoomRatio(zoom: Float) {
        currentZoomRatio = zoom
        applyLiveControlsToPreview()
    }

    fun triggerTapFocus(normX: Float, normY: Float) {
        lastFocusNormX = normX.coerceIn(0.05f, 0.95f)
        lastFocusNormY = normY.coerceIn(0.05f, 0.95f)
        val chars = currentCharacteristics ?: return
        val session = captureSession ?: return
        val builder = previewRequestBuilder ?: return
        val handler = cameraHandler ?: return

        val sensorRect = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return
        val centerX = (lastFocusNormY * sensorRect.width()).toInt().coerceIn(0, sensorRect.width())
        val centerY = ((1f - lastFocusNormX) * sensorRect.height()).toInt().coerceIn(0, sensorRect.height())
        val halfW = (sensorRect.width() * 0.08f).toInt()
        val halfH = (sensorRect.height() * 0.08f).toInt()
        val region = Rect(
            (centerX - halfW).coerceAtLeast(0),
            (centerY - halfH).coerceAtLeast(0),
            (centerX + halfW).coerceAtMost(sensorRect.width()),
            (centerY + halfH).coerceAtMost(sensorRect.height())
        )
        val meteringRect = MeteringRectangle(region, MeteringRectangle.METERING_WEIGHT_MAX - 1)

        handler.post {
            runCatching {
                if (currentManual.focusNormalized == null) {
                    builder.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(meteringRect))
                    builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
                    builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
                }
                builder.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(meteringRect))
                session.capture(builder.build(), null, handler)

                builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE)
                if (currentManual.focusNormalized == null) {
                    builder.set(
                        CaptureRequest.CONTROL_AF_MODE,
                        if (currentMode == CaptureMode.VIDEO) CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                        else CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                    )
                }
                session.setRepeatingRequest(builder.build(), null, handler)
            }
        }
    }

    private fun updateShaderForCurrentMode() {
        val shaderParams = if (currentMode == CaptureMode.VIDEO) {
            ColorScienceProfiles.forVideo(currentSettings.videoColorStyle, profile.lunaUltraShadowLift)
        } else {
            val effectiveStyle = if (currentMode == CaptureMode.PORTRAIT) {
                com.lunacamera.app.color.PhotoColorStyle.CANON_PORTRAIT
            } else {
                currentSettings.photoColorStyle
            }
            ColorScienceProfiles.forPhotoPreview(effectiveStyle, profile.canonWarmthBias)
        }
        glRenderer.updateColorParams(shaderParams)
    }

    private fun resolveActiveCameraId(): String {
        if (isFrontCamera && topology.frontCameraId != null) {
            return topology.frontCameraId
        }
        if (currentMode == CaptureMode.ULTRAWIDE &&
            topology.effectiveHasUltraWide &&
            topology.ultraWideCameraId != null
        ) {
            return topology.ultraWideCameraId
        }
        return topology.mainBackCameraId
    }

    @SuppressLint("MissingPermission")
    private fun openCameraForCurrentConfig() {
        val handler = cameraHandler ?: return
        handler.post {
            closeCameraInternal()
            val targetId = resolveActiveCameraId()
            currentCameraId = targetId
            val chars = runCatching { cameraManager.getCameraCharacteristics(targetId) }.getOrNull() ?: return@post
            currentCharacteristics = chars
            updateShaderForCurrentMode()

            runCatching {
                cameraManager.openCamera(targetId, object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        cameraDevice = camera
                        createCameraSession(camera, chars)
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        cameraDevice = null
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        cameraDevice = null
                        onStatusMessage?.invoke("Camera2 error ($error)")
                    }
                }, handler)
            }.onFailure {
                onStatusMessage?.invoke("Không thể mở camera: ${it.localizedMessage}")
            }
        }
    }

    private fun createCameraSession(camera: CameraDevice, chars: CameraCharacteristics) {
        val displaySurface = previewDisplaySurface ?: return
        val handler = cameraHandler ?: return

        val previewBufferSize = chooseOptimalStreamSize(chars)
        val glInput = glRenderer.initialize(
            previewSurface = displaySurface,
            surfaceWidth = previewDisplayWidth,
            surfaceHeight = previewDisplayHeight,
            bufferWidth = previewBufferSize.width,
            bufferHeight = previewBufferSize.height
        )
        glCameraInputSurface = glInput
        glRenderer.setFrontMirrored(isFrontCamera)

        val outputConfigs = mutableListOf(OutputConfiguration(glInput))

        if (currentMode != CaptureMode.VIDEO) {
            val captureSize = chooseStillCaptureSize(chars)
            val reader = ImageReader.newInstance(captureSize.width, captureSize.height, ImageFormat.JPEG, 2)
            reader.setOnImageAvailableListener({ r ->
                val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
                val buffer = image.planes[0].buffer
                val bytes = ByteArray(buffer.remaining())
                buffer.get(bytes)
                image.close()
                processAndSaveCapturedPhoto(bytes)
            }, handler)
            imageReader = reader
            outputConfigs.add(OutputConfiguration(reader.surface))
        }

        val executor = Executor { cmd -> handler.post(cmd) }
        val sessionConfig = SessionConfiguration(
            SessionConfiguration.SESSION_REGULAR,
            outputConfigs,
            executor,
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    captureSession = session
                    startRepeatingPreview(camera, session, glInput, chars)
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    onStatusMessage?.invoke("Cấu hình phiên Camera2 thất bại")
                }
            }
        )

        runCatching {
            camera.createCaptureSession(sessionConfig)
        }.onFailure {
            onStatusMessage?.invoke("Lỗi tạo phiên camera: ${it.localizedMessage}")
        }
    }

    private fun startRepeatingPreview(
        camera: CameraDevice,
        session: CameraCaptureSession,
        glInputSurface: Surface,
        chars: CameraCharacteristics
    ) {
        val template = if (currentMode == CaptureMode.VIDEO) {
            CameraDevice.TEMPLATE_RECORD
        } else {
            CameraDevice.TEMPLATE_PREVIEW
        }
        val builder = camera.createCaptureRequest(template).apply {
            addTarget(glInputSurface)
        }
        previewRequestBuilder = builder
        applyHardwareAndManualParameters(builder, chars, isStillCapture = false)
        runCatching {
            session.setRepeatingRequest(builder.build(), null, cameraHandler)
        }
    }

    private fun applyLiveControlsToPreview() {
        val handler = cameraHandler ?: return
        val session = captureSession ?: return
        val builder = previewRequestBuilder ?: return
        val chars = currentCharacteristics ?: return
        handler.post {
            applyHardwareAndManualParameters(builder, chars, isStillCapture = false)
            runCatching {
                session.setRepeatingRequest(builder.build(), null, handler)
            }
        }
    }

    private fun applyHardwareAndManualParameters(
        builder: CaptureRequest.Builder,
        chars: CameraCharacteristics,
        isStillCapture: Boolean
    ) {
        // 1. General 3A & Tone quality
        builder.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)

        // OriginOS 5 (iQOO Z10x) optimization: avoid heavy EDGE_MODE_HIGH_QUALITY during high-fps preview
        if (profile.originOsEdgeModeWorkaround && !isStillCapture) {
            builder.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_FAST)
            builder.set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_FAST)
        } else {
            builder.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_HIGH_QUALITY)
            builder.set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY)
        }

        // 2. Stabilization (Pixel 7a OIS+EIS Preview Stab API 33+, iQOO Z10x OIS+EIS Video Stab)
        if (currentSettings.enableStabilization) {
            val oisModes = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION).orEmpty()
            if (profile.enableOisByDefault && oisModes.contains(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON)) {
                builder.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON)
            }
            if (currentMode == CaptureMode.VIDEO && profile.enableEisByDefault) {
                val eisModes = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES).orEmpty()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    profile.usePreviewStabilizationApi33 &&
                    eisModes.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION)
                ) {
                    builder.set(
                        CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                        CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION
                    )
                } else if (eisModes.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON)) {
                    builder.set(
                        CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                        CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON
                    )
                }
            }
        }

        // 3. Video FPS target locking (30fps / 60fps)
        if (currentMode == CaptureMode.VIDEO) {
            val targetFps = currentVideoQuality.fps
            val ranges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
            val exact = ranges.firstOrNull { it.lower == targetFps && it.upper == targetFps }
                ?: ranges.firstOrNull { it.upper == targetFps }
                ?: Range(30, 30)
            builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, exact)
        }

        // 4. Zoom Ratio & Uncropped Max Resolution Mode
        val isFullResMax = currentMode == CaptureMode.FULL_RES_UNCROPPED && !isFrontCamera
        if (isFullResMax && isStillCapture && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && topology.mainFullResUsesMaxPixelMode) {
            builder.set(CaptureRequest.SENSOR_PIXEL_MODE, CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION)
            val maxActive = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE_MAXIMUM_RESOLUTION)
            if (maxActive != null) {
                builder.set(CaptureRequest.SCALER_CROP_REGION, maxActive)
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val zoomRange = chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
            if (zoomRange != null) {
                val clamped = currentZoomRatio.coerceIn(zoomRange.lower, zoomRange.upper)
                builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, clamped)
            }
        }

        // 5. Lumia Manual ISO & Shutter Speed
        val manualIso = currentManual.isoValue
        val manualShutter = currentManual.shutterSpeedNs
        if (manualIso != null || manualShutter != null) {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            val iso = (manualIso ?: 200).coerceIn(topology.isoRange.lower, topology.isoRange.upper)
            val exp = (manualShutter ?: 16_666_666L).coerceIn(
                topology.exposureTimeRangeNs.lower,
                topology.exposureTimeRangeNs.upper
            )
            builder.set(CaptureRequest.SENSOR_SENSITIVITY, iso)
            builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exp)
        } else {
            val aeMode = when (currentManual.flashMode) {
                FlashMode.AUTO -> CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH
                FlashMode.ON -> if (currentMode == CaptureMode.VIDEO) CameraMetadata.CONTROL_AE_MODE_ON else CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH
                FlashMode.OFF -> CameraMetadata.CONTROL_AE_MODE_ON
            }
            builder.set(CaptureRequest.CONTROL_AE_MODE, aeMode)
            val clampedEv = currentManual.evCompensationSteps.coerceIn(topology.evRange.lower, topology.evRange.upper)
            builder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, clampedEv)
        }

        // Flash torch in video mode
        if (currentMode == CaptureMode.VIDEO && currentManual.flashMode == FlashMode.ON) {
            builder.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_TORCH)
        } else if (currentManual.flashMode == FlashMode.OFF) {
            builder.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_OFF)
        } else if (isStillCapture && currentManual.flashMode == FlashMode.ON) {
            builder.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_SINGLE)
        }

        // 6. Lumia Manual Focus
        val focusNorm = currentManual.focusNormalized
        if (focusNorm != null && topology.minFocusDistance > 0f) {
            builder.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
            val diopters = (focusNorm.coerceIn(0f, 1f)) * topology.minFocusDistance
            builder.set(CaptureRequest.LENS_FOCUS_DISTANCE, diopters)
        } else {
            builder.set(
                CaptureRequest.CONTROL_AF_MODE,
                if (currentMode == CaptureMode.VIDEO) CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                else CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE
            )
        }

        // 7. Lumia White Balance (Auto or Manual Kelvin Gains)
        val kelvin = currentManual.whiteBalance.kelvin
        if (kelvin == null) {
            builder.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO)
        } else {
            builder.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF)
            builder.set(CaptureRequest.COLOR_CORRECTION_MODE, CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
            builder.set(CaptureRequest.COLOR_CORRECTION_GAINS, kelvinToRggbGains(kelvin))
        }
    }

    private fun kelvinToRggbGains(kelvin: Int): RggbChannelVector {
        // Approximate physical daylight-referenced RGGB white balance multipliers
        return when {
            kelvin <= 3200 -> RggbChannelVector(1.35f, 1.0f, 1.0f, 2.25f) // Tungsten cool compensation
            kelvin <= 4400 -> RggbChannelVector(1.62f, 1.0f, 1.0f, 1.78f) // Fluorescent
            kelvin <= 5700 -> RggbChannelVector(1.88f, 1.0f, 1.0f, 1.52f) // Daylight
            else -> RggbChannelVector(2.12f, 1.0f, 1.0f, 1.32f)           // Cloudy warm
        }
    }

    fun capturePhoto() {
        val handler = cameraHandler ?: return
        val camera = cameraDevice ?: return
        val session = captureSession ?: return
        val reader = imageReader ?: return
        val chars = currentCharacteristics ?: return

        onCapturingChanged?.invoke(true)
        handler.post {
            runCatching {
                val captureBuilder = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                    addTarget(reader.surface)
                    set(CaptureRequest.JPEG_QUALITY, 98.toByte())
                    val sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
                    val jpegOrientation = if (isFrontCamera) {
                        (sensorOrientation) % 360
                    } else {
                        sensorOrientation % 360
                    }
                    set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation)
                }
                applyHardwareAndManualParameters(captureBuilder, chars, isStillCapture = true)

                session.capture(
                    captureBuilder.build(),
                    object : CameraCaptureSession.CaptureCallback() {
                        override fun onCaptureCompleted(
                            session: CameraCaptureSession,
                            request: CaptureRequest,
                            result: TotalCaptureResult
                        ) {
                            // Photo bytes handled asynchronously in ImageReader callback
                        }
                    },
                    handler
                )
            }.onFailure {
                onCapturingChanged?.invoke(false)
                onStatusMessage?.invoke("Lỗi chụp ảnh: ${it.localizedMessage}")
            }
        }
    }

    private fun processAndSaveCapturedPhoto(rawJpegBytes: ByteArray) {
        val mode = currentMode
        val front = isFrontCamera
        val settings = currentSettings
        val fx = lastFocusNormX
        val fy = lastFocusNormY
        val aperture = currentBokehAperture

        processingScope.launch {
            try {
                // Convert aperture f/1.4..f/5.6 into bokeh blur strength 0.95..0.25
                val bokehStrength = ((6.0f - aperture) / 4.6f).coerceIn(0.25f, 0.95f)
                val effectiveStyle = if (mode == CaptureMode.PORTRAIT) {
                    com.lunacamera.app.color.PhotoColorStyle.CANON_PORTRAIT
                } else {
                    settings.photoColorStyle
                }

                val processed = CanonPhotoProcessor.processJpeg(
                    rawJpegBytes = rawJpegBytes,
                    options = CanonPhotoProcessor.ProcessOptions(
                        style = effectiveStyle,
                        deviceWarmthBias = profile.canonWarmthBias,
                        targetStandard12Mp = (mode == CaptureMode.PHOTO_12MP && !front),
                        preserveUncroppedMaxRes = (mode == CaptureMode.FULL_RES_UNCROPPED),
                        applyPortraitEnhancement = (mode == CaptureMode.PORTRAIT),
                        applyBokehBlur = (mode == CaptureMode.BOKEH),
                        bokehStrength = bokehStrength,
                        mirrorHorizontal = (front && settings.mirrorFrontPhoto),
                        focusPointNormalizedX = fx,
                        focusPointNormalizedY = fy,
                        jpegQuality = 96
                    )
                )

                val savedUri = MediaSaver.savePhotoJpeg(
                    context = context,
                    jpegBytes = processed,
                    modeTag = mode.name,
                    colorProfileTag = effectiveStyle.badge
                )

                if (savedUri != null) {
                    onMediaSaved?.invoke(savedUri)
                    val msg = when (mode) {
                        CaptureMode.FULL_RES_UNCROPPED -> "Đã lưu ảnh MAX không crop (${effectiveStyle.badge})"
                        CaptureMode.PHOTO_12MP -> "Đã lưu ảnh 12MP (${effectiveStyle.badge})"
                        CaptureMode.ULTRAWIDE -> "Đã lưu ảnh góc rộng 0.5x (${effectiveStyle.badge})"
                        CaptureMode.PORTRAIT -> "Đã lưu ảnh chân dung (${effectiveStyle.badge})"
                        CaptureMode.BOKEH -> "Đã lưu ảnh xóa phông f/${"%.1f".format(aperture)}"
                        CaptureMode.VIDEO -> "Đã lưu"
                    }
                    onStatusMessage?.invoke(msg)
                } else {
                    onStatusMessage?.invoke("Không thể lưu ảnh vào DCIM/LunaCamera")
                }
            } catch (e: Exception) {
                onStatusMessage?.invoke("Lỗi xử lý màu Canon: ${e.localizedMessage}")
            } finally {
                onCapturingChanged?.invoke(false)
            }
        }
    }

    fun startVideoRecording() {
        if (isRecordingInternal) return
        val quality = currentVideoQuality
        val target = MediaSaver.createVideoTarget(context, quality.label)
        if (target == null) {
            onStatusMessage?.invoke("Không thể tạo tệp video trong DCIM/LunaCamera")
            return
        }

        try {
            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }

            val bitrate = when (quality) {
                VideoQuality.UHD_4K_60 -> profile.videoBitrate4k60
                VideoQuality.UHD_4K_30 -> profile.videoBitrate4k30
                VideoQuality.FHD_60 -> profile.videoBitrate1080p60
                VideoQuality.FHD_30 -> profile.videoBitrate1080p30
            }

            val useHevc = currentSettings.preferHevcVideo &&
                (quality == VideoQuality.UHD_4K_30 || quality == VideoQuality.UHD_4K_60 || profile.preferHevcFor4k)

            recorder.apply {
                setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
                setVideoSource(MediaRecorder.VideoSource.SURFACE)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setOutputFile(target.pfd.fileDescriptor)

                // High-quality stereo audio (48kHz, 256/320kbps AAC-LC)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioChannels(2)
                setAudioSamplingRate(profile.audioSampleRateHz)
                setAudioEncodingBitRate(currentSettings.audioBitrateKbps * 1000)

                // Hardware video encoding (HEVC / H.264) receiving real-time GPU Insta360 Luna Ultra frames!
                setVideoEncoder(
                    if (useHevc) MediaRecorder.VideoEncoder.HEVC
                    else MediaRecorder.VideoEncoder.H264
                )
                // Standard CTS-compliant hardware encoder dimensions + orientation hint (prevents MediaTek/OriginOS prepare() errors)
                setVideoSize(quality.width, quality.height)
                setOrientationHint(if (isFrontCamera) 270 else 90)
                setVideoFrameRate(quality.fps)
                setVideoEncodingBitRate(bitrate)
                prepare()
            }

            val recSurface = recorder.surface
            glRenderer.startRecordingToSurface(recSurface, quality.width, quality.height)
            recorder.start()

            mediaRecorder = recorder
            pendingVideoTarget = target
            isRecordingInternal = true
            onRecordingStateChanged?.invoke(true)
            onStatusMessage?.invoke("Đang quay ${quality.label}fps • ${currentSettings.videoColorStyle.badge}")
        } catch (e: Exception) {
            glRenderer.stopRecording()
            runCatching { mediaRecorder?.release() }
            mediaRecorder = null
            MediaSaver.finalizeVideoTarget(context, target, keepFile = false)
            pendingVideoTarget = null
            isRecordingInternal = false
            onRecordingStateChanged?.invoke(false)
            onStatusMessage?.invoke("Lỗi quay video (${quality.label}): ${e.localizedMessage}")
        }
    }

    fun stopVideoRecording() {
        if (!isRecordingInternal) return
        isRecordingInternal = false
        glRenderer.stopRecording()

        val recorder = mediaRecorder
        val target = pendingVideoTarget
        mediaRecorder = null
        pendingVideoTarget = null

        var savedOk = false
        try {
            recorder?.stop()
            savedOk = true
        } catch (_: Exception) {
            savedOk = false
        } finally {
            runCatching { recorder?.reset() }
            runCatching { recorder?.release() }
        }

        if (target != null) {
            MediaSaver.finalizeVideoTarget(context, target, keepFile = savedOk)
            if (savedOk) {
                onMediaSaved?.invoke(target.uri)
                onStatusMessage?.invoke("Đã lưu video ${currentVideoQuality.label}fps (${currentSettings.videoColorStyle.badge})")
            }
        }
        onRecordingStateChanged?.invoke(false)
    }

    fun getCurrentAudioAmplitudeNormalized(): Float {
        if (!isRecordingInternal) return 0f
        return runCatching {
            val amp = mediaRecorder?.maxAmplitude ?: 0
            (amp.toFloat() / 24000f).coerceIn(0f, 1f)
        }.getOrDefault(0f)
    }

    private fun chooseOptimalStreamSize(chars: CameraCharacteristics): Size {
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return Size(1920, 1080)
        val sizes = map.getOutputSizes(android.graphics.SurfaceTexture::class.java).orEmpty()
        if (sizes.isEmpty()) return Size(1920, 1080)

        if (currentMode == CaptureMode.VIDEO) {
            val targetW = currentVideoQuality.width
            val targetH = currentVideoQuality.height
            return sizes.firstOrNull { it.width == targetW && it.height == targetH }
                ?: sizes.minByOrNull { abs(it.width - targetW) + abs(it.height - targetH) }
                ?: Size(1920, 1080)
        }

        // Photo viewfinder prefers crisp 4:3 sensor-matched preview (~1440x1080 or 1920x1440)
        val targetRatio = 4f / 3f
        return sizes
            .filter { it.width <= 1920 && it.height <= 1440 }
            .minByOrNull { abs((it.width.toFloat() / it.height.toFloat()) - targetRatio) * 1000f + abs(1440 - it.width) }
            ?: Size(1440, 1080)
    }

    private fun chooseStillCaptureSize(chars: CameraCharacteristics): Size {
        if (isFrontCamera) {
            return topology.frontMaxSize ?: CameraDeviceResolver.findMaxUncroppedJpegSize(chars).first
        }
        return when (currentMode) {
            CaptureMode.FULL_RES_UNCROPPED -> topology.mainFullResSize
            CaptureMode.ULTRAWIDE -> topology.ultraWideMaxSize ?: topology.mainStandard12MpSize
            CaptureMode.PHOTO_12MP,
            CaptureMode.PORTRAIT,
            CaptureMode.BOKEH,
            CaptureMode.VIDEO -> topology.mainStandard12MpSize
        }
    }

    private fun closeCameraInternal() {
        runCatching { captureSession?.stopRepeating() }
        runCatching { captureSession?.close() }
        captureSession = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        runCatching { imageReader?.close() }
        imageReader = null
        previewRequestBuilder = null
    }
}
