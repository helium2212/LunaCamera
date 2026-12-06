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
import java.util.concurrent.atomic.AtomicReference

/**
 * OpenGL ES 3.0 Dual-Surface EGL Renderer (v2).
 *
 * Fixes from v1:
 * - Accurate sensor-orientation rotation matrix (90 deg rear / 270 deg front) for Portrait viewfinder.
 * - Zero-distortion Center-Crop aspect ratio scaling between camera buffer (4:3 or 16:9) and screen (20:9).
 * - Proper 1:1 unstretched landscape frame delivery to MediaRecorder (paired with MP4 orientationHint).
 * - Automatic EGL fallback if ES3 recordable config is unavailable on a specific GPU driver.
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

    private val shaderParamsRef = AtomicReference(
        ColorScienceProfiles.forPhotoPreview(PhotoColorStyle.CANON_STANDARD, 1.03f)
    )

    private val vertexBuffer: FloatBuffer = ByteBuffer.allocateDirect(QUAD_COORDS.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(QUAD_COORDS)
            position(0)
        }

    fun updateColorParams(params: ShaderColorParams) {
        shaderParamsRef.set(params)
    }

    fun setCameraGeometry(sensorOrientationDegrees: Int, frontMirrored: Boolean) {
        sensorOrientationDeg = sensorOrientationDegrees
        isFrontMirrored = frontMirrored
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

    fun startRecordingToSurface(recorderSurface: Surface, width: Int, height: Int) {
        val latch = CountDownLatch(1)
        glHandler?.post {
            try {
                destroyRecorderSurfaceInternal()
                recorderWidth = width.coerceAtLeast(1)
                recorderHeight = height.coerceAtLeast(1)
                val config = eglConfig
                if (eglDisplay != EGL14.EGL_NO_DISPLAY && config != null) {
                    val attribs = intArrayOf(EGL14.EGL_NONE)
                    recorderEglSurface = EGL14.eglCreateWindowSurface(eglDisplay, config, recorderSurface, attribs, 0)
                    isRecordingActive = (recorderEglSurface != EGL14.EGL_NO_SURFACE)
                }
            } finally {
                latch.countDown()
            }
        }
        latch.await(2, TimeUnit.SECONDS)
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
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        programId = GLES30.glCreateProgram()
        GLES30.glAttachShader(programId, vs)
        GLES30.glAttachShader(programId, fs)
        GLES30.glLinkProgram(programId)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)

        uTexMatrixLoc = GLES30.glGetUniformLocation(programId, "uTexMatrix")
        uMvpMatrixLoc = GLES30.glGetUniformLocation(programId, "uMvpMatrix")
        uModeLoc = GLES30.glGetUniformLocation(programId, "uMode")
        uWarmthLoc = GLES30.glGetUniformLocation(programId, "uWarmth")
        uTintLoc = GLES30.glGetUniformLocation(programId, "uTint")
        uContrastLoc = GLES30.glGetUniformLocation(programId, "uContrast")
        uSatLoc = GLES30.glGetUniformLocation(programId, "uSaturation")
        uShadowLiftLoc = GLES30.glGetUniformLocation(programId, "uShadowLift")
        uHighlightRollLoc = GLES30.glGetUniformLocation(programId, "uHighlightRoll")
        uSharpenLoc = GLES30.glGetUniformLocation(programId, "uSharpen")
        uTexelSizeLoc = GLES30.glGetUniformLocation(programId, "uTexelSize")
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, src)
        GLES30.glCompileShader(shader)
        return shader
    }

    /**
     * Computes exact MVP transform for the Portrait viewfinder:
     * 1. Rotates landscape camera OES buffer clockwise by sensorOrientationDeg (90 rear, 270 front) -> upright!
     * 2. Applies center-crop scale so camera aspect (4:3 or 16:9) fills the 20:9 display with ZERO stretching.
     * 3. Mirrors horizontally in screen space for natural front-camera selfie preview.
     */
    private fun isTexMatrixAlreadyRotated90(): Boolean {
        // When Camera2 HAL / SurfaceTexture bakes the 90/270 deg sensor rotation into texMatrix,
        // the off-diagonal terms [1] and [4] are +/-1 while [0] and [5] are 0.
        return kotlin.math.abs(texMatrix[1]) > 0.5f && kotlin.math.abs(texMatrix[4]) > 0.5f
    }

    private fun buildPreviewMvpMatrix(outMvp: FloatArray) {
        val rot = ((sensorOrientationDeg % 360) + 360) % 360
        val rotated90or270 = (rot == 90 || rot == 270)
        val texAlreadyRotated = isTexMatrixAlreadyRotated90()

        // True upright portrait aspect of the camera image (e.g. 1080/1440 = 0.75 for 4:3)
        val uprightW = if (rotated90or270) streamBufferHeight.toFloat() else streamBufferWidth.toFloat()
        val uprightH = if (rotated90or270) streamBufferWidth.toFloat() else streamBufferHeight.toFloat()
        val imageAspect = (uprightW / uprightH).coerceAtLeast(0.1f)
        val viewAspect = (previewWidth.toFloat() / previewHeight.toFloat()).coerceAtLeast(0.1f)

        // Exact center-crop scale factors in upright screen space -> ZERO stretching!
        var scaleX = 1f
        var scaleY = 1f
        if (imageAspect > viewAspect) {
            scaleX = imageAspect / viewAspect
        } else {
            scaleY = viewAspect / imageAspect
        }

        Matrix.setIdentityM(outMvp, 0)
        if (isFrontMirrored) {
            Matrix.scaleM(outMvp, 0, -scaleX, scaleY, 1f)
        } else {
            Matrix.scaleM(outMvp, 0, scaleX, scaleY, 1f)
        }

        // Only apply manual rotation if SurfaceTexture's texMatrix did NOT already rotate the buffer!
        if (!texAlreadyRotated && rotated90or270) {
            Matrix.rotateM(outMvp, 0, -rot.toFloat(), 0f, 0f, 1f)
        }
    }

    /**
     * Computes exact MVP transform for the MediaRecorder hardware encoder surface:
     * Ensures the frame written into the landscape encoder surface (e.g. 1920x1080 / 3840x2160)
     * is un-rotated landscape matching MediaRecorder.setOrientationHint().
     */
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

        Matrix.setIdentityM(outMvp, 0)
        Matrix.scaleM(outMvp, 0, scaleX, scaleY, 1f)

        // If SurfaceTexture pre-rotated the frame to portrait, un-rotate back to landscape for the encoder
        if (isTexMatrixAlreadyRotated90()) {
            val rot = ((sensorOrientationDeg % 360) + 360) % 360
            Matrix.rotateM(outMvp, 0, rot.toFloat(), 0f, 0f, 1f)
        }
    }

    private fun renderFrame() {
        val st = cameraSurfaceTexture ?: return
        if (eglDisplay == EGL14.EGL_NO_DISPLAY || previewEglSurface == EGL14.EGL_NO_SURFACE) return

        EGL14.eglMakeCurrent(eglDisplay, previewEglSurface, previewEglSurface, eglContext)
        st.updateTexImage()
        st.getTransformMatrix(texMatrix)
        val timestampNs = st.timestamp

        // 1. On-screen Portrait Preview
        buildPreviewMvpMatrix(previewMvp)
        drawQuad(previewWidth, previewHeight, previewMvp)
        EGL14.eglSwapBuffers(eglDisplay, previewEglSurface)

        // 2. Real-time Insta360 Luna Ultra GPU-Graded Video Recording Surface
        if (isRecordingActive && recorderEglSurface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(eglDisplay, recorderEglSurface, recorderEglSurface, eglContext)
            buildRecorderMvpMatrix(recorderMvp)
            drawQuad(recorderWidth, recorderHeight, recorderMvp)
            EGLExt.eglPresentationTimeANDROID(eglDisplay, recorderEglSurface, timestampNs)
            EGL14.eglSwapBuffers(eglDisplay, recorderEglSurface)
        }
    }

    private fun drawQuad(viewportW: Int, viewportH: Int, mvpMatrix: FloatArray) {
        val params = shaderParamsRef.get()
        GLES30.glViewport(0, 0, viewportW, viewportH)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        GLES30.glUseProgram(programId)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)

        GLES30.glUniformMatrix4fv(uTexMatrixLoc, 1, false, texMatrix, 0)
        GLES30.glUniformMatrix4fv(uMvpMatrixLoc, 1, false, mvpMatrix, 0)
        GLES30.glUniform1i(uModeLoc, params.modeId)
        GLES30.glUniform1f(uWarmthLoc, params.warmth)
        GLES30.glUniform1f(uTintLoc, params.tintMagenta)
        GLES30.glUniform1f(uContrastLoc, params.contrast)
        GLES30.glUniform1f(uSatLoc, params.saturation)
        GLES30.glUniform1f(uShadowLiftLoc, params.shadowLift)
        GLES30.glUniform1f(uHighlightRollLoc, params.highlightRollOff)
        GLES30.glUniform1f(uSharpenLoc, params.sharpenAmount)
        GLES30.glUniform2f(uTexelSizeLoc, 1f / viewportW.toFloat(), 1f / viewportH.toFloat())

        vertexBuffer.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, vertexBuffer)

        vertexBuffer.position(2)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, vertexBuffer)

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
    }

    companion object {
        private const val EGL_RECORDABLE_ANDROID = 0x3142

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
out vec2 vTexCoord;
void main() {
    gl_Position = uMvpMatrix * vec4(aPos, 0.0, 1.0);
    vTexCoord = (uTexMatrix * vec4(aTexCoord, 0.0, 1.0)).xy;
}
"""

        private const val FRAGMENT_SHADER = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;

in vec2 vTexCoord;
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
    vec3 col = texture(sTexture, vTexCoord).rgb;

    if (uSharpen > 0.01) {
        vec3 n = texture(sTexture, vTexCoord + vec2(0.0, uTexelSize.y)).rgb;
        vec3 s = texture(sTexture, vTexCoord - vec2(0.0, uTexelSize.y)).rgb;
        vec3 e = texture(sTexture, vTexCoord + vec2(uTexelSize.x, 0.0)).rgb;
        vec3 w = texture(sTexture, vTexCoord - vec2(uTexelSize.x, 0.0)).rgb;
        vec3 blur = (n + s + e + w) * 0.25;
        col = clamp(col + (col - blur) * uSharpen, 0.0, 1.0);
    }

    float luma = dot(col, vec3(0.2126, 0.7152, 0.0722));
    float shadowWeight = pow(1.0 - luma, 2.2);
    col += col * (uShadowLift * shadowWeight);

    vec3 rolled = col / (vec3(1.0) + col * uHighlightRoll) * (1.0 + uHighlightRoll);
    col = mix(col, rolled, smoothstep(0.62, 1.0, luma));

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
        // INSTA360 LUNA ULTRA (LEICA SUMMICRON VIDEO COLOR SCIENCE)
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
        col += vec3(-0.006, 0.002, 0.010) * pow(1.0 - newLuma, 3.0);
        col += vec3(0.008, 0.003, -0.004) * pow(newLuma, 3.0);
    } else {
        // INSTA360 LUNA ULTRA I-LOG
        col = log(1.0 + col * 7.5) / log(8.5);
    }

    col = clamp((col - 0.5) * uContrast + 0.5, 0.0, 1.0);
    float finalLuma = dot(col, vec3(0.2126, 0.7152, 0.0722));
    col = clamp(mix(vec3(finalLuma), col, uSaturation), 0.0, 1.0);

    fragColor = vec4(col, 1.0);
}
"""
    }
}
