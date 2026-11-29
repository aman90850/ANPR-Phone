package com.example.system

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import com.example.domain.CameraCapabilitiesReport
import com.example.domain.CameraLensInfo
import kotlin.math.abs

/**
 * Multi-camera enumeration & capability helper for Android phones.
 * Explicitly selects the MAIN rear camera (avoiding ultra-wide, telephoto, macro, depth lenses)
 * and cycles cleanly across rear cameras with front camera as the last option.
 */
object CameraCapabilitiesHelper {

    @OptIn(ExperimentalCamera2Interop::class)
    fun enumerateLenses(
        context: Context,
        provider: ProcessCameraProvider
    ): List<CameraLensInfo> {
        val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        val rawInfos = mutableListOf<CameraLensInfo>()
        val seenIds = HashSet<String>()

        for (info in provider.availableCameraInfos) {
            val c2Info = runCatching { Camera2CameraInfo.from(info) }.getOrNull() ?: continue
            val camId = c2Info.cameraId
            if (!seenIds.add(camId)) continue

            val facing = c2Info.getCameraCharacteristic(CameraCharacteristics.LENS_FACING)
            val isBack = facing == CameraCharacteristics.LENS_FACING_BACK
            val focalLengths = c2Info.getCameraCharacteristic(
                CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS
            )
            val focal = focalLengths?.firstOrNull() ?: if (isBack) 4.5f else 3.2f

            // Skip pure depth/monochrome sensors if exposed
            val capabilities = runCatching {
                cameraManager?.getCameraCharacteristics(camId)
                    ?.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            }.getOrNull()
            val isDepthOnly = capabilities != null &&
                capabilities.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_DEPTH_OUTPUT) &&
                !capabilities.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE)
            if (isDepthOnly) continue

            val roleLabel = when {
                !isBack -> "Front Camera (ID $camId)"
                focal < 2.6f -> "Rear Ultra-Wide (ID $camId)"
                focal > 7.2f -> "Rear Telephoto (ID $camId)"
                else -> "Rear Main (ID $camId)"
            }

            rawInfos.add(
                CameraLensInfo(
                    cameraId = camId,
                    label = roleLabel,
                    isBackFacing = isBack,
                    focalLengthMm = focal,
                    isPreferredMainRear = false
                )
            )
        }

        if (rawInfos.isEmpty()) return emptyList()

        // Pick preferred MAIN rear camera: back-facing with focal length closest to standard ~4.5mm
        // and preferring camera "0" when multiple standard rear lenses match.
        val backCameras = rawInfos.filter { it.isBackFacing }
        val preferredBack = backCameras.minByOrNull { lens ->
            val focalDist = abs(lens.focalLengthMm - 4.6f)
            val ultraPenalty = if (lens.focalLengthMm < 2.6f || lens.focalLengthMm > 7.2f) 10f else 0f
            val idZeroBonus = if (lens.cameraId == "0") -0.35f else 0f
            focalDist + ultraPenalty + idZeroBonus
        }

        val orderedBack = backCameras
            .sortedWith(
                compareByDescending<CameraLensInfo> { it.cameraId == preferredBack?.cameraId }
                    .thenBy { abs(it.focalLengthMm - 4.6f) }
            )
            .map { lens ->
                val isMain = lens.cameraId == preferredBack?.cameraId
                lens.copy(
                    isPreferredMainRear = isMain,
                    label = if (isMain) "Rear Main (ID ${lens.cameraId})" else lens.label
                )
            }

        val orderedFront = rawInfos.filter { !it.isBackFacing }
        return orderedBack + orderedFront
    }

    @OptIn(ExperimentalCamera2Interop::class)
    fun selectorForCameraId(cameraId: String?): CameraSelector {
        if (cameraId.isNullOrBlank()) return CameraSelector.DEFAULT_BACK_CAMERA
        return CameraSelector.Builder()
            .addCameraFilter { infos: List<CameraInfo> ->
                val matched = infos.filter { info ->
                    runCatching { Camera2CameraInfo.from(info).cameraId == cameraId }
                        .getOrDefault(false)
                }
                matched.ifEmpty { infos.take(1) }
            }
            .build()
    }

    fun inspectCapabilities(
        camera: Camera,
        lensLabel: String,
        activeResolution: String
    ): CameraCapabilitiesReport {
        val info = camera.cameraInfo
        val hasTorch = runCatching { info.hasFlashUnit() }.getOrDefault(false)
        val zoomState = runCatching { info.zoomState.value }.getOrNull()
        val minZoom = zoomState?.minZoomRatio ?: 1f
        val maxZoom = zoomState?.maxZoomRatio ?: 1f
        val expState = runCatching { info.exposureState }.getOrNull()
        val expRangeText = if (expState != null && expState.isExposureCompensationSupported) {
            val r = expState.exposureCompensationRange
            "${r.lower}..+${r.upper} EV"
        } else {
            "Auto"
        }
        return CameraCapabilitiesReport(
            lensLabel = lensLabel,
            hasTorch = hasTorch,
            minZoom = minZoom,
            maxZoom = maxZoom,
            exposureRange = expRangeText,
            activeResolution = activeResolution
        )
    }

    /**
     * Applies mild negative exposure compensation (-1 to -2 steps) where supported
     * to avoid highlight blow-out on reflective white/yellow Indian license plates.
     */
    fun applyAntiGlareExposure(camera: Camera) {
        runCatching {
            val expState = camera.cameraInfo.exposureState
            if (expState.isExposureCompensationSupported) {
                val range = expState.exposureCompensationRange
                val targetIndex = (-1).coerceIn(range.lower, range.upper)
                camera.cameraControl.setExposureCompensationIndex(targetIndex)
            }
        }
    }
}
