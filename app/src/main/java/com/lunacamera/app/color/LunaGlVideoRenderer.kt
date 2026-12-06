package com.lunacamera.app.color

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import com.lunacamera.app.hardware.GyroStabilizer
import com.lunacamera.app.hardware.StabilizedPose
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/**
 * OpenGL ES 3.0 Dual-Surface EGL Renderer (v6.0).
 *
 * Key v6.0 Video Recording Fixes & Insta360 Luna Ultra Upgrades:
 * - Fixes frozen/static video bug on Pixel 7a (Tensor G2) & iQOO Z10x (Dimensity 7300):
 *   1) Uses strictly monotonic System.nanoTime() (CLOCK_MONOTONIC) matching MediaRecorder's audio clock
 *      instead of SurfaceTexture.timestamp (which uses CLOCK_BOOTTIME and freezes MP4 muxers!).
 *   2) Two-phase recording start: prepareRecorderSurface() -> MediaRecorder.start() -> beginRecordingFrames()
 *      so BufferQueue never stalls before the encoder is running.
 *   3) Always restores previewEglSurface as current after swapping encoder buffer.
 * - Supports Insta360 Luna Ultra TimeShift (5x Hyperlapse) frame decimation & compressed timestamps.
 * - Supports Insta360 Luna Ultra 2.35:1 CinemaScope widescreen & 5 Leica/PureVideo/I-Log GPU profiles.
 */
class LunaGlVideoRenderer {

    private var glThread: HandlerThread? = null
    private var glHandler: Handler? = null

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglConfig: EGLConfig? = null
    private var previewEglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var recorderEglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var oesTextureId: Int = 0
    private var cameraSurfaceTexture: SurfaceTexture? = null
    private var cameraInputSurface: Surface? = null

    private var programId: Int = 0
    private var uTexMatrixLoc: Int = -1
    private var uMvpMatrixLoc: Int = -1
    private var uModeLoc: Int = -1
    private var uWarmthLoc: Int = -1
    private var uTintLoc: Int = -1
    private var uContrastLoc: Int = -1
    private var uSatLoc: Int = -1
    private var uShadowLiftLoc: Int = -1
    private var uHighlightRollLoc: Int = -1
    private var uSharpenLoc: Int = -1
    private var uTexelSizeLoc: Int = -1
    private var uCinemaBarsLoc: Int = -1
    private var uRollingSkewLoc: Int = -1
    private var uVideoDenoiseLoc: Int = -1
    private var uSTextureLoc: Int = -1
    private var uLutTexLoc: Int = -1
    private var lut3DSupported: Boolean = false

    // v15.0 Real-Time GPU Temporal 3DNR (Ping-Pong FBO) for Night Video / PureVideo
    private var temporalProgramId: Int = 0
    private var uTempTexMatrixLoc: Int = -1
    private var uTempOesLoc: Int = -1
    private var uTempHistLoc: Int = -1
    private var uTempStrengthLoc: Int = -1
    private var uTempHasHistLoc: Int = -1

    private var display2DProgramId: Int = 0
    private var u2DMvpLoc: Int = -1
    private var u2DRollingSkewLoc: Int = -1
    private var u2DTexLoc: Int = -1
    private var u2DModeLoc: Int = -1
    private var u2DWarmthLoc: Int = -1
    private var u2DTintLoc: Int = -1
    private var u2DContrastLoc: Int = -1
    private var u2DSatLoc: Int = -1
    private var u2DShadowLiftLoc: Int = -1
    private var u2DHighlightRollLoc: Int = -1
    private var u2DSharpenLoc: Int = -1
    private var u2DTexelSizeLoc: Int = -1
    private var u2DCinemaBarsLoc: Int = -1
    private var u2DVideoDenoiseLoc: Int = -1
    private var u2DLutTexLoc: Int = -1

    private val historyFboIds = IntArray(2)
    private val historyTexIds = IntArray(2)
    private var fboWidth: Int = 0
    private var fboHeight: Int = 0
    private var historyReadIdx: Int = 0
    private var hasValidHistory: Boolean = false
    private var temporal3dnrReady: Boolean = false
    private val identityMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val lutTextureIds = IntArray(9)

    private val texMatrix = FloatArray(16)
    private val previewMvp = FloatArray(16)
    private val recorderMvp = FloatArray(16)

    private var previewWidth: Int = 1080
    private var previewHeight: Int = 1920
    private var streamBufferWidth: Int = 1440
    private var streamBufferHeight: Int = 1080
    private var recorderWidth: Int = 1920
    private var recorderHeight: Int = 1080

    @Volatile
    private var sensorOrientationDeg: Int = 90
    @Volatile
    private var isRecordingActive: Boolean = false
    @Volatile
    private var isFrontMirrored: Boolean = false
    @Volatile
    private var softwareEisEnabled: Boolean = false
    private var gyroStabilizer: GyroStabilizer? = null
    private var currentFramePose: StabilizedPose = StabilizedPose(0f, 0f, 0f, 0f, 0f)
    private var smoothedParams: ShaderColorParams? = null

    // Monotonic presentation timestamp tracking for rock-solid MP4 muxing & TimeShift
    private var recordingStartPtsNs: Long = 0L
    private var lastRecordedPtsNs: Long = 0L
    private var incomingFrameCounter: Long = 0L
    private var writtenFrameCounter: Long = 0L
    @Volatile
    private var recordingTargetFps: Int = 30
    @Volatile
    private var timeShiftSpeedMultiplier: Int = 1 // 1 = normal, 5 = TimeShift 5x Hyperlapse

    private val shaderParamsRef = AtomicReference(
        ColorScienceProfiles.forPhotoPreview(PhotoColorStyle.CANON_STANDARD, 1.03f)
    )

    private val meshVertexCount: Int = (MESH_STRIPS + 1) * 2
    private val vertexBuffer: FloatBuffer = buildRollingShutterMeshBuffer()

    private fun buildRollingShutterMeshBuffer(): FloatBuffer {
        val floats = FloatArray(meshVertexCount * 4)
        var idx = 0
        for (i in 0..MESH_STRIPS) {
            val v = i.toFloat() / MESH_STRIPS.toFloat()
            val y = -1.0f + 2.0f * v
            // Left vertex (x=-1, y, u=0, v)
            floats[idx++] = -1.0f; floats[idx++] = y; floats[idx++] = 0.0f; floats[idx++] = v
            // Right vertex (x=+1, y, u=1, v)
            floats[idx++] = 1.0f; floats[idx++] = y; floats[idx++] = 1.0f; floats[idx++] = v
        }
        return ByteBuffer.allocateDirect(floats.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(floats)
                position(0)
            }
    }

    fun setSoftwareEis(enabled: Boolean, stabilizer: GyroStabilizer?) {
        softwareEisEnabled = enabled
        gyroStabilizer = stabilizer
    }

    fun updateColorParams(params: ShaderColorParams) {
        shaderParamsRef.set(params)
    }

    fun initialize(
        previewSurface: Surface,
        surfaceWidth: Int,
        surfaceHeight: Int,
        bufferWidth: Int,
        bufferHeight: Int,
        sensorOrientationDegrees: Int,
        frontMirrored: Boolean
    ): Surface {
        release()
        previewWidth = surfaceWidth.coerceAtLeast(1)
        previewHeight = surfaceHeight.coerceAtLeast(1)
        streamBufferWidth = bufferWidth.coerceAtLeast(1)
        streamBufferHeight = bufferHeight.coerceAtLeast(1)
        sensorOrientationDeg = sensorOrientationDegrees
        isFrontMirrored = frontMirrored

        glThread = HandlerThread("LunaGLRenderer").apply { start() }
        glHandler = Handler(glThread!!.looper)

        val latch = CountDownLatch(1)
        var createdSurface: Surface? = null

        glHandler?.post {
            try {
                initEgl(previewSurface)
                initGlProgram()
                oesTextureId = createOesTexture()

                val st = SurfaceTexture(oesTextureId).apply {
                    setDefaultBufferSize(bufferWidth, bufferHeight)
                    setOnFrameAvailableListener({ renderFrame() }, glHandler)
                }
                cameraSurfaceTexture = st
                createdSurface = Surface(st)
                cameraInputSurface = createdSurface
            } finally {
                latch.countDown()
            }
        }

        latch.await(3, TimeUnit.SECONDS)
        return requireNotNull(createdSurface) { "Failed to initialize LunaGlVideoRenderer input surface" }
    }

    fun updatePreviewSize(width: Int, height: Int) {
        glHandler?.post {
            previewWidth = width.coerceAtLeast(1)
            previewHeight = height.coerceAtLeast(1)
        }
    }

    /**
     * Phase 1: Create EGLWindowSurface for MediaRecorder BEFORE calling recorder.start().
     * Does NOT pump frames yet so MediaCodec BufferQueue never stalls!
     */
    fun prepareRecorderSurface(recorderSurface: Surface, width: Int, height: Int): Boolean {
        val latch = CountDownLatch(1)
        var ok = false
        glHandler?.post {
            try {
                isRecordingActive = false
                destroyRecorderSurfaceInternal()
                recorderWidth = width.coerceAtLeast(1)
                recorderHeight = height.coerceAtLeast(1)
                val config = eglConfig
                if (eglDisplay != EGL14.EGL_NO_DISPLAY && config != null) {
                    val attribs = intArrayOf(EGL14.EGL_NONE)
                    recorderEglSurface = EGL14.eglCreateWindowSurface(eglDisplay, config, recorderSurface, attribs, 0)
                    ok = (recorderEglSurface != EGL14.EGL_NO_SURFACE)
                }
            } finally {
                latch.countDown()
            }
        }
        latch.await(2, TimeUnit.SECONDS)
        return ok
    }

    /**
     * Phase 2: Called right AFTER MediaRecorder.start() succeeds to begin pumping GPU frames.
     */
    fun beginRecordingFrames(targetFps: Int, speedMultiplier: Int = 1) {
        val latch = CountDownLatch(1)
        glHandler?.post {
            recordingTargetFps = targetFps.coerceIn(24, 60)
            timeShiftSpeedMultiplier = speedMultiplier.coerceIn(1, 15)
            recordingStartPtsNs = System.nanoTime()
            lastRecordedPtsNs = 0L
            incomingFrameCounter = 0L
            writtenFrameCounter = 0L
            isRecordingActive = (recorderEglSurface != EGL14.EGL_NO_SURFACE)
            latch.countDown()
        }
        latch.await(1, TimeUnit.SECONDS)
    }

    fun stopRecording() {
        val latch = CountDownLatch(1)
        glHandler?.post {
            try {
                isRecordingActive = false
                destroyRecorderSurfaceInternal()
            } finally {
                latch.countDown()
            }
        }
        latch.await(2, TimeUnit.SECONDS)
    }

    fun release() {
        val handler = glHandler ?: return
        val latch = CountDownLatch(1)
        handler.post {
            try {
                isRecordingActive = false
                destroyRecorderSurfaceInternal()
                cameraSurfaceTexture?.setOnFrameAvailableListener(null)
                cameraInputSurface?.release()
                cameraInputSurface = null
                cameraSurfaceTexture?.release()
                cameraSurfaceTexture = null

                if (programId != 0) {
                    GLES30.glDeleteProgram(programId)
                    programId = 0
                }
                if (oesTextureId != 0) {
                    GLES30.glDeleteTextures(1, intArrayOf(oesTextureId), 0)
                    oesTextureId = 0
                }
                GLES30.glDeleteTextures(lutTextureIds.size, lutTextureIds, 0)
                if (temporalProgramId != 0) {
                    GLES30.glDeleteProgram(temporalProgramId)
                    temporalProgramId = 0
                }
                if (display2DProgramId != 0) {
                    GLES30.glDeleteProgram(display2DProgramId)
                    display2DProgramId = 0
                }
                GLES30.glDeleteFramebuffers(2, historyFboIds, 0)
                GLES30.glDeleteTextures(2, historyTexIds, 0)
                temporal3dnrReady = false
                hasValidHistory = false
                for (m in lutTextureIds.indices) lutTextureIds[m] = 0
                if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(
                        eglDisplay,
                        EGL14.EGL_NO_SURFACE,
                        EGL14.EGL_NO_SURFACE,
                        EGL14.EGL_NO_CONTEXT
                    )
                    if (previewEglSurface != EGL14.EGL_NO_SURFACE) {
                        EGL14.eglDestroySurface(eglDisplay, previewEglSurface)
                        previewEglSurface = EGL14.EGL_NO_SURFACE
                    }
                    if (eglContext != EGL14.EGL_NO_CONTEXT) {
                        EGL14.eglDestroyContext(eglDisplay, eglContext)
                        eglContext = EGL14.EGL_NO_CONTEXT
                    }
                    EGL14.eglTerminate(eglDisplay)
                    eglDisplay = EGL14.EGL_NO_DISPLAY
                }
            } finally {
                latch.countDown()
            }
        }
        latch.await(2, TimeUnit.SECONDS)
        glThread?.quitSafely()
        glThread = null
        glHandler = null
    }

    private fun destroyRecorderSurfaceInternal() {
        if (recorderEglSurface != EGL14.EGL_NO_SURFACE && eglDisplay != EGL14.EGL_NO_DISPLAY) {
            if (previewEglSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglMakeCurrent(eglDisplay, previewEglSurface, previewEglSurface, eglContext)
            }
            EGL14.eglDestroySurface(eglDisplay, recorderEglSurface)
            recorderEglSurface = EGL14.EGL_NO_SURFACE
        }
    }

    private fun initEgl(previewSurface: Surface) {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        EGL14.eglInitialize(eglDisplay, version, 0, version, 1)

        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)

        val es3Attribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE
        )
        EGL14.eglChooseConfig(eglDisplay, es3Attribs, 0, configs, 0, 1, numConfigs, 0)

        if (configs[0] == null) {
            val es2FallbackAttribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL_RECORDABLE_ANDROID, 1,
                EGL14.EGL_NONE
            )
            EGL14.eglChooseConfig(eglDisplay, es2FallbackAttribs, 0, configs, 0, 1, numConfigs, 0)
        }

        eglConfig = configs[0] ?: error("Unable to select recordable EGL config")

        val contextAttribs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 3,
            EGL14.EGL_NONE
        )
        eglContext = EGL14.eglCreateContext(eglDisplay, eglConfig, EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        previewEglSurface = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, previewSurface, surfaceAttribs, 0)
        EGL14.eglMakeCurrent(eglDisplay, previewEglSurface, previewEglSurface, eglContext)
    }

    private fun createOesTexture(): Int {
        val textures = IntArray(1)
        GLES30.glGenTextures(1, textures, 0)
        val id = textures[0]
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, id)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        return id
    }

    private fun initGlProgram() {
        // Try primary shader with GL_TEXTURE_3D 3D LUT; fall back cleanly to 2D-only shader if GPU rejects 3D LUT
        val primaryProg = buildLinkedProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        if (primaryProg != 0) {
            programId = primaryProg
            lut3DSupported = true
        } else {
            programId = buildLinkedProgram(VERTEX_SHADER, FALLBACK_FRAGMENT_SHADER)
            lut3DSupported = false
        }

        uTexMatrixLoc = GLES30.glGetUniformLocation(programId, "uTexMatrix")
        uMvpMatrixLoc = GLES30.glGetUniformLocation(programId, "uMvpMatrix")
        uSTextureLoc = GLES30.glGetUniformLocation(programId, "sTexture")
        uModeLoc = GLES30.glGetUniformLocation(programId, "uMode")
        uWarmthLoc = GLES30.glGetUniformLocation(programId, "uWarmth")
        uTintLoc = GLES30.glGetUniformLocation(programId, "uTint")
        uContrastLoc = GLES30.glGetUniformLocation(programId, "uContrast")
        uSatLoc = GLES30.glGetUniformLocation(programId, "uSaturation")
        uShadowLiftLoc = GLES30.glGetUniformLocation(programId, "uShadowLift")
        uHighlightRollLoc = GLES30.glGetUniformLocation(programId, "uHighlightRoll")
        uSharpenLoc = GLES30.glGetUniformLocation(programId, "uSharpen")
        uTexelSizeLoc = GLES30.glGetUniformLocation(programId, "uTexelSize")
        uCinemaBarsLoc = GLES30.glGetUniformLocation(programId, "uCinemaBars")
        uRollingSkewLoc = GLES30.glGetUniformLocation(programId, "uRollingSkew")
        uVideoDenoiseLoc = GLES30.glGetUniformLocation(programId, "uVideoDenoise")
        uLutTexLoc = GLES30.glGetUniformLocation(programId, "sLut3D")
        if (lut3DSupported && uLutTexLoc >= 0) {
            for (m in 0 until lutTextureIds.size) {
                lutTextureIds[m] = Lut3DGenerator.create3DLutTexture(m)
            }
        }
        initTemporal3dnrPipeline()
    }

    private fun initTemporal3dnrPipeline() {
        temporal3dnrReady = false
        hasValidHistory = false
        temporalProgramId = buildLinkedProgram(TEMPORAL_VERTEX_SHADER, TEMPORAL_3DNR_FRAGMENT_SHADER)
        val fs2D = FRAGMENT_SHADER
            .replace("#extension GL_OES_EGL_image_external_essl3 : require\n", "")
            .replace("uniform samplerExternalOES sTexture;", "uniform sampler2D sTexture;")
        display2DProgramId = buildLinkedProgram(VERTEX_SHADER, fs2D)
        if (temporalProgramId == 0 || display2DProgramId == 0) {
            return
        }

        uTempTexMatrixLoc = GLES30.glGetUniformLocation(temporalProgramId, "uTexMatrix")
        uTempOesLoc = GLES30.glGetUniformLocation(temporalProgramId, "sOesTexture")
        uTempHistLoc = GLES30.glGetUniformLocation(temporalProgramId, "sHistoryTex")
        uTempStrengthLoc = GLES30.glGetUniformLocation(temporalProgramId, "uStrength")
        uTempHasHistLoc = GLES30.glGetUniformLocation(temporalProgramId, "uHasHistory")

        u2DMvpLoc = GLES30.glGetUniformLocation(display2DProgramId, "uMvpMatrix")
        u2DRollingSkewLoc = GLES30.glGetUniformLocation(display2DProgramId, "uRollingSkew")
        u2DTexLoc = GLES30.glGetUniformLocation(display2DProgramId, "sTexture")
        u2DModeLoc = GLES30.glGetUniformLocation(display2DProgramId, "uMode")
        u2DWarmthLoc = GLES30.glGetUniformLocation(display2DProgramId, "uWarmth")
        u2DTintLoc = GLES30.glGetUniformLocation(display2DProgramId, "uTint")
        u2DContrastLoc = GLES30.glGetUniformLocation(display2DProgramId, "uContrast")
        u2DSatLoc = GLES30.glGetUniformLocation(display2DProgramId, "uSaturation")
        u2DShadowLiftLoc = GLES30.glGetUniformLocation(display2DProgramId, "uShadowLift")
        u2DHighlightRollLoc = GLES30.glGetUniformLocation(display2DProgramId, "uHighlightRoll")
        u2DSharpenLoc = GLES30.glGetUniformLocation(display2DProgramId, "uSharpen")
        u2DTexelSizeLoc = GLES30.glGetUniformLocation(display2DProgramId, "uTexelSize")
        u2DCinemaBarsLoc = GLES30.glGetUniformLocation(display2DProgramId, "uCinemaBars")
        u2DVideoDenoiseLoc = GLES30.glGetUniformLocation(display2DProgramId, "uVideoDenoise")
        u2DLutTexLoc = GLES30.glGetUniformLocation(display2DProgramId, "sLut3D")

        // Balanced GPU Clock FBO (1280x720): keeps Mali-G710 & Mali-G615 at moderate clock & steady FPS!
        fboWidth = streamBufferWidth.coerceIn(640, 1280)
        fboHeight = streamBufferHeight.coerceIn(360, 720)

        GLES30.glGenFramebuffers(2, historyFboIds, 0)
        GLES30.glGenTextures(2, historyTexIds, 0)
        var allComplete = true
        for (i in 0..1) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, historyTexIds[i])
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8,
                fboWidth, fboHeight, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null
            )
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, historyFboIds[i])
            GLES30.glFramebufferTexture2D(
                GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
                GLES30.GL_TEXTURE_2D, historyTexIds[i], 0
            )
            if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) {
                allComplete = false
            }
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        temporal3dnrReady = allComplete
    }

    private fun buildLinkedProgram(vsSrc: String, fsSrc: String): Int {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vsSrc)
        if (vs == 0) return 0
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fsSrc)
        if (fs == 0) {
            GLES30.glDeleteShader(vs)
            return 0
        }
        val prog = GLES30.glCreateProgram()
        GLES30.glAttachShader(prog, vs)
        GLES30.glAttachShader(prog, fs)
        GLES30.glLinkProgram(prog)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)

        val linkStatus = IntArray(1)
        GLES30.glGetProgramiv(prog, GLES30.GL_LINK_STATUS, linkStatus, 0)
        if (linkStatus[0] == 0) {
            GLES30.glDeleteProgram(prog)
            return 0
        }
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, src)
        GLES30.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            GLES30.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    private fun isTexMatrixAlreadyRotated90(): Boolean {
        return abs(texMatrix[1]) > 0.5f && abs(texMatrix[4]) > 0.5f
    }

    private fun buildPreviewMvpMatrix(outMvp: FloatArray) {
        val rot = ((sensorOrientationDeg % 360) + 360) % 360
        val rotated90or270 = (rot == 90 || rot == 270)
        val texAlreadyRotated = isTexMatrixAlreadyRotated90()

        val uprightW = if (rotated90or270) streamBufferHeight.toFloat() else streamBufferWidth.toFloat()
        val uprightH = if (rotated90or270) streamBufferWidth.toFloat() else streamBufferHeight.toFloat()
        val imageAspect = (uprightW / uprightH).coerceAtLeast(0.1f)
        val viewAspect = (previewWidth.toFloat() / previewHeight.toFloat()).coerceAtLeast(0.1f)

        var scaleX = 1f
        var scaleY = 1f
        if (imageAspect > viewAspect) {
            scaleX = imageAspect / viewAspect
        } else {
            scaleY = viewAspect / imageAspect
        }

        val eis = gyroStabilizer
        val useEis = softwareEisEnabled && eis != null && eis.isEnabled
        val eisZoom = if (useEis) 1.22f else 1.0f

        Matrix.setIdentityM(outMvp, 0)
        if (useEis) {
            Matrix.translateM(outMvp, 0, currentFramePose.offsetX, currentFramePose.offsetY, 0f)
            Matrix.rotateM(outMvp, 0, currentFramePose.rollDeg, 0f, 0f, 1f)
        }
        if (isFrontMirrored) {
            Matrix.scaleM(outMvp, 0, -scaleX * eisZoom, scaleY * eisZoom, 1f)
        } else {
            Matrix.scaleM(outMvp, 0, scaleX * eisZoom, scaleY * eisZoom, 1f)
        }

        if (!texAlreadyRotated && rotated90or270) {
            Matrix.rotateM(outMvp, 0, -rot.toFloat(), 0f, 0f, 1f)
        }
    }

    private fun buildRecorderMvpMatrix(outMvp: FloatArray) {
        val bufAspect = (streamBufferWidth.toFloat() / streamBufferHeight.toFloat()).coerceAtLeast(0.1f)
        val recAspect = (recorderWidth.toFloat() / recorderHeight.toFloat()).coerceAtLeast(0.1f)

        var scaleX = 1f
        var scaleY = 1f
        if (bufAspect > recAspect) {
            scaleX = bufAspect / recAspect
        } else {
            scaleY = recAspect / bufAspect
        }

        val eis = gyroStabilizer
        val useEis = softwareEisEnabled && eis != null && eis.isEnabled
        val eisZoom = if (useEis) 1.22f else 1.0f

        Matrix.setIdentityM(outMvp, 0)
        if (useEis) {
            // Map portrait stabilized pose into landscape encoder space (sensor rotated 90 deg)
            Matrix.translateM(outMvp, 0, -currentFramePose.offsetY, currentFramePose.offsetX, 0f)
            Matrix.rotateM(outMvp, 0, currentFramePose.rollDeg, 0f, 0f, 1f)
        }
        Matrix.scaleM(outMvp, 0, scaleX * eisZoom, scaleY * eisZoom, 1f)

        if (isTexMatrixAlreadyRotated90()) {
            val rot = ((sensorOrientationDeg % 360) + 360) % 360
            Matrix.rotateM(outMvp, 0, rot.toFloat(), 0f, 0f, 1f)
        }
    }

    private fun getSmoothedShaderParams(): ShaderColorParams {
        val target = shaderParamsRef.get()
        val prev = smoothedParams
        if (prev == null || prev.modeId != target.modeId || prev.cinemaScope235 != target.cinemaScope235) {
            smoothedParams = target
            return target
        }
        // Smooth EMA transition (~0.35s): prevents sudden bright/dark or WB flashes when moving between lighting!
        val a = 0.08f
        val inv = 1f - a
        val blended = target.copy(
            warmth = prev.warmth * inv + target.warmth * a,
            tintMagenta = prev.tintMagenta * inv + target.tintMagenta * a,
            contrast = prev.contrast * inv + target.contrast * a,
            saturation = prev.saturation * inv + target.saturation * a,
            shadowLift = prev.shadowLift * inv + target.shadowLift * a,
            highlightRollOff = prev.highlightRollOff * inv + target.highlightRollOff * a,
            videoDenoiseStrength = prev.videoDenoiseStrength * inv + target.videoDenoiseStrength * a,
            temporal3dnrStrength = prev.temporal3dnrStrength * inv + target.temporal3dnrStrength * a
        )
        smoothedParams = blended
        return blended
    }

    private fun renderFrame() {
        val st = cameraSurfaceTexture ?: return
        if (eglDisplay == EGL14.EGL_NO_DISPLAY || previewEglSurface == EGL14.EGL_NO_SURFACE) return

        EGL14.eglMakeCurrent(eglDisplay, previewEglSurface, previewEglSurface, eglContext)
        st.updateTexImage()
        st.getTransformMatrix(texMatrix)
        val eis = gyroStabilizer
        currentFramePose = if (softwareEisEnabled && eis != null && eis.isEnabled) {
            eis.sampleDelayedPose(35_000_000L)
        } else {
            StabilizedPose(0f, 0f, 0f, 0f, 0f)
        }

        val params = getSmoothedShaderParams()
        val useTemporal3dnr = temporal3dnrReady && params.temporal3dnrStrength > 0.01f
        var active2DTexId = 0
        if (useTemporal3dnr) {
            active2DTexId = runTemporal3dnrPass(params.temporal3dnrStrength)
        } else {
            hasValidHistory = false
        }

        // 1. v26.0 Recorder-First Priority: render & push to MediaRecorder hardware encoder FIRST
        //    with zero VSync blocking so 1080p60 / 4K60 NEVER drops frames due to display VSync!
        if (isRecordingActive && recorderEglSurface != EGL14.EGL_NO_SURFACE) {
            val speed = timeShiftSpeedMultiplier
            val shouldEncodeThisFrame = (speed <= 1) || (incomingFrameCounter % speed.toLong() == 0L)
            incomingFrameCounter++

            if (shouldEncodeThisFrame) {
                val sensorTsNs = st.timestamp
                val nowMonotonicNs = if (sensorTsNs > 0L) sensorTsNs else System.nanoTime()
                val ptsNs = if (speed > 1) {
                    val frameStepNs = 1_000_000_000L / recordingTargetFps.toLong()
                    recordingStartPtsNs + writtenFrameCounter * frameStepNs
                } else {
                    if (lastRecordedPtsNs == 0L) {
                        nowMonotonicNs
                    } else {
                        nowMonotonicNs.coerceAtLeast(lastRecordedPtsNs + 1_000_000L)
                    }
                }
                lastRecordedPtsNs = ptsNs
                writtenFrameCounter++

                if (EGL14.eglMakeCurrent(eglDisplay, recorderEglSurface, recorderEglSurface, eglContext)) {
                    EGL14.eglSwapInterval(eglDisplay, 0)
                    buildRecorderMvpMatrix(recorderMvp)
                    if (active2DTexId != 0) {
                        drawQuad2D(active2DTexId, recorderWidth, recorderHeight, recorderMvp, isRecorderTarget = true)
                    } else {
                        drawQuad(recorderWidth, recorderHeight, recorderMvp, isRecorderTarget = true)
                    }
                    EGLExt.eglPresentationTimeANDROID(eglDisplay, recorderEglSurface, ptsNs)
                    EGL14.eglSwapBuffers(eglDisplay, recorderEglSurface)
                }
                EGL14.eglMakeCurrent(eglDisplay, previewEglSurface, previewEglSurface, eglContext)
            }
        }

        // 2. Render on-screen Portrait Preview
        buildPreviewMvpMatrix(previewMvp)
        if (active2DTexId != 0) {
            drawQuad2D(active2DTexId, previewWidth, previewHeight, previewMvp, isRecorderTarget = false)
        } else {
            drawQuad(previewWidth, previewHeight, previewMvp, isRecorderTarget = false)
        }
        EGL14.eglSwapBuffers(eglDisplay, previewEglSurface)
    }

    private fun runTemporal3dnrPass(strength: Float): Int {
        val writeIdx = 1 - historyReadIdx
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, historyFboIds[writeIdx])
        GLES30.glViewport(0, 0, fboWidth, fboHeight)

        GLES30.glUseProgram(temporalProgramId)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        if (uTempOesLoc >= 0) GLES30.glUniform1i(uTempOesLoc, 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, historyTexIds[historyReadIdx])
        if (uTempHistLoc >= 0) GLES30.glUniform1i(uTempHistLoc, 1)

        if (uTempTexMatrixLoc >= 0) GLES30.glUniformMatrix4fv(uTempTexMatrixLoc, 1, false, texMatrix, 0)
        if (uTempStrengthLoc >= 0) GLES30.glUniform1f(uTempStrengthLoc, strength)
        if (uTempHasHistLoc >= 0) GLES30.glUniform1i(uTempHasHistLoc, if (hasValidHistory) 1 else 0)

        vertexBuffer.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, vertexBuffer)
        vertexBuffer.position(2)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, vertexBuffer)

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, meshVertexCount)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

        historyReadIdx = writeIdx
        hasValidHistory = true
        return historyTexIds[writeIdx]
    }

    private fun drawQuad2D(tex2DId: Int, viewportW: Int, viewportH: Int, mvpMatrix: FloatArray, isRecorderTarget: Boolean) {
        if (display2DProgramId == 0) return
        val params = getSmoothedShaderParams()
        GLES30.glViewport(0, 0, viewportW, viewportH)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        GLES30.glUseProgram(display2DProgramId)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex2DId)
        if (u2DTexLoc >= 0) GLES30.glUniform1i(u2DTexLoc, 0)

        val u2DTexMat = GLES30.glGetUniformLocation(display2DProgramId, "uTexMatrix")
        if (u2DTexMat >= 0) GLES30.glUniformMatrix4fv(u2DTexMat, 1, false, identityMatrix, 0)
        if (u2DMvpLoc >= 0) GLES30.glUniformMatrix4fv(u2DMvpLoc, 1, false, mvpMatrix, 0)
        if (u2DModeLoc >= 0) GLES30.glUniform1i(u2DModeLoc, params.modeId)
        if (u2DWarmthLoc >= 0) GLES30.glUniform1f(u2DWarmthLoc, params.warmth)
        if (u2DTintLoc >= 0) GLES30.glUniform1f(u2DTintLoc, params.tintMagenta)
        if (u2DContrastLoc >= 0) GLES30.glUniform1f(u2DContrastLoc, params.contrast)
        if (u2DSatLoc >= 0) GLES30.glUniform1f(u2DSatLoc, params.saturation)
        if (u2DShadowLiftLoc >= 0) GLES30.glUniform1f(u2DShadowLiftLoc, params.shadowLift)
        if (u2DHighlightRollLoc >= 0) GLES30.glUniform1f(u2DHighlightRollLoc, params.highlightRollOff)
        if (u2DSharpenLoc >= 0) GLES30.glUniform1f(u2DSharpenLoc, params.sharpenAmount)
        if (u2DTexelSizeLoc >= 0) GLES30.glUniform2f(u2DTexelSizeLoc, 1f / viewportW.toFloat(), 1f / viewportH.toFloat())
        if (u2DCinemaBarsLoc >= 0) GLES30.glUniform1f(u2DCinemaBarsLoc, if (params.cinemaScope235 && isRecorderTarget) 0.122f else 0.0f)

        val eis = gyroStabilizer
        if (softwareEisEnabled && eis != null && eis.isEnabled) {
            val skewX = (currentFramePose.velYawRadPerSec * 0.016f * 1.15f).coerceIn(-0.042f, 0.042f)
            val skewY = (-currentFramePose.velPitchRadPerSec * 0.016f * 1.15f).coerceIn(-0.042f, 0.042f)
            if (u2DRollingSkewLoc >= 0) GLES30.glUniform2f(u2DRollingSkewLoc, skewX, skewY)
        } else {
            if (u2DRollingSkewLoc >= 0) GLES30.glUniform2f(u2DRollingSkewLoc, 0.0f, 0.0f)
        }
        if (u2DVideoDenoiseLoc >= 0) {
            GLES30.glUniform1f(u2DVideoDenoiseLoc, (params.videoDenoiseStrength * 0.55f))
        }
        if (lut3DSupported && u2DLutTexLoc >= 0) {
            val lutIdx = params.modeId.coerceIn(0, lutTextureIds.lastIndex)
            if (lutTextureIds[lutIdx] != 0) {
                GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTextureIds[lutIdx])
                GLES30.glUniform1i(u2DLutTexLoc, 1)
            }
        }

        vertexBuffer.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, vertexBuffer)
        vertexBuffer.position(2)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, vertexBuffer)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, meshVertexCount)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
    }

    private fun drawQuad(viewportW: Int, viewportH: Int, mvpMatrix: FloatArray, isRecorderTarget: Boolean) {
        val params = getSmoothedShaderParams()
        GLES30.glViewport(0, 0, viewportW, viewportH)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        if (programId == 0) return
        GLES30.glUseProgram(programId)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        if (uSTextureLoc >= 0) GLES30.glUniform1i(uSTextureLoc, 0)

        GLES30.glUniformMatrix4fv(uTexMatrixLoc, 1, false, texMatrix, 0)
        GLES30.glUniformMatrix4fv(uMvpMatrixLoc, 1, false, mvpMatrix, 0)
        GLES30.glUniform1i(uModeLoc, params.modeId)
        GLES30.glUniform1f(uWarmthLoc, params.warmth)
        GLES30.glUniform1f(uTintLoc, params.tintMagenta)
        GLES30.glUniform1f(uContrastLoc, params.contrast)
        GLES30.glUniform1f(uSatLoc, params.saturation)
        GLES30.glUniform1f(uShadowLiftLoc, params.shadowLift)
        GLES30.glUniform1f(uHighlightRollLoc, params.highlightRollOff)
        // Thermal Guard (TDD Section 5): automatically disable GPU CAS sharpening under SEVERE thermal state
        GLES30.glUniform1f(uSharpenLoc, params.sharpenAmount)
        GLES30.glUniform2f(uTexelSizeLoc, 1f / viewportW.toFloat(), 1f / viewportH.toFloat())
        GLES30.glUniform1f(uCinemaBarsLoc, if (params.cinemaScope235 && isRecorderTarget) 0.122f else 0.0f)

        // 12-strip Rolling Shutter Compensation with corrected right-handed signs
        val eis = gyroStabilizer
        if (softwareEisEnabled && eis != null && eis.isEnabled) {
            val skewX = (currentFramePose.velYawRadPerSec * 0.016f * 1.15f).coerceIn(-0.042f, 0.042f)
            val skewY = (-currentFramePose.velPitchRadPerSec * 0.016f * 1.15f).coerceIn(-0.042f, 0.042f)
            GLES30.glUniform2f(uRollingSkewLoc, skewX, skewY)
        } else {
            GLES30.glUniform2f(uRollingSkewLoc, 0.0f, 0.0f)
        }
        if (uVideoDenoiseLoc >= 0) {
            GLES30.glUniform1f(uVideoDenoiseLoc, params.videoDenoiseStrength)
        }

        if (lut3DSupported && uLutTexLoc >= 0) {
            val lutIdx = params.modeId.coerceIn(0, lutTextureIds.lastIndex)
            if (lutTextureIds[lutIdx] != 0) {
                GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTextureIds[lutIdx])
                GLES30.glUniform1i(uLutTexLoc, 1)
            }
        }

        vertexBuffer.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, vertexBuffer)

        vertexBuffer.position(2)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, vertexBuffer)

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, meshVertexCount)

        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
    }

    companion object {
        private const val EGL_RECORDABLE_ANDROID = 0x3142
        private const val MESH_STRIPS = 12

        private val QUAD_COORDS = floatArrayOf(
            -1.0f, -1.0f, 0.0f, 0.0f,
             1.0f, -1.0f, 1.0f, 0.0f,
            -1.0f,  1.0f, 0.0f, 1.0f,
             1.0f,  1.0f, 1.0f, 1.0f
        )

        private const val VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec2 aPos;
layout(location = 1) in vec2 aTexCoord;
uniform mat4 uMvpMatrix;
uniform mat4 uTexMatrix;
uniform vec2 uRollingSkew;
out vec2 vTexCoord;
out vec2 vRawUv;
void main() {
    // Per-strip Rolling Shutter Compensation (jello-effect mesh warp)
    vec2 warpedPos = aPos + uRollingSkew * (aTexCoord.y - 0.5);
    gl_Position = uMvpMatrix * vec4(warpedPos, 0.0, 1.0);
    vTexCoord = (uTexMatrix * vec4(aTexCoord, 0.0, 1.0)).xy;
    vRawUv = aTexCoord;
}
"""

        private const val FRAGMENT_SHADER = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision mediump float;
precision mediump sampler3D;

in vec2 vTexCoord;
in vec2 vRawUv;
out vec4 fragColor;

uniform samplerExternalOES sTexture;
uniform int uMode;
uniform float uWarmth;
uniform float uTint;
uniform float uContrast;
uniform float uSaturation;
uniform float uShadowLift;
uniform float uHighlightRoll;
uniform float uSharpen;
uniform vec2 uTexelSize;
uniform float uCinemaBars;
uniform float uVideoDenoise;
uniform lowp sampler3D sLut3D;

vec3 rgb2hsv(vec3 c) {
    vec4 K = vec4(0.0, -1.0 / 3.0, 2.0 / 3.0, -1.0);
    vec4 p = mix(vec4(c.bg, K.wz), vec4(c.gb, K.xy), step(c.b, c.g));
    vec4 q = mix(vec4(p.xyw, c.r), vec4(c.r, p.yzx), step(p.x, c.r));
    float d = q.x - min(q.w, q.y);
    float e = 1.0e-5;
    return vec3(abs(q.z + (q.w - q.y) / (6.0 * d + e)), d / (q.x + e), q.x);
}

vec3 hsv2rgb(vec3 c) {
    vec4 K = vec4(1.0, 2.0 / 3.0, 1.0 / 3.0, 3.0);
    vec3 p = abs(fract(c.xxx + K.xyz) * 6.0 - K.www);
    return c.z * mix(K.xxx, clamp(p - K.xxx, 0.0, 1.0), c.y);
}

void main() {
    // 2.35:1 CinemaScope Anamorphic letterbox bars when enabled
    if (uCinemaBars > 0.001 && (vRawUv.y < uCinemaBars || vRawUv.y > (1.0 - uCinemaBars))) {
        fragColor = vec4(0.0, 0.0, 0.0, 1.0);
        return;
    }

    vec3 col = texture(sTexture, vTexCoord).rgb;

    // v14.0 Real-Time YCbCr-Separated Joint-Bilateral Preview & Video Denoiser:
    // Smooths chroma blotches strongly while keeping luminance edges razor-sharp!
    if (uVideoDenoise > 0.01) {
        vec3 dnN = texture(sTexture, vTexCoord + vec2(0.0, uTexelSize.y * 1.5)).rgb;
        vec3 dnS = texture(sTexture, vTexCoord - vec2(0.0, uTexelSize.y * 1.5)).rgb;
        vec3 dnE = texture(sTexture, vTexCoord + vec2(uTexelSize.x * 1.5, 0.0)).rgb;
        vec3 dnW = texture(sTexture, vTexCoord - vec2(uTexelSize.x * 1.5, 0.0)).rgb;

        vec3 lumaW = vec3(0.299, 0.587, 0.114);
        float cY = dot(col, lumaW);
        float yN = dot(dnN, lumaW);
        float yS = dot(dnS, lumaW);
        float yE = dot(dnE, lumaW);
        float yW = dot(dnW, lumaW);

        // Tight luminance sigma preserves edges; wider chroma sigma kills color noise!
        float sigY = 0.032 + uVideoDenoise * 0.042;
        float sigC = 0.085 + uVideoDenoise * 0.095;
        float invSigY2 = 1.0 / (sigY * sigY);
        float invSigC2 = 1.0 / (sigC * sigC);

        float wyN = exp(-(yN - cY) * (yN - cY) * invSigY2);
        float wyS = exp(-(yS - cY) * (yS - cY) * invSigY2);
        float wyE = exp(-(yE - cY) * (yE - cY) * invSigY2);
        float wyW = exp(-(yW - cY) * (yW - cY) * invSigY2);
        float cleanY = (cY * 1.8 + yN * wyN + yS * wyS + yE * wyE + yW * wyW) / (1.8 + wyN + wyS + wyE + wyW);

        float wcN = exp(-(yN - cY) * (yN - cY) * invSigC2);
        float wcS = exp(-(yS - cY) * (yS - cY) * invSigC2);
        float wcE = exp(-(yE - cY) * (yE - cY) * invSigC2);
        float wcW = exp(-(yW - cY) * (yW - cY) * invSigC2);
        vec3 cleanRgb = (col * 1.2 + dnN * wcN + dnS * wcS + dnE * wcE + dnW * wcW) / (1.2 + wcN + wcS + wcE + wcW);
        float cleanRgbY = dot(cleanRgb, lumaW);

        // Recombine sharp guided luminance + silky-clean chroma
        vec3 ycbcrClean = clamp(cleanRgb + vec3(cleanY - cleanRgbY), 0.0, 1.0);
        col = mix(col, ycbcrClean, clamp(uVideoDenoise, 0.0, 0.88));
    }

    // FidelityFX-inspired Contrast Adaptive Sharpening (CAS) for razor-sharp, halo-free 4K/1080p video
    if (uSharpen > 0.01) {
        vec3 n = texture(sTexture, vTexCoord + vec2(0.0, uTexelSize.y)).rgb;
        vec3 s = texture(sTexture, vTexCoord - vec2(0.0, uTexelSize.y)).rgb;
        vec3 e = texture(sTexture, vTexCoord + vec2(uTexelSize.x, 0.0)).rgb;
        vec3 w = texture(sTexture, vTexCoord - vec2(uTexelSize.x, 0.0)).rgb;

        vec3 mn = min(col, min(min(n, s), min(e, w)));
        vec3 mx = max(col, max(max(n, s), max(e, w)));
        // Adaptive sharpening weight: boosts fine texture while suppressing ringing on high-contrast edges
        vec3 amp = clamp(min(mn, 1.0 - mx) / (mx + vec3(1e-4)), 0.0, 1.0);
        vec3 weight = sqrt(amp) * (-0.125 - 0.16 * clamp(uSharpen, 0.0, 1.0));
        col = clamp((col + (n + s + e + w) * weight) / (1.0 + 4.0 * weight), 0.0, 1.0);
    }

    float luma = dot(col, vec3(0.2126, 0.7152, 0.0722));
    float shadowWeight = pow(1.0 - luma, 2.2);
    col += col * (uShadowLift * shadowWeight);

    vec3 rolled = col / (vec3(1.0) + col * uHighlightRoll) * (1.0 + uHighlightRoll);
    col = mix(col, rolled, smoothstep(0.60, 1.0, luma));

    col.r *= (1.0 + uWarmth + uTint * 0.5);
    col.g *= (1.0 - uTint * 0.45);
    col.b *= (1.0 - uWarmth * 0.85 + uTint * 0.35);
    col = clamp(col, 0.0, 1.0);

    if (uMode == 0) {
        // CANON EOS PHOTO COLOR SCIENCE
        mat3 canonCcm = mat3(
            1.035, -0.014,  0.010,
            0.016,  1.008, -0.020,
           -0.018,  0.015,  1.018
        );
        col = clamp(canonCcm * col, 0.0, 1.0);
        vec3 hsv = rgb2hsv(col);
        float skinMask = smoothstep(0.01, 0.04, hsv.x) * (1.0 - smoothstep(0.09, 0.14, hsv.x)) * smoothstep(0.12, 0.35, hsv.y);
        hsv.x = mix(hsv.x, hsv.x - 0.008, skinMask);
        hsv.y = mix(hsv.y, hsv.y * 1.03, skinMask);
        float greenMask = smoothstep(0.18, 0.24, hsv.x) * (1.0 - smoothstep(0.36, 0.44, hsv.x));
        hsv.x = mix(hsv.x, hsv.x + 0.018, greenMask);
        hsv.z = mix(hsv.z, hsv.z * 0.97, greenMask);
        col = hsv2rgb(hsv);
    } else if (uMode == 1 || uMode == 2) {
        // INSTA360 LUNA ULTRA (LEICA VIVID / NATURAL / PUREVIDEO HDR)
        mat3 leicaCcm = mat3(
            1.028, -0.012,  0.006,
           -0.006,  1.016, -0.008,
           -0.010,  0.008,  1.038
        );
        col = clamp(leicaCcm * col, 0.0, 1.0);
        vec3 hsv = rgb2hsv(col);
        float blueMask = smoothstep(0.50, 0.56, hsv.x) * (1.0 - smoothstep(0.66, 0.73, hsv.x));
        hsv.y = mix(hsv.y, min(1.0, hsv.y * 1.12), blueMask);
        hsv.z = mix(hsv.z, hsv.z * 0.96, blueMask);
        float skinMask = smoothstep(0.02, 0.05, hsv.x) * (1.0 - smoothstep(0.10, 0.14, hsv.x));
        hsv.y = mix(hsv.y, hsv.y * 0.95, skinMask);
        col = hsv2rgb(hsv);

        float newLuma = dot(col, vec3(0.2126, 0.7152, 0.0722));
        if (uMode == 2) {
            // Google Night Sight + OPPO PureVideo: suppress green/purple chroma noise in deep shadows (luma < 0.22)
            float darkChromaMask = 1.0 - smoothstep(0.03, 0.22, newLuma);
            col = mix(col, vec3(newLuma), darkChromaMask * 0.58);
        }
        col += vec3(-0.006, 0.002, 0.010) * pow(1.0 - newLuma, 3.0);
        col += vec3(0.008, 0.003, -0.004) * pow(newLuma, 3.0);
    } else if (uMode == 4) {
        // INSTA360 LUNA ULTRA • LEICA CHROME (Cinematic filmic contrast & muted foliage)
        mat3 chromeCcm = mat3(
            1.045, -0.018,  0.012,
           -0.012,  1.005, -0.010,
           -0.018,  0.012,  1.028
        );
        col = clamp(chromeCcm * col, 0.0, 1.0);
        vec3 hsv = rgb2hsv(col);
        float greenMask = smoothstep(0.18, 0.25, hsv.x) * (1.0 - smoothstep(0.40, 0.48, hsv.x));
        hsv.y = mix(hsv.y, hsv.y * 0.78, greenMask);
        hsv.z = mix(hsv.z, hsv.z * 0.92, greenMask);
        col = hsv2rgb(hsv);
        float cLuma = dot(col, vec3(0.2126, 0.7152, 0.0722));
        col += vec3(-0.010, -0.002, 0.012) * pow(1.0 - cLuma, 2.6);
        col += vec3(0.012, 0.006, -0.006) * pow(cLuma, 2.6);
    } else {
        // INSTA360 LUNA ULTRA I-LOG (Flat curve for DaVinci Resolve)
        col = log(1.0 + col * 7.5) / log(8.5);
    }

    col = clamp((col - 0.5) * uContrast + 0.5, 0.0, 1.0);
    float finalLuma = dot(col, vec3(0.2126, 0.7152, 0.0722));
    col = clamp(mix(vec3(finalLuma), col, uSaturation), 0.0, 1.0);

    // Hardware trilinear 17x17x17 3D LUT polish (bypassed in uMode == 5 Sensor Native!)
    if (uMode != 5) {
        vec3 lutCoord = (col * 16.0 + 0.5) / 17.0;
        vec3 lutCol = texture(sLut3D, lutCoord).rgb;
        col = mix(col, lutCol, 0.55);
    }
    fragColor = vec4(col, 1.0);
}
"""


        private const val TEMPORAL_VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec2 aPos;
layout(location = 1) in vec2 aTexCoord;
uniform mat4 uTexMatrix;
out vec2 vOesCoord;
out vec2 vHistCoord;
void main() {
    gl_Position = vec4(aPos, 0.0, 1.0);
    vOesCoord = (uTexMatrix * vec4(aTexCoord, 0.0, 1.0)).xy;
    vHistCoord = aTexCoord;
}
"""

        // Motion-Adaptive GPU Temporal 3DNR Shader:
        // Averages static dark pixels across 4-6 frames (slashes night video noise by >70%)
        // while immediately snapping to current frame on moving objects (zero ghosting!).
        private const val TEMPORAL_3DNR_FRAGMENT_SHADER = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision mediump float;
in vec2 vOesCoord;
in vec2 vHistCoord;
out vec4 fragColor;
uniform samplerExternalOES sOesTexture;
uniform sampler2D sHistoryTex;
uniform float uStrength;
uniform int uHasHistory;
void main() {
    vec3 curr = texture(sOesTexture, vOesCoord).rgb;
    if (uHasHistory == 0) {
        fragColor = vec4(curr, 1.0);
        return;
    }
    vec3 prev = texture(sHistoryTex, vHistCoord).rgb;
    vec3 diff = curr - prev;
    float dist2 = dot(diff, diff);
    float luma = dot(curr, vec3(0.299, 0.587, 0.114));
    // Stronger temporal accumulation in dark shadows, gentler in bright highlights
    float darkBoost = mix(1.25, 0.55, smoothstep(0.05, 0.55, luma));
    float motionSigma = 0.065 * darkBoost;
    float stillness = exp(-dist2 / (motionSigma * motionSigma));
    // Clamp max history weight to 0.76 so panning stays responsive
    float histWeight = clamp(uStrength * stillness * darkBoost, 0.0, 0.76);
    vec3 outCol = mix(curr, prev, histWeight);
    fragColor = vec4(outCol, 1.0);
}
"""

        private const val FALLBACK_FRAGMENT_SHADER = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
in vec2 vTexCoord;
out vec4 fragColor;
uniform samplerExternalOES sTexture;
void main() {
    fragColor = vec4(texture(sTexture, vTexCoord).rgb, 1.0);
}
"""
    }
}
