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
import android.hardware.camera2.params.TonemapCurve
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
import com.lunacamera.app.color.PhotoColorStyle
import com.lunacamera.app.color.RawBayerFrame
import com.lunacamera.app.color.RawMetadata
import com.lunacamera.app.color.RawNightSightProcessor
import com.lunacamera.app.color.SmartAwbEngine
import com.lunacamera.app.color.YuvSensorConverter
import com.lunacamera.app.color.YuvSensorFrame
import com.lunacamera.app.hardware.CameraDeviceResolver
import com.lunacamera.app.hardware.DeviceProfile
import com.lunacamera.app.hardware.GyroStabilizer
import com.lunacamera.app.hardware.SupportedHardwareTier
import com.lunacamera.app.hardware.ResolvedCameraTopology
import com.lunacamera.app.hardware.SensorTuningProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executor
import kotlin.math.abs

class LunaCameraEngine(
    private val context: Context,
    private val profile: DeviceProfile
) {
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    val topology: ResolvedCameraTopology = CameraDeviceResolver.resolve(cameraManager, profile)

    private val glRenderer = LunaGlVideoRenderer()
    private val gyroStabilizer = GyroStabilizer(context)
    private val smartAf = SmartAutofocusController()
    private val processingScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var previewRequestBuilder: CaptureRequest.Builder? = null
    private var imageReader: ImageReader? = null
    private var rawImageReader: ImageReader? = null
    private var isUsingRawNightSession: Boolean = false
    private var forceJpegStillFallback: Boolean = false
    private var currentCharacteristics: CameraCharacteristics? = null
    private var currentCameraId: String = topology.mainBackCameraId

    private var previewDisplaySurface: Surface? = null
    private var previewDisplayWidth: Int = 1080
    private var previewDisplayHeight: Int = 1920
    private var glCameraInputSurface: Surface? = null

    private var mediaRecorder: MediaRecorder? = null
    private var pendingVideoTarget: PendingVideoTarget? = null
    private var isRecordingInternal: Boolean = false

    private var currentMode: CaptureMode = CaptureMode.PHOTO_16MP
    private var isFrontCamera: Boolean = false
    @Volatile
    private var deviceOrientationDeg: Int = 0
    private var currentVideoQuality: VideoQuality = VideoQuality.UHD_4K_30
    private var currentVideoSubMode: LunaVideoSubMode = LunaVideoSubMode.STANDARD
    private var currentManual: ManualControlsState = ManualControlsState()
    private var currentSettings: CameraSettings = CameraSettings()
    private var currentZoomRatio: Float = 1.0f
    private var lastFocusNormX: Float = 0.5f
    private var lastFocusNormY: Float = 0.45f
    private var currentBokehAperture: Float = 2.0f
    private var forceStandardFallbackForMaxRes: Boolean = false

    // Multi-Frame Noise Reduction (MFNR) burst collector
    private val burstLock = Any()
    private val burstFrames = mutableListOf<ByteArray>()
    private val rawBurstFrames = mutableListOf<RawBayerFrame>()
    private val yuvBurstFrames = mutableListOf<YuvSensorFrame>()
    @Volatile private var lastWbGainR: Float = 1.85f
    @Volatile private var lastWbGainG: Float = 1.00f
    @Volatile private var lastWbGainB: Float = 1.55f
    private var expectedBurstCount: Int = 1
    private var isCollectingBurst: Boolean = false
    private var burstHasUnderexposedFrame: Boolean = false
    @Volatile
    private var lastAfState: Int = CameraMetadata.CONTROL_AF_STATE_INACTIVE
    @Volatile
    private var lastSensorIso: Int = 200
    @Volatile
    private var lastSensorExposureNs: Long = 16_666_666L
    @Volatile
    private var shakeAtShutter: Float = 0f
    private var pendingAfCaptureRunnable: Runnable? = null
    private var tapAfResetRunnable: Runnable? = null
    private var burstWatchdogRunnable: Runnable? = null

    var onStatusMessage: ((String) -> Unit)? = null
    var onMediaSaved: ((Uri) -> Unit)? = null
    var onCapturingChanged: ((Boolean) -> Unit)? = null
    var onShutterFired: (() -> Unit)? = null
    var onRecordingStateChanged: ((Boolean) -> Unit)? = null

    fun startThread() {
        if (cameraThread == null) {
            cameraThread = HandlerThread("LunaCamera2Thread").apply { start() }
            cameraHandler = Handler(cameraThread!!.looper)
        }
    }

    fun updateDeviceOrientation(degrees: Int) {
        deviceOrientationDeg = ((degrees % 360) + 360) % 360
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
        gyroStabilizer.stop()
        closeCameraInternal()
        glRenderer.release()
        previewDisplaySurface = null
        cameraThread?.quitSafely()
        cameraThread = null
        cameraHandler = null
    }

    fun reconfigure(
        mode: CaptureMode,
        videoSubMode: LunaVideoSubMode,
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
        currentVideoSubMode = videoSubMode
        isFrontCamera = frontCamera
        currentVideoQuality = videoQuality
        currentManual = manual
        currentSettings = settings
        currentBokehAperture = bokehAperture

        updateSoftwareEisState()
        updateShaderForCurrentMode()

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
        updateShaderForCurrentMode()
        applyLiveControlsToPreview()
    }

    fun updateSettings(settings: CameraSettings) {
        currentSettings = settings
        updateSoftwareEisState()
        updateShaderForCurrentMode()
        applyLiveControlsToPreview()
    }

    private fun updateSoftwareEisState() {
        val isNonOisHardware = (profile.tier == SupportedHardwareTier.VIVO_IQOO_Z10X_CN || !profile.enableOisByDefault)
        val wantVideoEis = currentSettings.enableStabilization &&
            currentMode == CaptureMode.VIDEO &&
            !isFrontCamera &&
            isNonOisHardware
        // Keep Gyroscope active on rear camera for BOTH iQOO Z10x EIS/Shutter Lock AND v14.0 Smart AF Motion Unlock!
        val wantGyroSensor = wantVideoEis || !isFrontCamera

        if (wantGyroSensor) {
            if (!gyroStabilizer.isEnabled) gyroStabilizer.start()
        } else {
            if (gyroStabilizer.isEnabled) gyroStabilizer.stop()
        }
        glRenderer.setSoftwareEis(wantVideoEis, if (wantVideoEis) gyroStabilizer else null)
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
        val sensorOrient = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val effX = if (isFrontCamera) 1f - lastFocusNormX else lastFocusNormX
        val mappedX = if (sensorOrient == 270) 1f - lastFocusNormY else lastFocusNormY
        val mappedY = if (sensorOrient == 270) effX else 1f - effX

        val centerX = (mappedX * sensorRect.width()).toInt().coerceIn(0, sensorRect.width())
        val centerY = (mappedY * sensorRect.height()).toInt().coerceIn(0, sensorRect.height())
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
                tapAfResetRunnable?.let { handler.removeCallbacks(it) }
                if (currentManual.focusNormalized == null) {
                    builder.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(meteringRect))
                    builder.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_AUTO)
                    builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
                }
                builder.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(meteringRect))
                session.capture(builder.build(), previewAfTrackerCallback, handler)

                // v14.0 Smart AF: hold tap-to-focus lock while phone is steady; SmartAutofocusController
                // automatically unlocks back to Continuous PDAF the instant user pans/moves!
                smartAf.onUserTapFocus()
                builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE)
                session.setRepeatingRequest(builder.build(), previewAfTrackerCallback, handler)
            }
        }
    }

    private fun wbShaderWarmthOffset(wb: WhiteBalanceOption): Float = when (wb) {
        WhiteBalanceOption.AUTO -> 0.0f
        WhiteBalanceOption.CLOUDY -> 0.055f
        WhiteBalanceOption.DAYLIGHT -> 0.022f
        WhiteBalanceOption.FLUORESCENT -> -0.025f
        WhiteBalanceOption.TUNGSTEN -> -0.065f
    }

    private fun activeSensorTuning(): SensorTuningProfile {
        val isUw = (!isFrontCamera && (currentMode == CaptureMode.ULTRAWIDE || currentZoomRatio < 0.85f))
        return SensorTuningProfile.resolve(profile, isFrontCamera, isUw)
    }

    private fun updateShaderForCurrentMode() {
        val sensorTune = activeSensorTuning()
        val wbOffset = wbShaderWarmthOffset(currentManual.whiteBalance)
        val hdrActive = currentManual.hdrMode != HdrMode.OFF
        val shaderParams = if (currentMode == CaptureMode.VIDEO) {
            ColorScienceProfiles.forVideo(
                style = currentSettings.videoColorStyle,
                deviceShadowLift = sensorTune.videoShadowLift,
                manualWbWarmthOffset = wbOffset,
                hdrActive = hdrActive,
                stageModeActive = (currentVideoSubMode == LunaVideoSubMode.STAGE),
                pureVideoModeActive = (currentVideoSubMode == LunaVideoSubMode.PURE_VIDEO),
                cinemaScope235 = (currentSettings.videoAspectRatio == VideoAspectRatio.CINEMA_235),
                shadowSliderOffset = currentManual.shadowSliderBias * 0.45f,
                sensorCasScale = sensorTune.videoCasScale,
                sensorHighlightRollBoost = sensorTune.videoHighlightRollBoost,
                // v26.0 Locked-60fps GPU Budget: disable heavy 5-tap spatial & Ping-Pong 3DNR passes at 60fps
                // so Mali-G710 / Mali-G615 sustain < 3.5ms/frame with zero frame drops!
                videoDenoiseStrength = if (currentVideoQuality.fps >= 60) 0.0f else when {
                    lastSensorIso >= 500 -> 0.54f
                    lastSensorIso >= 180 -> 0.30f
                    else -> 0.10f
                },
                temporal3dnrStrength = if (currentVideoQuality.fps >= 60) 0.0f else when {
                    currentVideoSubMode == LunaVideoSubMode.PURE_VIDEO -> 0.74f
                    lastSensorIso >= 450 -> 0.60f
                    lastSensorIso >= sensorTune.videoTemporal3dnrIsoThreshold -> 0.44f
                    else -> 0.0f
                }
            )
        } else {
            val effectiveStyle = currentSettings.photoColorStyle
            ColorScienceProfiles.forPhotoPreview(
                style = effectiveStyle,
                deviceWarmthBias = sensorTune.canonWarmthBias,
                manualWbWarmthOffset = wbOffset,
                hdrActive = hdrActive || (currentMode == CaptureMode.NIGHT_SIGHT),
                shadowSliderOffset = currentManual.shadowSliderBias * 0.45f + (if (currentMode == CaptureMode.NIGHT_SIGHT) 0.14f else 0f)
            ).copy(
                videoDenoiseStrength = when {
                    currentMode == CaptureMode.NIGHT_SIGHT -> 0.42f
                    lastSensorIso >= 500 -> 0.28f
                    else -> 0.0f
                },
                temporal3dnrStrength = when {
                    currentMode == CaptureMode.NIGHT_SIGHT -> 0.56f
                    lastSensorIso >= 600 -> 0.32f
                    else -> 0.0f
                }
            )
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

    private fun computeOutputOrientationDegrees(chars: CameraCharacteristics): Int {
        val sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION)
            ?: if (isFrontCamera) 270 else 90
        return if (isFrontCamera) {
            (sensorOrientation - deviceOrientationDeg + 360) % 360
        } else {
            (sensorOrientation + deviceOrientationDeg) % 360
        }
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
        val sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: if (isFrontCamera) 270 else 90
        val focalMm = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 4.8f
        val physSize = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        if (physSize != null) {
            gyroStabilizer.setOpticalFov(focalMm, physSize.width, physSize.height)
        }
        updateSoftwareEisState()

        val glInput = glRenderer.initialize(
            previewSurface = displaySurface,
            surfaceWidth = previewDisplayWidth,
            surfaceHeight = previewDisplayHeight,
            bufferWidth = previewBufferSize.width,
            bufferHeight = previewBufferSize.height,
            sensorOrientationDegrees = sensorOrientation,
            frontMirrored = isFrontCamera
        )
        glCameraInputSurface = glInput

        val outputConfigs = mutableListOf(OutputConfiguration(glInput))

        isUsingRawNightSession = false
        if (currentMode != CaptureMode.VIDEO) {
            val rawSize = topology.mainRawSensorSize
            val wantRawNight = (currentMode == CaptureMode.NIGHT_SIGHT &&
                !isFrontCamera &&
                topology.supportsRawSensor &&
                rawSize != null)

            if (wantRawNight && rawSize != null) {
                val rReader = ImageReader.newInstance(rawSize.width, rawSize.height, ImageFormat.RAW_SENSOR, 6)
                rReader.setOnImageAvailableListener({ r ->
                    val image = r.acquireNextImage() ?: return@setOnImageAvailableListener
                    val plane = image.planes[0]
                    val buf = plane.buffer
                    val rowStride = plane.rowStride
                    val w = image.width
                    val h = image.height
                    val shorts = ShortArray(w * h)
                    val rowBytes = ByteArray(rowStride)
                    for (y in 0 until h) {
                        buf.position(y * rowStride)
                        buf.get(rowBytes, 0, minOf(rowStride, buf.remaining()))
                        val dstOff = y * w
                        for (x in 0 until w) {
                            val lo = rowBytes[x * 2].toInt() and 0xFF
                            val hi = rowBytes[x * 2 + 1].toInt() and 0xFF
                            shorts[dstOff + x] = ((hi shl 8) or lo).toShort()
                        }
                    }
                    image.close()

                    var completedRaw: List<RawBayerFrame>? = null
                    synchronized(burstLock) {
                        if (isCollectingBurst) {
                            rawBurstFrames.add(RawBayerFrame(w, h, shorts))
                            if (rawBurstFrames.size >= expectedBurstCount) {
                                completedRaw = rawBurstFrames.toList()
                                rawBurstFrames.clear()
                                isCollectingBurst = false
                            }
                        } else {
                            completedRaw = listOf(RawBayerFrame(w, h, shorts))
                        }
                    }
                    completedRaw?.let { rawList ->
                        burstWatchdogRunnable?.let { handler.removeCallbacks(it) }
                        burstWatchdogRunnable = null
                        processAndSaveRawNightBurst(rawList, chars)
                    }
                }, handler)
                rawImageReader = rReader
                isUsingRawNightSession = true
                outputConfigs.add(OutputConfiguration(rReader.surface))
            }

            val reader = if (!forceJpegStillFallback) {
                val captureSize = chooseYuvStillCaptureSize(chars)
                // v23.0 Direct Uncompressed YUV_420_888 Stream (4-slot memory-safe buffer)
                ImageReader.newInstance(captureSize.width, captureSize.height, ImageFormat.YUV_420_888, 4).apply {
                    setOnImageAvailableListener({ r ->
                        val image = r.acquireNextImage() ?: return@setOnImageAvailableListener
                        val outOrient = computeOutputOrientationDegrees(chars)
                        val yuvFrame = YuvSensorConverter.extractFrame(image, outOrient)
                        image.close()

                        var completedYuv: Pair<List<YuvSensorFrame>, Boolean>? = null
                        synchronized(burstLock) {
                            if (isCollectingBurst) {
                                yuvBurstFrames.add(yuvFrame)
                                if (yuvBurstFrames.size >= expectedBurstCount) {
                                    completedYuv = yuvBurstFrames.toList() to burstHasUnderexposedFrame
                                    yuvBurstFrames.clear()
                                    isCollectingBurst = false
                                    burstHasUnderexposedFrame = false
                                }
                            } else {
                                completedYuv = listOf(yuvFrame) to false
                            }
                        }
                        completedYuv?.let { (frames, hasHighlightFrame) ->
                            burstWatchdogRunnable?.let { handler.removeCallbacks(it) }
                            burstWatchdogRunnable = null
                            processAndSaveYuvBurst(frames, hasHighlightFrame)
                        }
                    }, handler)
                }
            } else {
                val captureSize = chooseStillCaptureSize(chars)
                ImageReader.newInstance(captureSize.width, captureSize.height, ImageFormat.JPEG, 6).apply {
                    setOnImageAvailableListener({ r ->
                        val image = r.acquireNextImage() ?: return@setOnImageAvailableListener
                        val buf = image.planes[0].buffer
                        val bytes = ByteArray(buf.remaining())
                        buf.get(bytes)
                        image.close()

                        var completedJpeg: Pair<List<ByteArray>, Boolean>? = null
                        synchronized(burstLock) {
                            if (isCollectingBurst) {
                                burstFrames.add(bytes)
                                if (burstFrames.size >= expectedBurstCount) {
                                    completedJpeg = burstFrames.toList() to burstHasUnderexposedFrame
                                    burstFrames.clear()
                                    isCollectingBurst = false
                                    burstHasUnderexposedFrame = false
                                }
                            } else {
                                completedJpeg = listOf(bytes) to false
                            }
                        }
                        completedJpeg?.let { (frames, hasHighlightFrame) ->
                            burstWatchdogRunnable?.let { handler.removeCallbacks(it) }
                            burstWatchdogRunnable = null
                            processAndSaveCapturedBurst(frames, hasHighlightFrame)
                        }
                    }, handler)
                }
            }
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
                    if (!forceJpegStillFallback && currentMode != CaptureMode.VIDEO) {
                        forceJpegStillFallback = true
                        onStatusMessage?.invoke("Chuyển sang luồng JPEG chuẩn tương thích HAL...")
                        createCameraSession(camera, chars)
                    } else {
                        onStatusMessage?.invoke("Cấu hình phiên Camera2 thất bại")
                    }
                }
            }
        )

        runCatching {
            camera.createCaptureSession(sessionConfig)
        }.onFailure {
            if (false && !forceStandardFallbackForMaxRes) {
                forceStandardFallbackForMaxRes = true
                createCameraSession(camera, chars)
            } else {
                onStatusMessage?.invoke("Lỗi tạo phiên camera: ${it.localizedMessage}")
            }
        }
    }

    private val previewAfTrackerCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult
        ) {
            result.get(android.hardware.camera2.CaptureResult.CONTROL_AF_STATE)?.let { state ->
                lastAfState = state
                if (state == CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED ||
                    state == CameraMetadata.CONTROL_AF_STATE_PASSIVE_FOCUSED
                ) {
                    val pending = pendingAfCaptureRunnable
                    if (pending != null) {
                        pendingAfCaptureRunnable = null
                        cameraHandler?.removeCallbacks(pending)
                        cameraHandler?.post(pending)
                    }
                }
            }
            result.get(android.hardware.camera2.CaptureResult.SENSOR_SENSITIVITY)?.let {
                if (it > 0) lastSensorIso = ((lastSensorIso * 0.85f) + (it * 0.15f)).toInt().coerceAtLeast(50)
            }
            result.get(android.hardware.camera2.CaptureResult.SENSOR_EXPOSURE_TIME)?.let {
                if (it > 0L) lastSensorExposureNs = it
            }
            result.get(android.hardware.camera2.CaptureResult.SENSOR_NEUTRAL_COLOR_POINT)?.let { ncp ->
                if (ncp.size >= 3) {
                    val r = ncp[0].toFloat()
                    val g = ncp[1].toFloat()
                    val b = ncp[2].toFloat()
                    if (r > 0.05f && g > 0.05f && b > 0.05f) {
                        lastWbGainR = (g / r).coerceIn(1.0f, 3.2f)
                        lastWbGainG = 1.0f
                        lastWbGainB = (g / b).coerceIn(1.0f, 3.2f)
                    }
                }
            }

            // v14.0 Smart AF: 1) Gyro-Motion Tap Unlock, 2) Live Hardware Face-Priority AF/AE Metering
            if (currentManual.focusNormalized == null) {
                val activeBuilder = previewRequestBuilder
                val activeChars = currentCharacteristics
                if (activeBuilder != null && activeChars != null) {
                    if (smartAf.shouldUnlockTapFocus(gyroStabilizer.shakeMagnitudeRadPerSec, currentMode == CaptureMode.VIDEO)) {
                        runCatching {
                            activeBuilder.set(
                                CaptureRequest.CONTROL_AF_MODE,
                                if (currentMode == CaptureMode.VIDEO) CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                                else CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                            )
                            activeBuilder.set(CaptureRequest.CONTROL_AF_REGIONS, null)
                            activeBuilder.set(CaptureRequest.CONTROL_AE_REGIONS, null)
                            session.setRepeatingRequest(activeBuilder.build(), this, cameraHandler)
                        }
                    } else if (!smartAf.isUserTapLocked) {
                        val faces = result.get(android.hardware.camera2.CaptureResult.STATISTICS_FACES)
                        val activeArray = activeChars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
                        val faceRect = smartAf.computeFaceMeteringIfNeeded(faces, activeArray, activeSensorTuning().afMeteringPaddingRatio)
                        if (faceRect != null) {
                            runCatching {
                                activeBuilder.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(faceRect))
                                activeBuilder.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(faceRect))
                                session.setRepeatingRequest(activeBuilder.build(), this, cameraHandler)
                            }
                        }
                    }
                }
            }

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
            session.setRepeatingRequest(builder.build(), previewAfTrackerCallback, cameraHandler)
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
        val manualExposureActive = currentManual.isoValue != null || currentManual.shutterSpeedNs != null
        val wantHwHdr = currentManual.hdrMode == HdrMode.ON && !manualExposureActive
        val sceneModes = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES) ?: IntArray(0)

        // 0. Hardware Widest Physical Aperture (f/1.89 Pixel 7a, f/1.8 iQOO Z10x) & Face-Priority PDAF
        val availApertures = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES) ?: FloatArray(0)
        if (availApertures.isNotEmpty()) {
            builder.set(CaptureRequest.LENS_APERTURE, topology.widestPhysicalAperture)
        }
        val faceModes = chars.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES) ?: IntArray(0)
        if (!isStillCapture && faceModes.contains(CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE)) {
            builder.set(CaptureRequest.STATISTICS_FACE_DETECT_MODE, CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE)
        }
        if (!isStillCapture) {
            builder.set(CaptureRequest.CONTROL_AWB_LOCK, false)
            builder.set(CaptureRequest.CONTROL_AE_LOCK, false)
        }

        // 1. Hardware HDR Scene Mode + High-Quality Tonemap
        if (wantHwHdr && sceneModes.contains(CameraMetadata.CONTROL_SCENE_MODE_HDR)) {
            builder.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_USE_SCENE_MODE)
            builder.set(CaptureRequest.CONTROL_SCENE_MODE, CameraMetadata.CONTROL_SCENE_MODE_HDR)
        } else {
            builder.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
        }

        val isVideoLogMode = (currentMode == CaptureMode.VIDEO &&
            currentSettings.videoColorStyle == com.lunacamera.app.color.VideoColorStyle.INSTA360_LUNA_ILOG)
        val tonemapModes = chars.get(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES) ?: IntArray(0)
        // v27.0: Use FAST ISP pipeline for ALL real-time video (both 30fps and 60fps) to guarantee
        // rock-solid constant framerate, while keeping HIGH_QUALITY for still photos!
        val isHighSpeed60FpsVideo = !isStillCapture && currentMode == CaptureMode.VIDEO

        if (isVideoLogMode && tonemapModes.contains(CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE)) {
            // TDD Section 8.2: Flat linear tonemap curve for I-Log / Log-M
            val linear = floatArrayOf(0.0f, 0.0f, 1.0f, 1.0f)
            builder.set(CaptureRequest.TONEMAP_MODE, CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE)
            builder.set(CaptureRequest.TONEMAP_CURVE, TonemapCurve(linear, linear, linear))
        } else if (isHighSpeed60FpsVideo && tonemapModes.contains(CameraMetadata.TONEMAP_MODE_FAST)) {
            builder.set(CaptureRequest.TONEMAP_MODE, CameraMetadata.TONEMAP_MODE_FAST)
        } else if (tonemapModes.contains(CameraMetadata.TONEMAP_MODE_HIGH_QUALITY)) {
            builder.set(CaptureRequest.TONEMAP_MODE, CameraMetadata.TONEMAP_MODE_HIGH_QUALITY)
        }
        if (isStillCapture || currentMode == CaptureMode.VIDEO) {
            val hotPixelModes = chars.get(CameraCharacteristics.HOT_PIXEL_AVAILABLE_HOT_PIXEL_MODES) ?: IntArray(0)
            if (isHighSpeed60FpsVideo && hotPixelModes.contains(CameraMetadata.HOT_PIXEL_MODE_FAST)) {
                builder.set(CaptureRequest.HOT_PIXEL_MODE, CameraMetadata.HOT_PIXEL_MODE_FAST)
            } else if (hotPixelModes.contains(CameraMetadata.HOT_PIXEL_MODE_HIGH_QUALITY)) {
                builder.set(CaptureRequest.HOT_PIXEL_MODE, CameraMetadata.HOT_PIXEL_MODE_HIGH_QUALITY)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val distModes = chars.get(CameraCharacteristics.DISTORTION_CORRECTION_AVAILABLE_MODES) ?: IntArray(0)
                if (isHighSpeed60FpsVideo && distModes.contains(CameraMetadata.DISTORTION_CORRECTION_MODE_FAST)) {
                    builder.set(CaptureRequest.DISTORTION_CORRECTION_MODE, CameraMetadata.DISTORTION_CORRECTION_MODE_FAST)
                } else if (distModes.contains(CameraMetadata.DISTORTION_CORRECTION_MODE_HIGH_QUALITY)) {
                    builder.set(CaptureRequest.DISTORTION_CORRECTION_MODE, CameraMetadata.DISTORTION_CORRECTION_MODE_HIGH_QUALITY)
                }
            }
            val shadingModes = chars.get(CameraCharacteristics.SHADING_AVAILABLE_MODES) ?: IntArray(0)
            if (isHighSpeed60FpsVideo && shadingModes.contains(CameraMetadata.SHADING_MODE_FAST)) {
                builder.set(CaptureRequest.SHADING_MODE, CameraMetadata.SHADING_MODE_FAST)
            } else if (shadingModes.contains(CameraMetadata.SHADING_MODE_HIGH_QUALITY)) {
                builder.set(CaptureRequest.SHADING_MODE, CameraMetadata.SHADING_MODE_HIGH_QUALITY)
            }
            val aberrationModes = chars.get(CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES) ?: IntArray(0)
            if (isHighSpeed60FpsVideo && aberrationModes.contains(CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_FAST)) {
                builder.set(CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE, CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_FAST)
            } else if (aberrationModes.contains(CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY)) {
                builder.set(
                    CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE,
                    CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY
                )
            }
        }

        // Engage dedicated Video ISP (fast Video PDAF, 3DNR, fast AWB) & 50Hz/60Hz Anti-Banding
        if (!isStillCapture) {
            builder.set(
                CaptureRequest.CONTROL_CAPTURE_INTENT,
                if (currentMode == CaptureMode.VIDEO) CameraMetadata.CONTROL_CAPTURE_INTENT_VIDEO_RECORD
                else CameraMetadata.CONTROL_CAPTURE_INTENT_PREVIEW
            )
        }
        val antibandingModes = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_ANTIBANDING_MODES) ?: IntArray(0)
        if (antibandingModes.contains(CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO)) {
            builder.set(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO)
        }

        // High-Quality Edge/NR for crisp video & photos (only fall back to FAST on OriginOS 5 at 60fps to prevent frame drops)
        // v27.0: Use FAST Edge/NR for ALL video (30fps & 60fps) so ISP never stalls or drops frames!
        val useFastFor60FpsOriginOs = !isStillCapture && currentMode == CaptureMode.VIDEO

        if (isVideoLogMode) {
            // TDD Section 8.2: Disable ISP sharpening in I-Log / Log-M mode
            builder.set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_OFF)
            builder.set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_FAST)
        } else if (useFastFor60FpsOriginOs) {
            builder.set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_FAST)
            builder.set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_FAST)
        } else {
            builder.set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_HIGH_QUALITY)
            builder.set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY)
        }

        // 2. Hardware OIS + EIS Stabilization
        if (currentSettings.enableStabilization) {
            val oisModes = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION) ?: IntArray(0)
            if (profile.enableOisByDefault && oisModes.contains(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON)) {
                builder.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON)
            }
            val usingCustomSoftwareEis = currentMode == CaptureMode.VIDEO &&
                !isFrontCamera &&
                (profile.tier == SupportedHardwareTier.VIVO_IQOO_Z10X_CN || !profile.enableOisByDefault)

            if (currentMode == CaptureMode.VIDEO && usingCustomSoftwareEis) {
                // CRITICAL FIX: Turn OFF HAL EIS on iQOO Z10x so Hardware EIS and Software Gyro-EIS NEVER fight each other!
                builder.set(
                    CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                    CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF
                )
            } else if (currentMode == CaptureMode.VIDEO && profile.enableEisByDefault) {
                val eisModes = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES) ?: IntArray(0)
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

        // 3. Hardware Light-Gathering FPS Range Tuning:
        // - Standard Video: lock constant FPS (30/60) for smooth motion.
        // - PureVideo Night Video: allow variable [15..30] so sensor can expose 2x longer (66ms) in the dark!
        // - Photo / Night Sight: allow variable [10..30] / [12..30] so sensor gathers up to 3x more light!
        val fpsRanges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: emptyArray()
        if (currentMode == CaptureMode.VIDEO) {
            val targetFps = currentVideoQuality.fps
            // v27.0: Always lock constant [30,30] or [60,60] for ALL video modes (including PureVideo)
            // so frame rate stays 100% locked even in low-light environments!
            val chosen = fpsRanges.firstOrNull { it.lower == targetFps && it.upper == targetFps }
                ?: fpsRanges.filter { it.upper == targetFps }.maxByOrNull { it.lower }
                ?: Range(targetFps, targetFps)
            builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, chosen)
        } else if (fpsRanges.isNotEmpty()) {
            val lowLightRange = fpsRanges
                .filter { it.upper >= 30 && it.lower <= 15 }
                .minByOrNull { it.lower }
            if (lowLightRange != null) {
                builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, lowLightRange)
            }
        }

        // 4. Zoom Ratio & Uncropped Max Resolution Mode
        val isFullResMax = false && !isFrontCamera
        if (isFullResMax &&
            isStillCapture &&
            !forceStandardFallbackForMaxRes &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            topology.mainFullResUsesMaxPixelMode
        ) {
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
            // v27.0 Smooth Highlight-Safe AE: avoid aggressive LOW_LIGHT_BOOST digital gain spikes
            // that blow out streetlights and cause sudden brightness jumps across lighting transitions!
            val aeMode = when (currentManual.flashMode) {
                FlashMode.AUTO -> CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH
                FlashMode.ON -> if (currentMode == CaptureMode.VIDEO) CameraMetadata.CONTROL_AE_MODE_ON else CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH
                FlashMode.OFF -> CameraMetadata.CONTROL_AE_MODE_ON
            }
            builder.set(CaptureRequest.CONTROL_AE_MODE, aeMode)

            // Keep Post-RAW Sensitivity Boost at neutral 100 (eliminates digital noise amplification & clipped lights!)
            val postRawRange = topology.postRawSensitivityBoostRange
            if (postRawRange != null) {
                builder.set(
                    CaptureRequest.CONTROL_POST_RAW_SENSITIVITY_BOOST,
                    100.coerceIn(postRawRange.lower, postRawRange.upper)
                )
            }

            // Gentle Highlight-Protection EV trim (-0.25 EV = -1 step) in Night Sight or dim lighting
            // when user leaves EV at 0 -> prevents flaring streetlights and lowers low-light ISO cleanly!
            val highlightProtectTrim = if (currentManual.evCompensationSteps == 0 &&
                (currentMode == CaptureMode.NIGHT_SIGHT || lastSensorIso >= 450)
            ) {
                -1
            } else 0
            val clampedEv = (currentManual.evCompensationSteps + highlightProtectTrim)
                .coerceIn(topology.evRange.lower, topology.evRange.upper)
            builder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, clampedEv)
        }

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
            val diopters = focusNorm.coerceIn(0f, 1f) * topology.minFocusDistance
            builder.set(CaptureRequest.LENS_FOCUS_DISTANCE, diopters)
        } else {
            builder.set(
                CaptureRequest.CONTROL_AF_MODE,
                if (currentMode == CaptureMode.VIDEO) CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                else CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE
            )
        }

        // 7. OriginOS 5 & Pixel 7a Safe White Balance
        val awbModes = chars.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES) ?: IntArray(0)
        val targetAwbPreset = when (currentManual.whiteBalance) {
            WhiteBalanceOption.AUTO -> CameraMetadata.CONTROL_AWB_MODE_AUTO
            WhiteBalanceOption.CLOUDY -> CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT
            WhiteBalanceOption.DAYLIGHT -> CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT
            WhiteBalanceOption.FLUORESCENT -> CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT
            WhiteBalanceOption.TUNGSTEN -> CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT
        }

        if (currentManual.whiteBalance == WhiteBalanceOption.AUTO) {
            builder.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO)
        } else if (awbModes.contains(targetAwbPreset)) {
            builder.set(CaptureRequest.CONTROL_AWB_MODE, targetAwbPreset)
        } else if (!profile.originOsEdgeModeWorkaround) {
            val kelvin = currentManual.whiteBalance.kelvin ?: 5500
            builder.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF)
            builder.set(CaptureRequest.COLOR_CORRECTION_MODE, CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
            builder.set(CaptureRequest.COLOR_CORRECTION_GAINS, kelvinToRggbGains(kelvin))
        } else {
            builder.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO)
        }
    }

    private fun kelvinToRggbGains(kelvin: Int): RggbChannelVector {
        return when {
            kelvin <= 3200 -> RggbChannelVector(1.35f, 1.0f, 1.0f, 2.25f)
            kelvin <= 4400 -> RggbChannelVector(1.62f, 1.0f, 1.0f, 1.78f)
            kelvin <= 5700 -> RggbChannelVector(1.88f, 1.0f, 1.0f, 1.52f)
            else -> RggbChannelVector(2.12f, 1.0f, 1.0f, 1.32f)
        }
    }

    /**
     * Zero-Shutter-Lag fast capture:
     * Triggers instant shutter feedback, unlocks shutter button immediately upon sensor readout
     * (onCaptureCompleted), and offloads Canon Color + Smart HDR + AI Bokeh to parallel background threads.
     */
    fun capturePhoto() {
        val handler = cameraHandler ?: return
        val camera = cameraDevice ?: return
        val session = captureSession ?: return
        val reader = imageReader ?: return
        val chars = currentCharacteristics ?: return

        onCapturingChanged?.invoke(true)
        onShutterFired?.invoke()

        handler.post {
            val isAlreadyFocused = (lastAfState == CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED ||
                lastAfState == CameraMetadata.CONTROL_AF_STATE_PASSIVE_FOCUSED)
            val needAfLock = currentManual.focusNormalized == null && !isAlreadyFocused

            if (needAfLock) {
                // v19.0 Active Pre-Capture PDAF Lock: actively trigger AF_TRIGGER_START so iQOO Z10x snaps into sharp focus!
                previewRequestBuilder?.let { pb ->
                    runCatching {
                        pb.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
                        session.capture(pb.build(), previewAfTrackerCallback, handler)
                        pb.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE)
                    }
                }
                val fireTask = Runnable {
                    pendingAfCaptureRunnable = null
                    executeMfnrBurstCapture(camera, session, reader, chars, handler)
                }
                pendingAfCaptureRunnable = fireTask
                handler.postDelayed(fireTask, 150L)
            } else {
                executeMfnrBurstCapture(camera, session, reader, chars, handler)
            }
        }
    }

    private fun executeMfnrBurstCapture(
        camera: CameraDevice,
        session: CameraCaptureSession,
        reader: ImageReader,
        chars: CameraCharacteristics,
        handler: Handler
    ) {
        runCatching {
            // Use 4-frame Multi-Frame Noise Reduction (MFNR) burst on 12MP/0.5x/Portrait/Bokeh
            // Use 1 frame on 64MP/50MP MAX or manual long-exposure (> 1/15s) to stay fast & RAM-safe
            val isLongExposure = (currentManual.shutterSpeedNs ?: 0L) > 66_000_000L
            val isManualExp = currentManual.isoValue != null || currentManual.shutterSpeedNs != null
            val usePixelHighlightBracket = (
                !isLongExposure &&
                    true &&
                    currentManual.hdrMode == HdrMode.ON &&
                    !isManualExp
                )
            // Ultra-fast 3-frame Pixel HDR+ (2 base + 1 -1.5 EV highlight frame) or 2-frame fast MFNR
            val isNight = (currentMode == CaptureMode.NIGHT_SIGHT)
            val useRawNightNow = isNight && isUsingRawNightSession && rawImageReader != null
            val isNonOisEarly = (profile.tier == SupportedHardwareTier.VIVO_IQOO_Z10X_CN || !profile.enableOisByDefault)
            val burstCount = when {
                isLongExposure -> 1
                useRawNightNow -> 5 // 5 linear RAW10/12 frames on OIS Pixel 7a
                isNight -> if (isNonOisEarly) 4 else 5 // Fast 4-frame Night burst on iQOO Z10x (< 200ms!)
                usePixelHighlightBracket -> 3
                else -> 2
            }

            synchronized(burstLock) {
                burstFrames.clear()
                rawBurstFrames.clear()
                yuvBurstFrames.clear()
                expectedBurstCount = burstCount
                isCollectingBurst = burstCount > 1
                burstHasUnderexposedFrame = usePixelHighlightBracket && !useRawNightNow
            }

            val targetSurface = if (useRawNightNow) rawImageReader!!.surface else reader.surface
            val captureBuilder = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(targetSurface)
                set(CaptureRequest.CONTROL_CAPTURE_INTENT, CameraMetadata.CONTROL_CAPTURE_INTENT_STILL_CAPTURE)
                if (!useRawNightNow) {
                    set(CaptureRequest.JPEG_QUALITY, 96.toByte())
                    set(CaptureRequest.JPEG_ORIENTATION, computeOutputOrientationDegrees(chars))
                }
            }
            applyHardwareAndManualParameters(captureBuilder, chars, isStillCapture = true)
            if (currentManual.whiteBalance == WhiteBalanceOption.AUTO) {
                captureBuilder.set(CaptureRequest.CONTROL_AWB_LOCK, true)
            }

            val isNonOisDevice = (profile.tier == SupportedHardwareTier.VIVO_IQOO_Z10X_CN || !profile.enableOisByDefault)
            val shake = gyroStabilizer.shakeMagnitudeRadPerSec
            shakeAtShutter = shake

            if (isNight && !isManualExp && lastSensorIso >= 180) {
                // DEEP HARDWARE NIGHT OVERRIDE (v19.0 — Anti-Blur Tuned for Non-OIS iQOO Z10x)
                val desiredExpNs = if (!isNonOisDevice) {
                    // OIS Pixel 7a: 1/5s (200ms) steady, 1/8s (125ms) handheld
                    if (shake < 0.14f) 200_000_000L else 125_000_000L
                } else {
                    // Non-OIS iQOO Z10x: fast anti-blur shutter (1/15s steady, 1/25s handheld, 1/40s shaking!)
                    when {
                        shake < 0.08f -> 66_666_666L
                        shake < 0.18f -> 40_000_000L
                        else -> 25_000_000L
                    }
                }
                val clampedExpNs = desiredExpNs.coerceIn(topology.exposureTimeRangeNs.lower, topology.exposureTimeRangeNs.upper)
                val meteredProduct = lastSensorExposureNs.toDouble().coerceAtLeast(10_000_000.0) * lastSensorIso.toDouble()
                val targetIso = ((meteredProduct * 0.85) / clampedExpNs.toDouble()).toInt()
                    .coerceIn(topology.isoRange.lower, topology.isoRange.upper)

                captureBuilder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
                captureBuilder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, clampedExpNs)
                captureBuilder.set(CaptureRequest.SENSOR_SENSITIVITY, targetIso)
                captureBuilder.set(CaptureRequest.BLACK_LEVEL_LOCK, true)
                captureBuilder.set(CaptureRequest.CONTROL_AWB_LOCK, true)
                onStatusMessage?.invoke(
                    if (useRawNightNow) "Đang phơi sáng RAW10 Đêm (${burstCount} khung • ISO $targetIso)..."
                    else "Đang chụp Đêm nhanh (${burstCount} khung • ISO $targetIso)..."
                )
            } else if (isNonOisDevice && !isFrontCamera && !isManualExp) {
                // v19.0 PHOTO ANTI-SHAKE (Software Photo EIS) for non-OIS iQOO Z10x:
                // Dynamically freezes hand-shake motion by capping shutter speed!
                val antiShakeCapNs = when {
                    shake > 0.22f -> 10_000_000L // 1/100s: freezes heavy hand shake completely!
                    shake > 0.08f -> 16_666_666L // 1/60s: crisp normal handheld!
                    else -> 33_333_333L          // 1/30s: maximum safe handheld speed when steady
                }
                if (lastSensorExposureNs > antiShakeCapNs) {
                    val capNs = antiShakeCapNs.coerceIn(topology.exposureTimeRangeNs.lower, topology.exposureTimeRangeNs.upper)
                    val boostRatio = (lastSensorExposureNs.toFloat() / capNs.toFloat()).coerceIn(1.0f, 2.8f)
                    val boostedIso = (lastSensorIso * boostRatio * 0.85f).toInt()
                        .coerceIn(topology.isoRange.lower, topology.isoRange.upper)
                    captureBuilder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
                    captureBuilder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, capNs)
                    captureBuilder.set(CaptureRequest.SENSOR_SENSITIVITY, boostedIso)
                    captureBuilder.set(CaptureRequest.CONTROL_AWB_LOCK, true)
                } else if (burstCount > 1) {
                    captureBuilder.set(CaptureRequest.CONTROL_AE_LOCK, true)
                    captureBuilder.set(CaptureRequest.CONTROL_AWB_LOCK, true)
                }
            } else {
                // OIS Pixel 7a: safely stretch indoor exposure to 1/15s (66ms) to lower ISO
                val safeSlowExpNs = if (shake < 0.14f) 66_666_666L else 40_000_000L
                val canLowerIsoSafely = !isFrontCamera &&
                    !isManualExp &&
                    lastSensorIso >= 400 &&
                    lastSensorExposureNs in 5_000_000L until safeSlowExpNs

                if (canLowerIsoSafely) {
                    val clampedExpNs = safeSlowExpNs.coerceIn(topology.exposureTimeRangeNs.lower, topology.exposureTimeRangeNs.upper)
                    val loweredIso = ((lastSensorExposureNs.toDouble() * lastSensorIso.toDouble()) / clampedExpNs.toDouble()).toInt()
                        .coerceIn(topology.isoRange.lower, topology.isoRange.upper)
                    captureBuilder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
                    captureBuilder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, clampedExpNs)
                    captureBuilder.set(CaptureRequest.SENSOR_SENSITIVITY, loweredIso)
                    captureBuilder.set(CaptureRequest.CONTROL_AWB_LOCK, true)
                } else if (burstCount > 1 && !isManualExp) {
                    captureBuilder.set(CaptureRequest.CONTROL_AE_LOCK, true)
                    captureBuilder.set(CaptureRequest.CONTROL_AWB_LOCK, true)
                }
            }
            val baseRequest = captureBuilder.build()

            if (burstCount > 1) {
                val requests = if (usePixelHighlightBracket && !useRawNightNow) {
                    val evStep = topology.evStep.coerceAtLeast(0.1f)
                    val dropSteps = (activeSensorTuning().hdrUnderExposureEv / evStep).toInt().coerceAtLeast(3)
                    val underEv = (currentManual.evCompensationSteps - dropSteps)
                        .coerceIn(topology.evRange.lower, topology.evRange.upper)
                    val darkBuilder = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                        addTarget(reader.surface)
                        set(CaptureRequest.CONTROL_CAPTURE_INTENT, CameraMetadata.CONTROL_CAPTURE_INTENT_STILL_CAPTURE)
                        set(CaptureRequest.JPEG_QUALITY, 96.toByte())
                        set(CaptureRequest.JPEG_ORIENTATION, computeOutputOrientationDegrees(chars))
                    }
                    applyHardwareAndManualParameters(darkBuilder, chars, isStillCapture = true)
                    darkBuilder.set(CaptureRequest.CONTROL_AE_LOCK, false)
                    darkBuilder.set(CaptureRequest.CONTROL_AWB_LOCK, true)
                    darkBuilder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, underEv)
                    listOf(baseRequest, baseRequest, darkBuilder.build())
                } else {
                    List(burstCount) { baseRequest }
                }
                session.captureBurst(
                    requests,
                    object : CameraCaptureSession.CaptureCallback() {
                        override fun onCaptureSequenceCompleted(
                            session: CameraCaptureSession,
                            sequenceId: Int,
                            frameNumber: Long
                        ) {
                            onCapturingChanged?.invoke(false)
                            // v16.0 Burst Watchdog: if HAL dropped a frame, flush collected frames after 650ms!
                            val watchdog = Runnable {
                                var partialYuv: Pair<List<YuvSensorFrame>, Boolean>? = null
                                var partialJpeg: Pair<List<ByteArray>, Boolean>? = null
                                var partialRaw: List<RawBayerFrame>? = null
                                synchronized(burstLock) {
                                    if (isCollectingBurst) {
                                        isCollectingBurst = false
                                        if (rawBurstFrames.isNotEmpty()) {
                                            partialRaw = rawBurstFrames.toList()
                                            rawBurstFrames.clear()
                                        } else if (yuvBurstFrames.isNotEmpty()) {
                                            partialYuv = yuvBurstFrames.toList() to false
                                            yuvBurstFrames.clear()
                                        } else if (burstFrames.isNotEmpty()) {
                                            partialJpeg = burstFrames.toList() to false
                                            burstFrames.clear()
                                        }
                                        burstHasUnderexposedFrame = false
                                    }
                                }
                                partialRaw?.let { processAndSaveRawNightBurst(it, chars) }
                                partialYuv?.let { (f, h) -> processAndSaveYuvBurst(f, h) }
                                partialJpeg?.let { (f, h) -> processAndSaveCapturedBurst(f, h) }
                            }
                            burstWatchdogRunnable?.let { handler.removeCallbacks(it) }
                            burstWatchdogRunnable = watchdog
                            handler.postDelayed(watchdog, 650L)
                        }
                    },
                    handler
                )
            } else {
                session.capture(
                    baseRequest,
                    object : CameraCaptureSession.CaptureCallback() {
                        override fun onCaptureCompleted(
                            session: CameraCaptureSession,
                            request: CaptureRequest,
                            result: TotalCaptureResult
                        ) {
                            onCapturingChanged?.invoke(false)
                        }
                    },
                    handler
                )
            }
        }.onFailure {
            synchronized(burstLock) {
                burstFrames.clear()
                isCollectingBurst = false
            }
            onCapturingChanged?.invoke(false)
            onStatusMessage?.invoke("Lỗi chụp ảnh: ${it.localizedMessage}")
        }
    }

    private fun processAndSaveRawNightBurst(rawFrames: List<RawBayerFrame>, chars: CameraCharacteristics) {
        val settings = currentSettings
        val wbOffset = wbShaderWarmthOffset(currentManual.whiteBalance)
        val sensorTune = activeSensorTuning()
        val outOrientation = computeOutputOrientationDegrees(chars)

        val blPattern = chars.get(CameraCharacteristics.SENSOR_BLACK_LEVEL_PATTERN)
        val blackLevels = FloatArray(4) { idx ->
            blPattern?.getOffsetForIndex(idx % 2, idx / 2)?.toFloat() ?: 64f
        }
        val rawMeta = RawMetadata(
            cfaPattern = topology.sensorCfaPattern,
            whiteLevel = topology.sensorWhiteLevel,
            blackLevels = blackLevels,
            wbGainR = lastWbGainR,
            wbGainG = lastWbGainG,
            wbGainB = lastWbGainB,
            sensorOrientationDeg = outOrientation
        )

        processingScope.launch {
            try {
                val demosaiced = RawNightSightProcessor.mergeAndDemosaicToBitmap(rawFrames, rawMeta)
                if (demosaiced == null) {
                    onStatusMessage?.invoke("Không thể xử lý luồng RAW Đêm")
                    return@launch
                }

                val finalBitmap = CanonPhotoProcessor.finishPreMergedNightBitmapToBitmap(
                    rawBitmap = demosaiced,
                    sensorOrientationDeg = outOrientation,
                    options = CanonPhotoProcessor.ProcessOptions(
                        style = settings.photoColorStyle,
                        deviceWarmthBias = sensorTune.canonWarmthBias,
                        manualWbWarmthOffset = wbOffset,
                        capturedIso = currentManual.isoValue ?: lastSensorIso,
                        enableSmartHdr = true,
                        hdrStrength = 0.72f,
                        shadowSliderBias = currentManual.shadowSliderBias,
                        hasUnderexposedHighlightFrame = false,
                        allowMultiFrameMerge = false,
                        sensorLumaDenoiseScale = sensorTune.lumaDenoiseScale,
                        sensorChromaDenoiseScale = sensorTune.chromaDenoiseScale,
                        sensorSharpenScale = sensorTune.photoSharpenScale,
                        sensorClarityScale = sensorTune.clarityScale,
                        sensorDehazeScale = sensorTune.dehazeScale,
                        sensorGreenTrim = sensorTune.greenCastTrim,
                        sensorHighlightKnee = sensorTune.highlightShoulderKnee,
                        sensorShadowChromaThreshold = sensorTune.shadowChromaSuppressThreshold,
                        sensorSharpenGateOffset = sensorTune.sharpenNoiseGateOffset,
                        target16MpSuperRes = true,
                        isNightSight = true,
                        isIqooMediaTek = (profile.tier == SupportedHardwareTier.VIVO_IQOO_Z10X_CN),
                        isAutoWb = (currentManual.whiteBalance == WhiteBalanceOption.AUTO),
                        applyPortraitEnhancement = false,
                        applyBokehBlur = false,
                        bokehStrength = 0.0f,
                        mirrorHorizontal = false,
                        jpegQuality = 92
                    )
                )

                if (finalBitmap != null) {
                    val savedUri = try {
                        withContext(Dispatchers.IO) {
                            MediaSaver.saveBitmapDirect(
                                context = context,
                                bitmap = finalBitmap,
                                jpegQuality = 92,
                                modeTag = "NIGHT_RAW10",
                                colorProfileTag = "${settings.photoColorStyle.badge} • RAW NIGHT"
                            )
                        }
                    } finally {
                        finalBitmap.recycle()
                    }
                    if (savedUri != null) {
                        onMediaSaved?.invoke(savedUri)
                        onStatusMessage?.invoke("Đã lưu ảnh Đêm RAW tuyến tính (${rawFrames.size} khung)")
                    } else {
                        onStatusMessage?.invoke("Không thể lưu ảnh RAW Đêm")
                    }
                }
            } catch (e: Exception) {
                onStatusMessage?.invoke("Lỗi xử lý RAW Đêm: ${e.localizedMessage}")
            }
        }
    }

    private fun chooseYuvStillCaptureSize(chars: CameraCharacteristics): Size {
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val yuvSizes = map?.getOutputSizes(ImageFormat.YUV_420_888) ?: emptyArray()
        if (yuvSizes.isEmpty()) return chooseStillCaptureSize(chars)

        val fourThree = yuvSizes.filter {
            val ratio = it.width.toFloat() / it.height.toFloat()
            abs(ratio - (4f / 3f)) < 0.08f
        }
        val pool = if (fourThree.isNotEmpty()) fourThree else yuvSizes.toList()

        // Samsung ISOCELL JN1 (iQOO Z10x): lock to native 4-in-1 Tetrapixel 12.5MP (4080x3072, 1.28um)
        // instead of noisy remosaiced 50MP (0.64um), then upscale cleanly via Catmull-Rom 16MP SuperRes!
        if (profile.tier == SupportedHardwareTier.VIVO_IQOO_Z10X_CN && !isFrontCamera) {
            val tetrapixel12Mp = pool.filter { sz ->
                val mp = sz.width.toLong() * sz.height.toLong()
                mp in 11_000_000L..14_000_000L
            }.maxByOrNull { it.width.toLong() * it.height.toLong() }
            if (tetrapixel12Mp != null) return tetrapixel12Mp
        }

        return pool.maxByOrNull { it.width.toLong() * it.height.toLong() }
            ?: chooseStillCaptureSize(chars)
    }

    private fun processAndSaveYuvBurst(frames: List<YuvSensorFrame>, hasHighlightFrame: Boolean) {
        val mode = currentMode
        val front = isFrontCamera
        val settings = currentSettings
        val bokehAperture = currentBokehAperture
        val fx = lastFocusNormX
        val fy = lastFocusNormY
        val wbOffset = wbShaderWarmthOffset(currentManual.whiteBalance)
        val hdrMode = currentManual.hdrMode
        val sensorTune = activeSensorTuning()

        processingScope.launch {
            try {
                val effectiveStyle = settings.photoColorStyle
                val bokehStrength = ((5.6f - bokehAperture) / (5.6f - 1.4f)).coerceIn(0.15f, 1.0f)
                val hdrStrength = when (hdrMode) {
                    HdrMode.ON -> 0.72f
                    HdrMode.AUTO -> 0.56f
                    HdrMode.OFF -> 0.0f
                }

                val hdrSuffix = if (hdrMode != HdrMode.OFF) " • HDR" else ""
                val finalBitmap = CanonPhotoProcessor.processYuvBurstToBitmap(
                    frames = frames,
                    options = CanonPhotoProcessor.ProcessOptions(
                        style = effectiveStyle,
                        deviceWarmthBias = sensorTune.canonWarmthBias,
                        manualWbWarmthOffset = wbOffset,
                        capturedIso = currentManual.isoValue ?: lastSensorIso,
                        enableSmartHdr = hdrMode != HdrMode.OFF,
                        hdrStrength = hdrStrength,
                        shadowSliderBias = currentManual.shadowSliderBias,
                        hasUnderexposedHighlightFrame = hasHighlightFrame,
                        allowMultiFrameMerge = sensorTune.allowMultiFrameMerge || (mode == CaptureMode.NIGHT_SIGHT && shakeAtShutter < 0.15f),
                        sensorLumaDenoiseScale = sensorTune.lumaDenoiseScale,
                        sensorChromaDenoiseScale = sensorTune.chromaDenoiseScale,
                        sensorSharpenScale = sensorTune.photoSharpenScale,
                        sensorClarityScale = sensorTune.clarityScale,
                        sensorDehazeScale = sensorTune.dehazeScale,
                        sensorGreenTrim = sensorTune.greenCastTrim,
                        sensorHighlightKnee = sensorTune.highlightShoulderKnee,
                        sensorShadowChromaThreshold = sensorTune.shadowChromaSuppressThreshold,
                        sensorSharpenGateOffset = sensorTune.sharpenNoiseGateOffset,
                        target16MpSuperRes = (!front && (mode == CaptureMode.PHOTO_16MP || mode == CaptureMode.NIGHT_SIGHT)),
                        isNightSight = (mode == CaptureMode.NIGHT_SIGHT),
                        isIqooMediaTek = (profile.tier == SupportedHardwareTier.VIVO_IQOO_Z10X_CN),
                        isAutoWb = (currentManual.whiteBalance == WhiteBalanceOption.AUTO),
                        applyPortraitEnhancement = (mode == CaptureMode.PORTRAIT),
                        applyBokehBlur = (mode == CaptureMode.BOKEH),
                        bokehStrength = bokehStrength,
                        mirrorHorizontal = (front && settings.mirrorFrontPhoto),
                        focusPointNormalizedX = fx,
                        focusPointNormalizedY = fy,
                        jpegQuality = 92
                    )
                )

                val savedUri = withContext(Dispatchers.IO) {
                    if (finalBitmap != null) {
                        try {
                            MediaSaver.saveBitmapDirect(
                                context = context,
                                bitmap = finalBitmap,
                                jpegQuality = 92,
                                modeTag = mode.name,
                                colorProfileTag = "${effectiveStyle.badge}$hdrSuffix • AI"
                            )
                        } finally {
                            finalBitmap.recycle()
                        }
                    } else if (frames.isNotEmpty()) {
                        // Guaranteed low-RAM NV21 fallback: never lose a photo on Pixel 7a or iQOO Z10x!
                        MediaSaver.saveYuvFrameFallback(
                            context = context,
                            frame = frames.first(),
                            modeTag = mode.name,
                            colorProfileTag = "${effectiveStyle.badge}$hdrSuffix"
                        )
                    } else null
                }

                if (savedUri != null) {
                    onMediaSaved?.invoke(savedUri)
                    val modeText = when (mode) {
                        CaptureMode.NIGHT_SIGHT -> "Đã lưu ảnh Chụp đêm 16MP (YUV gốc)$hdrSuffix"
                        CaptureMode.PHOTO_16MP -> "Đã lưu ảnh 16MP (YUV gốc cảm biến)$hdrSuffix"
                        CaptureMode.ULTRAWIDE -> "Đã lưu ảnh góc siêu rộng 0.5x$hdrSuffix"
                        CaptureMode.PORTRAIT -> "Đã lưu ảnh Chân dung AI$hdrSuffix"
                        CaptureMode.BOKEH -> "Đã lưu ảnh Xóa phông f/${"%.1f".format(bokehAperture)}$hdrSuffix"
                        CaptureMode.VIDEO -> "Đã lưu ảnh"
                    }
                    onStatusMessage?.invoke(modeText)
                } else {
                    onStatusMessage?.invoke("Không thể lưu ảnh vào thư viện")
                }
            } catch (e: Exception) {
                onStatusMessage?.invoke("Lỗi xử lý ảnh YUV: ${e.localizedMessage}")
            }
        }
    }

    private fun processAndSaveCapturedBurst(frames: List<ByteArray>, hasHighlightFrame: Boolean = false) {
        val mode = currentMode
        val front = isFrontCamera
        val settings = currentSettings
        val fx = lastFocusNormX
        val fy = lastFocusNormY
        val aperture = currentBokehAperture
        val wbOffset = wbShaderWarmthOffset(currentManual.whiteBalance)
        val hdrMode = currentManual.hdrMode
        val sensorTune = activeSensorTuning()

        processingScope.launch {
            try {
                val bokehStrength = ((6.0f - aperture) / 4.6f).coerceIn(0.28f, 0.95f)
                val effectiveStyle = settings.photoColorStyle

                val hdrStrength = when (hdrMode) {
                    HdrMode.ON -> 0.85f
                    HdrMode.AUTO -> 0.55f
                    HdrMode.OFF -> 0.0f
                }

                val hdrSuffix = if (hdrMode != HdrMode.OFF) " • HDR" else ""
                val finalBitmap = CanonPhotoProcessor.processBurstToBitmap(
                    frames = frames,
                    options = CanonPhotoProcessor.ProcessOptions(
                        style = effectiveStyle,
                        deviceWarmthBias = sensorTune.canonWarmthBias,
                        manualWbWarmthOffset = wbOffset,
                        capturedIso = currentManual.isoValue ?: lastSensorIso,
                        enableSmartHdr = hdrMode != HdrMode.OFF,
                        hdrStrength = hdrStrength,
                        shadowSliderBias = currentManual.shadowSliderBias,
                        hasUnderexposedHighlightFrame = hasHighlightFrame,
                        allowMultiFrameMerge = sensorTune.allowMultiFrameMerge || (mode == CaptureMode.NIGHT_SIGHT && shakeAtShutter < 0.15f),
                        sensorLumaDenoiseScale = sensorTune.lumaDenoiseScale,
                        sensorChromaDenoiseScale = sensorTune.chromaDenoiseScale,
                        sensorSharpenScale = sensorTune.photoSharpenScale,
                        sensorClarityScale = sensorTune.clarityScale,
                        sensorDehazeScale = sensorTune.dehazeScale,
                        sensorGreenTrim = sensorTune.greenCastTrim,
                        sensorHighlightKnee = sensorTune.highlightShoulderKnee,
                        sensorShadowChromaThreshold = sensorTune.shadowChromaSuppressThreshold,
                        sensorSharpenGateOffset = sensorTune.sharpenNoiseGateOffset,
                        target16MpSuperRes = (!front && (mode == CaptureMode.PHOTO_16MP || mode == CaptureMode.NIGHT_SIGHT)),
                        isNightSight = (mode == CaptureMode.NIGHT_SIGHT),
                        isIqooMediaTek = (profile.tier == SupportedHardwareTier.VIVO_IQOO_Z10X_CN),
                        isAutoWb = (currentManual.whiteBalance == WhiteBalanceOption.AUTO),
                        applyPortraitEnhancement = (mode == CaptureMode.PORTRAIT),
                        applyBokehBlur = (mode == CaptureMode.BOKEH),
                        bokehStrength = bokehStrength,
                        mirrorHorizontal = (front && settings.mirrorFrontPhoto),
                        focusPointNormalizedX = fx,
                        focusPointNormalizedY = fy,
                        jpegQuality = 92
                    )
                )

                val savedUri = withContext(Dispatchers.IO) {
                    if (finalBitmap != null) {
                        try {
                            MediaSaver.saveBitmapDirect(
                                context = context,
                                bitmap = finalBitmap,
                                jpegQuality = 92,
                                modeTag = mode.name,
                                colorProfileTag = "${effectiveStyle.badge}$hdrSuffix"
                            )
                        } finally {
                            finalBitmap.recycle()
                        }
                    } else if (frames.isNotEmpty()) {
                        // Guaranteed fallback: never lose a photo even under low memory!
                        MediaSaver.savePhotoJpeg(
                            context = context,
                            jpegBytes = frames.first(),
                            modeTag = mode.name,
                            colorProfileTag = "${effectiveStyle.badge}$hdrSuffix"
                        )
                    } else null
                }

                if (savedUri != null) {
                    onMediaSaved?.invoke(savedUri)
                    val msg = when (mode) {
                        CaptureMode.NIGHT_SIGHT -> "Đã lưu ảnh Chụp đêm 16MP$hdrSuffix"
                        CaptureMode.PHOTO_16MP -> "Đã lưu ảnh 16MP$hdrSuffix"
                        CaptureMode.ULTRAWIDE -> "Đã lưu ảnh góc rộng 0.5x$hdrSuffix"
                        CaptureMode.PORTRAIT -> "Đã lưu ảnh chân dung AI$hdrSuffix"
                        CaptureMode.BOKEH -> "Đã lưu xóa phông f/${"%.1f".format(aperture)}$hdrSuffix"
                        CaptureMode.VIDEO -> "Đã lưu"
                    }
                    onStatusMessage?.invoke(msg)
                } else {
                    onStatusMessage?.invoke("Không thể lưu ảnh vào DCIM/LunaCamera")
                }
            } catch (e: Exception) {
                onStatusMessage?.invoke("Lỗi xử lý màu Canon: ${e.localizedMessage}")
            }
        }
    }

    fun startVideoRecording() {
        if (isRecordingInternal) return
        val quality = currentVideoQuality
        val subMode = currentVideoSubMode
        val isTimeShift = (subMode == LunaVideoSubMode.TIMESHIFT)
        val tag = if (isTimeShift) "TimeShift_${quality.label}" else "${subMode.name}_${quality.label}"
        val target = MediaSaver.createVideoTarget(context, tag)
        if (target == null) {
            onStatusMessage?.invoke("Không thể tạo tệp video trong DCIM/LunaCamera")
            return
        }

        val preferHevc = currentSettings.preferHevcVideo &&
            (quality == VideoQuality.UHD_4K_30 || quality == VideoQuality.UHD_4K_60)

        val startedRecorder = prepareAndStartRecorder(
            target = target,
            quality = quality,
            subMode = subMode,
            useHevc = preferHevc
        ) ?: if (preferHevc) {
            // Safe hardware fallback to H.264 if HEVC encoder rejects config on OriginOS 5 / Dimensity
            prepareAndStartRecorder(
                target = target,
                quality = quality,
                subMode = subMode,
                useHevc = false
            )
        } else null

        if (startedRecorder != null) {
            mediaRecorder = startedRecorder
            pendingVideoTarget = target
            isRecordingInternal = true
            onRecordingStateChanged?.invoke(true)
            val modeBadge = if (subMode == LunaVideoSubMode.STANDARD) {
                currentSettings.videoColorStyle.badge
            } else {
                subMode.badgeLabel
            }
            onStatusMessage?.invoke("Đang quay ${quality.label}fps • $modeBadge")
        } else {
            glRenderer.stopRecording()
            MediaSaver.finalizeVideoTarget(context, target, keepFile = false)
            isRecordingInternal = false
            onRecordingStateChanged?.invoke(false)
            onStatusMessage?.invoke("Không thể khởi động bộ mã hóa video (${quality.label})")
        }
    }

    private fun prepareAndStartRecorder(
        target: PendingVideoTarget,
        quality: VideoQuality,
        subMode: LunaVideoSubMode,
        useHevc: Boolean
    ): MediaRecorder? {
        var recorder: MediaRecorder? = null
        return try {
            recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }

            val isTimeShift = (subMode == LunaVideoSubMode.TIMESHIFT)
            val bitrate = when (quality) {
                VideoQuality.UHD_4K_60 -> profile.videoBitrate4k60
                VideoQuality.UHD_4K_30 -> profile.videoBitrate4k30
                VideoQuality.FHD_60 -> profile.videoBitrate1080p60
                VideoQuality.FHD_30 -> profile.videoBitrate1080p30
            }
            val orientationHint = currentCharacteristics?.let { computeOutputOrientationDegrees(it) }
                ?: if (isFrontCamera) 270 else 90

            val audioSource = when {
                subMode == LunaVideoSubMode.STAGE || currentSettings.videoAudioMode == VideoAudioMode.VOICE_ENHANCE ->
                    MediaRecorder.AudioSource.VOICE_RECOGNITION
                currentSettings.videoAudioMode == VideoAudioMode.WIND_REDUCTION ->
                    MediaRecorder.AudioSource.MIC
                else ->
                    MediaRecorder.AudioSource.CAMCORDER
            }

            recorder.apply {
                // TimeShift 5x Hyperlapse records smooth video-only track (just like Insta360 Luna Ultra TimeShift)
                if (!isTimeShift) {
                    setAudioSource(audioSource)
                }
                setVideoSource(MediaRecorder.VideoSource.SURFACE)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setOutputFile(target.pfd.fileDescriptor)

                if (!isTimeShift) {
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    setAudioChannels(if (audioSource == MediaRecorder.AudioSource.CAMCORDER) 2 else 1)
                    setAudioSamplingRate(profile.audioSampleRateHz)
                    setAudioEncodingBitRate(currentSettings.audioBitrateKbps * 1000)
                }

                setVideoEncoder(
                    if (useHevc) MediaRecorder.VideoEncoder.HEVC
                    else MediaRecorder.VideoEncoder.H264
                )
                runCatching {
                    if (useHevc) {
                        setVideoEncodingProfileLevel(
                            android.media.MediaCodecInfo.CodecProfileLevel.HEVCProfileMain,
                            android.media.MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel51
                        )
                    } else {
                        setVideoEncodingProfileLevel(
                            android.media.MediaCodecInfo.CodecProfileLevel.AVCProfileHigh,
                            android.media.MediaCodecInfo.CodecProfileLevel.AVCLevel51
                        )
                    }
                }
                setVideoSize(quality.width, quality.height)
                setOrientationHint(orientationHint)
                val recFps = if (isTimeShift) 30 else quality.fps
                setVideoFrameRate(recFps)
                runCatching { setCaptureRate(recFps.toDouble()) }
                setVideoEncodingBitRate(bitrate)
                prepare()
            }

            // CRITICAL 2-PHASE START (Fixes frozen/static video bug on Pixel 7a & iQOO Z10x!):
            // Phase 1: Attach EGLSurface to recorder WITHOUT pumping frames yet
            val surfaceOk = glRenderer.prepareRecorderSurface(recorder.surface, quality.width, quality.height)
            if (!surfaceOk) {
                throw IllegalStateException("Failed to create EGLSurface for MediaRecorder")
            }

            // Phase 2: Start MediaRecorder FIRST, THEN tell GL thread to begin pumping monotonic frames!
            recorder.start()
            glRenderer.beginRecordingFrames(
                targetFps = if (isTimeShift) 30 else quality.fps,
                speedMultiplier = if (isTimeShift) 5 else 1
            )
            recorder
        } catch (_: Exception) {
            glRenderer.stopRecording()
            runCatching { recorder?.reset() }
            runCatching { recorder?.release() }
            null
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
        val savedQualityLabel = currentVideoQuality.label
        val savedBadge = if (currentVideoSubMode == LunaVideoSubMode.STANDARD) {
            currentSettings.videoColorStyle.badge
        } else {
            currentVideoSubMode.badgeLabel
        }

        // Release UI immediately, finalize MP4 & MediaStore on background IO thread for instant response
        onRecordingStateChanged?.invoke(false)
        processingScope.launch(Dispatchers.IO) {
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
                    onStatusMessage?.invoke("Đã lưu video ${savedQualityLabel}fps ($savedBadge)")
                } else {
                    onStatusMessage?.invoke("Video quá ngắn hoặc lỗi ghi tệp")
                }
            }
        }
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
        val sizes = map.getOutputSizes(android.graphics.SurfaceTexture::class.java) ?: emptyArray()
        if (sizes.isEmpty()) return Size(1920, 1080)

        if (currentMode == CaptureMode.VIDEO) {
            // v20.0 Hardware 4K-to-1080p Sensor Supersampling on Pixel 7a (Tensor G2):
            // Pulls native 3840x2160 from IMX787 sensor even in 1080p30 mode and downscales on GPU for 2x sharper 1080p!
            val wantSupersampled4k = (profile.tier == SupportedHardwareTier.GOOGLE_PIXEL_7A &&
                !isFrontCamera &&
                currentVideoQuality == VideoQuality.FHD_30)
            val targetW = if (wantSupersampled4k) 3840 else currentVideoQuality.width
            val targetH = if (wantSupersampled4k) 2160 else currentVideoQuality.height
            val exact = sizes.firstOrNull { it.width == targetW && it.height == targetH }
            if (exact != null) return exact
            // Prefer largest 16:9 stream <= targetW so we maximize real sensor detail without upscaling small preview buffers
            val sixteenNine = sizes.filter {
                abs((it.width.toFloat() / it.height.toFloat()) - (16f / 9f)) < 0.06f &&
                    it.width <= targetW
            }
            return sixteenNine.maxByOrNull { it.width.toLong() * it.height.toLong() }
                ?: sizes.minByOrNull { abs(it.width - targetW) + abs(it.height - targetH) }
                ?: Size(1920, 1080)
        }

        val targetRatio = 4f / 3f
        return sizes
            .filter { it.width <= 1920 && it.height <= 1440 }
            .minByOrNull { abs((it.width.toFloat() / it.height.toFloat()) - targetRatio) * 1000f + abs(1440 - it.width) }
            ?: Size(1440, 1080)
    }

    private fun chooseStillCaptureSize(chars: CameraCharacteristics): Size {
        if (isFrontCamera) {
            return topology.frontMaxSize ?: CameraDeviceResolver.findMaxUncroppedJpegSize(chars).second
        }
        return when (currentMode) {
            CaptureMode.ULTRAWIDE -> topology.ultraWideMaxSize ?: topology.mainStandard12MpSize
            CaptureMode.PHOTO_16MP,
            CaptureMode.NIGHT_SIGHT,
            CaptureMode.PORTRAIT,
            CaptureMode.BOKEH -> topology.mainStandardLargestSize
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
        runCatching { rawImageReader?.close() }
        rawImageReader = null
        isUsingRawNightSession = false
        previewRequestBuilder = null
    }
}
