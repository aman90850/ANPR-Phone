package com.example.domain

import android.graphics.Bitmap
import android.graphics.RectF

/**
 * Adaptive performance tier assigned by hardware probe + live benchmark
 * and adjusted dynamically by the RuntimeGovernor.
 */
enum class DeviceTier(
    val displayName: String,
    val targetWidth: Int,
    val targetHeight: Int,
    val cameraTargetFps: Int,
    val detectionMaxFps: Int,
    val cropsPerTrack: Int,
    val ocrReadsPerVehicle: Int,
    val autoAcceptConfidence: Int,
    val thumbnailJpegQuality: Int,
    val useClaheAndDenoise: Boolean,
    val useDeskewAndDualOcr: Boolean,
    val useKalmanTracker: Boolean,
    val minUpscaleWidth: Int
) {
    LOW(
        displayName = "LOW",
        targetWidth = 640,
        targetHeight = 480,
        cameraTargetFps = 15,
        detectionMaxFps = 7,
        cropsPerTrack = 3,
        ocrReadsPerVehicle = 2,
        autoAcceptConfidence = 70,
        thumbnailJpegQuality = 60,
        useClaheAndDenoise = false,
        useDeskewAndDualOcr = false,
        useKalmanTracker = false,
        minUpscaleWidth = 280
    ),
    MID(
        displayName = "MID",
        targetWidth = 1280,
        targetHeight = 720,
        cameraTargetFps = 28,
        detectionMaxFps = 13,
        cropsPerTrack = 5,
        ocrReadsPerVehicle = 3,
        autoAcceptConfidence = 70,
        thumbnailJpegQuality = 70,
        useClaheAndDenoise = true,
        useDeskewAndDualOcr = false,
        useKalmanTracker = false,
        minUpscaleWidth = 320
    ),
    HIGH(
        displayName = "HIGH",
        targetWidth = 1920,
        targetHeight = 1080,
        cameraTargetFps = 30,
        detectionMaxFps = 24,
        cropsPerTrack = 8,
        ocrReadsPerVehicle = 5,
        autoAcceptConfidence = 80,
        thumbnailJpegQuality = 85,
        useClaheAndDenoise = true,
        useDeskewAndDualOcr = true,
        useKalmanTracker = true,
        minUpscaleWidth = 360
    );

    fun stepDown(): DeviceTier = when (this) {
        HIGH -> MID
        MID -> LOW
        LOW -> LOW
    }

    fun stepUp(): DeviceTier = when (this) {
        LOW -> MID
        MID -> HIGH
        HIGH -> HIGH
    }
}

enum class TierOverride(val label: String) {
    AUTO("Auto"),
    LOW("Low"),
    MID("Mid"),
    HIGH("High")
}

enum class PerformanceMode(val label: String, val description: String) {
    AUTO("Auto", "Adapts dynamically to frame latency, thermals & battery"),
    BATTERY_SAVER("Battery Saver", "Caps at LOW/MID, lengthens scan intervals"),
    BALANCED("Balanced", "Steady MID profile for multi-hour outdoor shifts"),
    MAX_ACCURACY("Max Accuracy", "Highest resolution, dual OCR, full preprocessing")
}

enum class ScanMode(val label: String, val description: String) {
    FAST("Fast Traffic", "Tracking + trigger zone for vehicles up to ~60 km/h"),
    STATIONARY("Stationary", "500ms interval scanning for parked / slow queues")
}

enum class TimeFormat(val label: String) {
    H24("24-Hour"),
    AMPM("12-Hour AM/PM")
}

enum class PlateCategory(val displayName: String, val shortCode: String) {
    PRIVATE("Private", "PVT"),
    COMMERCIAL("Commercial", "COM"),
    EV("EV", "EV");

    companion object {
        fun fromString(value: String): PlateCategory =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) || it.displayName.equals(value, ignoreCase = true) }
                ?: PRIVATE
    }
}

data class VehicleMapperClass(
    val code: String,
    val shortLabel: String,
    val fullName: String,
    val description: String,
    val isCustom: Boolean = false
)

object DefaultVehicleClasses {
    val ALL: List<VehicleMapperClass> = listOf(
        VehicleMapperClass(
            code = "C4",
            shortLabel = "Class 4",
            fullName = "Class 4: Car / Jeep / Van / Tata Magic (LMV)",
            description = "Light Motor Vehicle, Passenger Cars, SUVs, Vans"
        ),
        VehicleMapperClass(
            code = "C5",
            shortLabel = "Class 5",
            fullName = "Class 5: LCV / Mini Truck / Tempo",
            description = "Light Commercial Vehicle, Pickup, Tempo"
        ),
        VehicleMapperClass(
            code = "C7",
            shortLabel = "Class 7",
            fullName = "Class 7: Bus / Truck (2-Axle)",
            description = "2-Axle Bus or Standard Commercial Truck"
        ),
        VehicleMapperClass(
            code = "C10",
            shortLabel = "Class 10",
            fullName = "Class 10: 3-Axle Commercial",
            description = "3-Axle Heavy Commercial Vehicle"
        ),
        VehicleMapperClass(
            code = "C11",
            shortLabel = "Class 11",
            fullName = "Class 11: 4 to 6 Axle (MAV)",
            description = "Multi-Axle Heavy Commercial Vehicle"
        ),
        VehicleMapperClass(
            code = "C12",
            shortLabel = "Class 12",
            fullName = "Class 12: 7+ Axle / Oversized (HCM/EME)",
            description = "Oversized Heavy Construction / Earth Moving"
        )
    )
}

enum class LiveHint(val message: String, val isWarning: Boolean = true) {
    NONE("", false),
    TOO_DARK("Too dark — enabling torch", true),
    OVEREXPOSED("Too bright — tilting angle helps", true),
    BLURRY("Blurry frame — hold steady", true),
    HOLD_STEADY("Hold steady — locking plate", false),
    MOVE_CLOSER("Move closer or zoom in", true),
    VEHICLE_TOO_FAST("Vehicle too fast — no sharp frame", true),
    DEVICE_WARM("Device warm, reduced speed", true)
}

data class TrackedVehicleOverlay(
    val trackId: Int,
    val normalizedBox: RectF,
    val speedPxPerSec: Float,
    val vehicleLabel: String,
    val platePreview: String?,
    val confidence: Int,
    val inTriggerZone: Boolean
)

data class CameraLensInfo(
    val cameraId: String,
    val label: String,
    val isBackFacing: Boolean,
    val focalLengthMm: Float,
    val isPreferredMainRear: Boolean
)

data class CameraCapabilitiesReport(
    val lensLabel: String = "Initializing...",
    val hasTorch: Boolean = false,
    val minZoom: Float = 1f,
    val maxZoom: Float = 1f,
    val exposureRange: String = "Auto",
    val activeResolution: String = "1280x720"
)

data class DeviceReportData(
    val benchmarkTier: DeviceTier = DeviceTier.MID,
    val activeTier: DeviceTier = DeviceTier.MID,
    val mlBackend: String = "ML Kit On-Device (Bundled NNAPI/CPU)",
    val cameraUsed: String = "Rear Main",
    val realFps: Float = 0f,
    val avgDetectMs: Float = 0f,
    val avgOcrMs: Float = 0f,
    val droppedFrames: Int = 0,
    val cpuCores: Int = 4,
    val ramGb: Float = 4f,
    val androidVersion: String = "",
    val deviceModel: String = "",
    val cameraCaps: CameraCapabilitiesReport = CameraCapabilitiesReport(),
    val batteryLevel: Int = 100,
    val isCharging: Boolean = false,
    val isWarm: Boolean = false,
    val lastBenchmarkTimeMs: Long = 0L
)

data class AppSettings(
    val cooldownSeconds: Int = 20,
    val scanMode: ScanMode = ScanMode.FAST,
    val blurThreshold: Float = 55f,
    val confidenceThresholdOverride: Int = 0, // 0 = use active tier default (70/70/80)
    val timeFormat: TimeFormat = TimeFormat.H24,
    val beepEnabled: Boolean = true,
    val vibrateEnabled: Boolean = true,
    val autoTorchEnabled: Boolean = true,
    val autoZoomEnabled: Boolean = true,
    val performanceMode: PerformanceMode = PerformanceMode.AUTO,
    val tierOverride: TierOverride = TierOverride.AUTO,
    val preferredCameraId: String = "",
    // Auto Capture: find the plate in live frames, crop plate + vehicle, and log without tapping the shutter
    val autoCaptureEnabled: Boolean = true,
    // Skip the "Start Scanning" tap and begin auto capture as soon as the app opens
    val autoStartScanning: Boolean = true
)

data class PendingCaptureResult(
    val vehicleNumber: String,
    val confidence: Int,
    val plateCategory: PlateCategory,
    val mapperClassCode: String,
    val needsVerify: Boolean,
    val rawOcrText: String,
    val thumbnailBitmap: Bitmap?,
    val sourceLabel: String,
    val vehicleBitmap: Bitmap? = null
)
