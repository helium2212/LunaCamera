package com.lunacamera.app.hardware

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.media.MediaRecorder
import android.os.Build
import android.util.Range
import android.util.Size
import kotlin.math.abs
import kotlin.math.atan

data class ResolvedCameraTopology(
    val mainBackCameraId: String,
    val ultraWideCameraId: String?,
    val ultraWideViaLogicalZoom: Boolean,
    val ultraWideMinZoomRatio: Float,
    val frontCameraId: String?,
    val effectiveHasUltraWide: Boolean,
    val mainFullResSize: Size,
    val mainStandardLargestSize: Size,
    val mainFullResUsesMaxPixelMode: Boolean,
    val mainStandard12MpSize: Size,
    val ultraWideMaxSize: Size?,
    val frontMaxSize: Size?,
    val supports4k30: Boolean,
    val supports4k60: Boolean,
    val supports1080p60: Boolean,
    val mainSensorFocalLengthMm: Float,
    val widestPhysicalAperture: Float,
    val isoRange: Range<Int>,
    val exposureTimeRangeNs: Range<Long>,
    val minFocusDistance: Float,
    val evRange: Range<Int>,
    val evStep: Float,
    val supportsRawSensor: Boolean,
    val mainRawSensorSize: Size?,
    val supportsLowLightBoostApi35: Boolean,
    val postRawSensitivityBoostRange: Range<Int>?,
    val sensorWhiteLevel: Int,
    val sensorCfaPattern: Int,
    val depthAuxCameraId: String?
)

object CameraDeviceResolver {

    fun resolve(cameraManager: CameraManager, profile: DeviceProfile): ResolvedCameraTopology {
        val ids = runCatching { cameraManager.cameraIdList }.getOrDefault(emptyArray())
        var frontId: String? = null
        var bestUltraWideId: String? = null
        var bestUltraWideFov = 0.0

        val backCandidates = mutableListOf<Pair<String, CameraCharacteristics>>()

        for (id in ids) {
            val chars = runCatching { cameraManager.getCameraCharacteristics(id) }.getOrNull() ?: continue
            val facing = chars.get(CameraCharacteristics.LENS_FACING) ?: continue
            if (facing == CameraCharacteristics.LENS_FACING_BACK) {
                backCandidates.add(id to chars)
            } else if (facing == CameraCharacteristics.LENS_FACING_FRONT && frontId == null) {
                frontId = id
            }
        }

        val mainBackId = backCandidates.firstOrNull { it.first == "0" }?.first
            ?: backCandidates.maxByOrNull { (_, c) ->
                val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                val sizes = map?.getOutputSizes(ImageFormat.JPEG) ?: emptyArray()
                val largest = sizes.maxByOrNull { it.width.toLong() * it.height.toLong() }
                (largest?.width?.toLong() ?: 0L) * (largest?.height?.toLong() ?: 0L)
            }?.first
            ?: ids.firstOrNull()
            ?: "0"

        val mainChars = runCatching { cameraManager.getCameraCharacteristics(mainBackId) }.getOrNull()
        val mainBackFov = mainChars?.let { computeHorizontalFovDegrees(it) } ?: 78.0

        var minZoomRatio = 1.0f
        if (mainChars != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val zoomRange = mainChars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
            if (zoomRange != null) {
                minZoomRatio = zoomRange.lower
            }
        }

        val supportsLogicalUltraWide = profile.hasUltraWideCamera && minZoomRatio <= 0.8f

        if (profile.hasUltraWideCamera) {
            for ((id, chars) in backCandidates) {
                if (id == mainBackId) continue
                if (profile.skipAuxMonochromeDepthCameras && isDepthOrAuxTinySensor(chars)) continue
                val fov = computeHorizontalFovDegrees(chars) ?: continue
                if (fov > 96.0 && fov > mainBackFov + 15.0 && fov > bestUltraWideFov) {
                    bestUltraWideFov = fov
                    bestUltraWideId = id
                }
            }
        }

        val effectiveHasUltraWide = if (!profile.hasUltraWideCamera) {
            false
        } else {
            bestUltraWideId != null || supportsLogicalUltraWide
        }

        val fullResInfo = mainChars?.let { findMaxUncroppedJpegSize(it) }
            ?: Triple(Size(4000, 3000), Size(4000, 3000), false)
        val standard12MpSize = mainChars?.let { findNearest12MpJpegSize(it) } ?: Size(4000, 3000)
        val uwSize = bestUltraWideId?.let { id ->
            runCatching {
                findMaxUncroppedJpegSize(cameraManager.getCameraCharacteristics(id)).second
            }.getOrNull()
        } ?: if (supportsLogicalUltraWide) standard12MpSize else null

        val frontSize = frontId?.let { id ->
            runCatching {
                findMaxUncroppedJpegSize(cameraManager.getCameraCharacteristics(id)).second
            }.getOrNull()
        }

        val (supports4k30, supports4k60, supports1080p60) = if (mainChars != null) {
            probeVideoCapabilities(mainChars, profile)
        } else {
            Triple(true, profile.supports4k60Hardware, profile.supports1080p60Hardware)
        }

        val isoRange = mainChars?.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            ?: Range(50, 3200)
        val expRange = mainChars?.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            ?: Range(100_000L, 4_000_000_000L)
        val minFocus = mainChars?.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 10f
        val evRange = mainChars?.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE) ?: Range(-12, 12)
        val evStep = mainChars?.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0.25f
        // Detect 2MP auxiliary Depth Sensor (e.g. GalaxyCore GC02M1 on iQOO Z10x) if exposed by HAL
        val depthAuxId = backCandidates.firstOrNull { (id, c) ->
            if (id == mainBackId || id == bestUltraWideId) return@firstOrNull false
            val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val sizes = map?.getOutputSizes(ImageFormat.JPEG) ?: emptyArray()
            val maxMp = (sizes.maxOfOrNull { it.width.toLong() * it.height.toLong() } ?: 0L)
            maxMp in 1_000_000L..3_200_000L
        }?.first

        val focalLen = mainChars?.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 4.8f
        val widestAperture = mainChars?.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.minOrNull() ?: 1.8f

        // Deepest Hardware Probing (v15.0): RAW_SENSOR, Low-Light Boost API 35, Post-RAW Sensitivity Boost
        val mainCaps = mainChars?.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
        val hasRawCap = mainCaps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW)
        val mainMap = mainChars?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val rawSizes = if (hasRawCap) mainMap?.getOutputSizes(ImageFormat.RAW_SENSOR) ?: emptyArray() else emptyArray()
        val bestRawSize = rawSizes.maxByOrNull { it.width.toLong() * it.height.toLong() }
        val supportsRaw = hasRawCap && bestRawSize != null

        val aeModes = mainChars?.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES) ?: IntArray(0)
        val supportsLowLightBoost = if (Build.VERSION.SDK_INT >= 35) {
            aeModes.contains(CameraMetadata.CONTROL_AE_MODE_ON_LOW_LIGHT_BOOST_BRIGHTNESS_PRIORITY)
        } else {
            false
        }

        val postRawBoostRange = mainChars?.get(CameraCharacteristics.CONTROL_POST_RAW_SENSITIVITY_BOOST_RANGE)
        val whiteLevel = mainChars?.get(CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL) ?: 1023
        val cfaPattern = mainChars?.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT)
            ?: CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB

        return ResolvedCameraTopology(
            mainBackCameraId = mainBackId,
            ultraWideCameraId = if (effectiveHasUltraWide) bestUltraWideId else null,
            ultraWideViaLogicalZoom = effectiveHasUltraWide && bestUltraWideId == null && supportsLogicalUltraWide,
            ultraWideMinZoomRatio = if (effectiveHasUltraWide) minZoomRatio.coerceAtMost(profile.ultraWideZoomRatio) else 1.0f,
            frontCameraId = frontId,
            effectiveHasUltraWide = effectiveHasUltraWide,
            mainFullResSize = fullResInfo.first,
            mainStandardLargestSize = fullResInfo.second,
            mainFullResUsesMaxPixelMode = fullResInfo.third,
            mainStandard12MpSize = standard12MpSize,
            ultraWideMaxSize = uwSize,
            frontMaxSize = frontSize,
            supports4k30 = supports4k30,
            supports4k60 = supports4k60,
            supports1080p60 = supports1080p60,
            mainSensorFocalLengthMm = focalLen,
            widestPhysicalAperture = widestAperture,
            isoRange = isoRange,
            exposureTimeRangeNs = expRange,
            minFocusDistance = minFocus,
            evRange = evRange,
            evStep = evStep,
            supportsRawSensor = supportsRaw,
            mainRawSensorSize = bestRawSize,
            supportsLowLightBoostApi35 = supportsLowLightBoost,
            postRawSensitivityBoostRange = postRawBoostRange,
            sensorWhiteLevel = whiteLevel,
            sensorCfaPattern = cfaPattern,
            depthAuxCameraId = depthAuxId
        )
    }

    private fun isDepthOrAuxTinySensor(chars: CameraCharacteristics): Boolean {
        val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
        if (caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_DEPTH_OUTPUT) &&
            !caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE)
        ) {
            return true
        }
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return true
        val sizes = map.getOutputSizes(ImageFormat.JPEG) ?: emptyArray()
        val largest = sizes.maxByOrNull { it.width.toLong() * it.height.toLong() } ?: return true
        val megapixels = (largest.width.toLong() * largest.height.toLong()) / 1_000_000.0
        return megapixels < 5.0
    }

    private fun computeHorizontalFovDegrees(chars: CameraCharacteristics): Double? {
        val sensorSize = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return null
        val focalLengths = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS) ?: return null
        val focal = focalLengths.firstOrNull() ?: return null
        if (focal <= 0f || sensorSize.width <= 0f) return null
        return Math.toDegrees(2.0 * atan((sensorSize.width / (2.0 * focal)).toDouble()))
    }

    /**
     * Returns Triple(bestMaxUncroppedSize, standardLargestUncroppedSize, usesApi31MaxPixelMode)
     */
    fun findMaxUncroppedJpegSize(chars: CameraCharacteristics): Triple<Size, Size, Boolean> {
        val stdMap = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val stdSizes = stdMap?.getOutputSizes(ImageFormat.JPEG) ?: emptyArray()
        val stdLargest = stdSizes.maxByOrNull { it.width.toLong() * it.height.toLong() }
            ?: Size(4000, 3000)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val maxMap = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)
            val maxSizes = maxMap?.getOutputSizes(ImageFormat.JPEG) ?: emptyArray()
            val maxResLargest = maxSizes.maxByOrNull { it.width.toLong() * it.height.toLong() }
            if (maxResLargest != null &&
                maxResLargest.width.toLong() * maxResLargest.height.toLong() >
                stdLargest.width.toLong() * stdLargest.height.toLong()
            ) {
                return Triple(maxResLargest, stdLargest, true)
            }
        }
        return Triple(stdLargest, stdLargest, false)
    }

    fun findNearest12MpJpegSize(chars: CameraCharacteristics): Size {
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val sizes = map?.getOutputSizes(ImageFormat.JPEG) ?: emptyArray()
        if (sizes.isEmpty()) return Size(4000, 3000)

        val fourThreeSizes = sizes.filter {
            val ratio = it.width.toFloat() / it.height.toFloat()
            abs(ratio - (4f / 3f)) < 0.08f
        }
        val pool = if (fourThreeSizes.isNotEmpty()) fourThreeSizes else sizes.toList()
        val targetPixels = 12_000_000L
        return pool.minByOrNull { abs(it.width.toLong() * it.height.toLong() - targetPixels) }
            ?: Size(4000, 3000)
    }

    private fun probeVideoCapabilities(
        chars: CameraCharacteristics,
        profile: DeviceProfile
    ): Triple<Boolean, Boolean, Boolean> {
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?: return Triple(true, profile.supports4k60Hardware, profile.supports1080p60Hardware)

        val videoSizes = map.getOutputSizes(MediaRecorder::class.java) ?: emptyArray()
        val has4k = videoSizes.any { it.width >= 3840 && it.height >= 2160 }
        val has1080p = videoSizes.any { it.width >= 1920 && it.height >= 1080 }

        var hw4k60 = false
        var hw1080p60 = false

        val fpsRanges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: emptyArray()
        val has60FpsAe = fpsRanges.any { it.upper >= 60 }

        if (has4k && has60FpsAe) {
            val uhd = videoSizes.firstOrNull { it.width == 3840 && it.height == 2160 }
            if (uhd != null) {
                val minDurationNs = runCatching {
                    map.getOutputMinFrameDuration(MediaRecorder::class.java, uhd)
                }.getOrDefault(0L)
                hw4k60 = (minDurationNs in 1L..18_000_000L) || profile.supports4k60Hardware
            }
        }

        if (has1080p && has60FpsAe) {
            val fhd = videoSizes.firstOrNull { it.width == 1920 && it.height == 1080 }
            if (fhd != null) {
                val minDurationNs = runCatching {
                    map.getOutputMinFrameDuration(MediaRecorder::class.java, fhd)
                }.getOrDefault(0L)
                hw1080p60 = (minDurationNs in 1L..18_000_000L) || profile.supports1080p60Hardware
            }
        }

        val final4k60 = if (profile.tier == SupportedHardwareTier.VIVO_IQOO_Z10X_CN) {
            hw4k60 && profile.supports4k60Hardware
        } else {
            hw4k60
        }

        return Triple(has4k, final4k60, hw1080p60)
    }
}
