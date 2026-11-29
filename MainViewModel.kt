package com.example.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.anpr.AnprPipelineEngine
import com.example.anpr.AutoLoggedVehicleEvent
import com.example.anpr.DeviceBenchmark
import com.example.anpr.IndianPlateParser
import com.example.anpr.LiveFrameFeedback
import com.example.anpr.RuntimeGovernor
import com.example.data.SettingsRepository
import com.example.data.StoredBenchmarkProfile
import com.example.data.VehicleLogEntity
import com.example.data.VehicleMapperDatabase
import com.example.data.VehicleRepository
import com.example.domain.AppSettings
import com.example.domain.CameraCapabilitiesReport
import com.example.domain.CameraLensInfo
import com.example.domain.DefaultVehicleClasses
import com.example.domain.DeviceReportData
import com.example.domain.DeviceTier
import com.example.domain.LiveHint
import com.example.domain.PendingCaptureResult
import com.example.domain.PlateCategory
import com.example.domain.TrackedVehicleOverlay
import com.example.domain.VehicleMapperClass
import com.example.system.ExcelExporter
import com.example.system.FeedbackManager
import com.example.system.ImagesZipExporter
import com.example.system.ReportFileSaver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import java.util.Locale

/** Filters used by the Reports portal (search + class + plate type + date). */
data class PortalFilter(
    val query: String = "",
    val classCode: String? = null,
    val category: PlateCategory? = null,
    val date: String? = null,
    val verifyOnly: Boolean = false
) {
    val isActive: Boolean
        get() = query.isNotBlank() || classCode != null || category != null || date != null || verifyOnly
}

/** Applies the Reports portal search + filters (shared by the ViewModel and the portal UI). */
fun filterPortalLogs(logs: List<VehicleLogEntity>, f: PortalFilter): List<VehicleLogEntity> {
    val q = f.query.trim().uppercase(Locale.US).replace(" ", "")
    return logs.filter { log ->
        (f.classCode == null || log.mapperClassCode == f.classCode) &&
            (f.category == null || log.plateCategoryEnum() == f.category) &&
            (f.date == null || log.date == f.date) &&
            (!f.verifyOnly || log.needsVerify) &&
            (q.isEmpty() ||
                log.vehicleNumber.uppercase(Locale.US).replace(" ", "").contains(q) ||
                log.mapperClassCode.uppercase(Locale.US).contains(q) ||
                log.mapperClassName.uppercase(Locale.US).replace(" ", "").contains(q))
    }
}

enum class ExportKind { EXCEL, IMAGES_ZIP }

data class AnprUiState(
    val showStartSplash: Boolean = true,
    val isScanningPaused: Boolean = false,
    val isBenchmarking: Boolean = false,
    val isProcessingStill: Boolean = false,
    val cameraPermissionGranted: Boolean = false,
    val cameraError: String? = null,
    val availableLenses: List<CameraLensInfo> = emptyList(),
    val selectedCameraId: String? = null,
    val torchEnabled: Boolean = false,
    val zoomRatio: Float = 1f,
    val cameraCapabilities: CameraCapabilitiesReport = CameraCapabilitiesReport(),
    val overlays: List<TrackedVehicleOverlay> = emptyList(),
    val liveHint: LiveHint = LiveHint.NONE,
    val confidenceLevel: Int = 0, // 0 = red/idle, 1 = amber/tracking, 2 = green/locked
    val activeClassCode: String = "C4",
    val lastAutoLoggedId: Long? = null,
    val lastAutoLoggedTimestampMs: Long = 0L,
    val searchQuery: String = "",
    val verifyOnlyFilter: Boolean = false,
    val showManualEntryModal: Boolean = false,
    val editingLog: VehicleLogEntity? = null,
    val pendingCapture: PendingCaptureResult? = null,
    val showSettingsModal: Boolean = false,
    val showClearConfirmDialog: Boolean = false,
    val deviceReport: DeviceReportData = DeviceReportData(),
    val toastMessage: String? = null,
    val showReportsPortal: Boolean = false,
    val portalFilter: PortalFilter = PortalFilter(),
    val portalDetailLog: VehicleLogEntity? = null,
    val exportInProgress: ExportKind? = null,
    val pendingPlate: String? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val db = VehicleMapperDatabase.getInstance(appContext)
    private val settingsRepository = SettingsRepository(appContext)
    private val vehicleRepository = VehicleRepository(
        context = appContext,
        logDao = db.vehicleLogDao(),
        classDao = db.vehicleClassDao(),
        settingsRepository = settingsRepository
    )
    private val feedbackManager = FeedbackManager(appContext)
    private val governor = RuntimeGovernor(appContext)

    private val _uiState = MutableStateFlow(AnprUiState())
    val uiState: StateFlow<AnprUiState> = _uiState.asStateFlow()

    val settings: StateFlow<AppSettings> = settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    val allLogs: StateFlow<List<VehicleLogEntity>> = vehicleRepository.allLogs
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val allClasses: StateFlow<List<VehicleMapperClass>> = vehicleRepository.allClasses
        .stateIn(viewModelScope, SharingStarted.Eagerly, DefaultVehicleClasses.ALL)

    val filteredLogs: StateFlow<List<VehicleLogEntity>> = combine(
        allLogs,
        _uiState
    ) { logs, state ->
        val q = state.searchQuery.trim().uppercase(Locale.US)
        logs.filter { log ->
            val matchVerify = !state.verifyOnlyFilter || log.needsVerify
            val matchQuery = q.isEmpty() ||
                log.vehicleNumber.uppercase(Locale.US).contains(q) ||
                log.mapperClassCode.uppercase(Locale.US).contains(q) ||
                log.mapperClassName.uppercase(Locale.US).contains(q)
            matchVerify && matchQuery
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val classCounts: StateFlow<Map<String, Int>> = allLogs
        .combine(allClasses) { logs, classes ->
            val counts = LinkedHashMap<String, Int>()
            classes.forEach { counts[it.code] = 0 }
            logs.forEach { log ->
                counts[log.mapperClassCode] = (counts[log.mapperClassCode] ?: 0) + 1
            }
            counts
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** Logs shown (and exported) by the Reports portal, after its search + filters. */
    val portalLogs: StateFlow<List<VehicleLogEntity>> = combine(allLogs, _uiState) { logs, state ->
        filterPortalLogs(logs, state.portalFilter)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    @Volatile
    private var lastAutoZoomMs = 0L

    private val pipelineEngine = AnprPipelineEngine(
        governor = governor,
        onAutoVehicleLogged = { event -> handleAutoLoggedVehicle(event) },
        onFrameFeedback = { feedback -> handleLiveFrameFeedback(feedback) }
    )

    init {
        viewModelScope.launch {
            vehicleRepository.ensureDefaultClassesSeeded()
            val restoredCount = vehicleRepository.getExistingLogCount()
            if (restoredCount > 0) {
                showToast("Session restored ($restoredCount entries)")
            }

            // Restore preferred camera ID if saved
            val initialSettings = settingsRepository.settingsFlow.first()
            if (initialSettings.preferredCameraId.isNotBlank()) {
                _uiState.update { it.copy(selectedCameraId = initialSettings.preferredCameraId) }
            }

            // Load persisted benchmark profile or run first-launch ~2s hardware benchmark
            val stored = settingsRepository.getStoredBenchmark()
            if (stored != null) {
                val hw = DeviceBenchmark.probeHardware(appContext)
                governor.configureBaseline(stored.tier)
                _uiState.update { state ->
                    state.copy(
                        deviceReport = state.deviceReport.copy(
                            benchmarkTier = stored.tier,
                            activeTier = stored.tier,
                            avgDetectMs = stored.avgDetectMs,
                            avgOcrMs = stored.avgOcrMs,
                            cpuCores = hw.cpuCores,
                            ramGb = hw.ramGb,
                            androidVersion = hw.androidVersion,
                            deviceModel = hw.deviceModel,
                            lastBenchmarkTimeMs = stored.timestampMs
                        )
                    )
                }
            } else {
                runDeviceBenchmark(showCompletionToast = false)
            }
        }
    }

    fun dismissStartSplash() {
        _uiState.update { it.copy(showStartSplash = false) }
    }

    fun onCameraPermissionChanged(granted: Boolean) {
        _uiState.update { it.copy(cameraPermissionGranted = granted) }
    }

    fun onCameraError(message: String?) {
        _uiState.update { it.copy(cameraError = message) }
    }

    fun onLensesEnumerated(lenses: List<CameraLensInfo>) {
        if (lenses.isEmpty()) return
        _uiState.update { state ->
            val savedId = state.selectedCameraId
            val chosen = lenses.firstOrNull { it.cameraId == savedId }
                ?: lenses.firstOrNull { it.isPreferredMainRear }
                ?: lenses.first()
            state.copy(
                availableLenses = lenses,
                selectedCameraId = chosen.cameraId,
                deviceReport = state.deviceReport.copy(cameraUsed = chosen.label)
            )
        }
    }

    fun onCameraCapabilitiesUpdated(caps: CameraCapabilitiesReport) {
        _uiState.update { state ->
            state.copy(
                cameraCapabilities = caps,
                zoomRatio = state.zoomRatio.coerceIn(caps.minZoom, caps.maxZoom.coerceAtLeast(caps.minZoom)),
                torchEnabled = if (caps.hasTorch) state.torchEnabled else false,
                deviceReport = state.deviceReport.copy(
                    cameraUsed = caps.lensLabel,
                    cameraCaps = caps
                )
            )
        }
    }

    fun cycleCameraLens() {
        val lenses = _uiState.value.availableLenses
        if (lenses.size <= 1) {
            showToast("Only one camera detected")
            return
        }
        val currentIdx = lenses.indexOfFirst { it.cameraId == _uiState.value.selectedCameraId }
        val nextLens = lenses[(currentIdx + 1) % lenses.size]
        _uiState.update {
            it.copy(
                selectedCameraId = nextLens.cameraId,
                torchEnabled = false,
                zoomRatio = 1f,
                deviceReport = it.deviceReport.copy(cameraUsed = nextLens.label)
            )
        }
        viewModelScope.launch {
            settingsRepository.savePreferredCameraId(nextLens.cameraId)
        }
        showToast("Switched to ${nextLens.label}")
    }

    fun toggleTorch() {
        if (!_uiState.value.cameraCapabilities.hasTorch) return
        _uiState.update { it.copy(torchEnabled = !it.torchEnabled) }
    }

    fun setZoomRatio(ratio: Float) {
        val caps = _uiState.value.cameraCapabilities
        val clamped = ratio.coerceIn(caps.minZoom, caps.maxZoom.coerceAtLeast(caps.minZoom))
        _uiState.update { it.copy(zoomRatio = clamped) }
    }

    fun togglePauseScanning() {
        val nowPaused = !_uiState.value.isScanningPaused
        // Side effects stay outside update{} (its lambda can be retried under contention)
        if (!nowPaused) pipelineEngine.resetSessionState()
        _uiState.update { state ->
            state.copy(
                isScanningPaused = nowPaused,
                overlays = if (nowPaused) emptyList() else state.overlays,
                liveHint = if (nowPaused) LiveHint.NONE else state.liveHint,
                pendingPlate = null
            )
        }
    }

    fun toggleAutoCapture() {
        val enable = !settings.value.autoCaptureEnabled
        updateSettings { it.copy(autoCaptureEnabled = enable) }
        if (!enable) pipelineEngine.resetSessionState()
        showToast(if (enable) "Auto Capture ON — plates are logged automatically" else "Auto Capture OFF — use the shutter button")
    }

    fun onAppPausedToBackground() {
        pipelineEngine.resetSessionState()
    }

    /**
     * Called directly from CameraX ImageAnalysis background executor.
     */
    fun onCameraFrameAvailable(bitmap: Bitmap) {
        val state = _uiState.value
        if (state.isScanningPaused || state.showSettingsModal || state.showManualEntryModal ||
            state.isProcessingStill || state.showStartSplash || state.showReportsPortal ||
            state.showClearConfirmDialog
        ) {
            bitmap.recycle()
            return
        }
        val govSnap = governor.currentSnapshot()
        pipelineEngine.submitLiveFrame(
            frameBitmap = bitmap,
            settings = settings.value,
            tier = govSnap.activeTier,
            availableClasses = allClasses.value,
            intervalMultiplier = govSnap.intervalMultiplier
        )
    }

    private fun handleLiveFrameFeedback(feedback: LiveFrameFeedback) {
        val govSnap = governor.currentSnapshot()
        val effectiveHint = when {
            feedback.hint != LiveHint.NONE -> feedback.hint
            govSnap.isWarm -> LiveHint.DEVICE_WARM
            else -> LiveHint.NONE
        }

        _uiState.update { state ->
            var nextTorch = state.torchEnabled
            if (feedback.autoTorchRequested && state.cameraCapabilities.hasTorch && !state.torchEnabled) {
                nextTorch = true
            }
            var nextZoom = state.zoomRatio
            val nowMs = System.currentTimeMillis()
            // Rate-limited auto-zoom (old code multiplied zoom on every frame and ran away to 2.5x)
            if (feedback.autoZoomFactorSuggestion != null &&
                state.cameraCapabilities.maxZoom > 1.2f &&
                settings.value.autoZoomEnabled &&
                nowMs - lastAutoZoomMs >= 1_500L &&
                state.zoomRatio < 2.0f
            ) {
                lastAutoZoomMs = nowMs
                nextZoom = (state.zoomRatio * feedback.autoZoomFactorSuggestion)
                    .coerceAtMost(minOf(2.0f, state.cameraCapabilities.maxZoom))
            }

            state.copy(
                overlays = feedback.overlays,
                liveHint = effectiveHint,
                confidenceLevel = feedback.confidenceLevel,
                torchEnabled = nextTorch,
                zoomRatio = nextZoom,
                pendingPlate = feedback.pendingPlate,
                deviceReport = state.deviceReport.copy(
                    activeTier = govSnap.activeTier,
                    realFps = (govSnap.realFps * 10f).toInt() / 10f,
                    avgDetectMs = (govSnap.rollingAvgLatencyMs * 10f).toInt() / 10f,
                    avgOcrMs = if (feedback.lastOcrMs > 0f) feedback.lastOcrMs else state.deviceReport.avgOcrMs,
                    droppedFrames = govSnap.droppedFrames,
                    batteryLevel = govSnap.batteryLevel,
                    isCharging = govSnap.isCharging,
                    isWarm = govSnap.isWarm
                )
            )
        }
    }

    private fun handleAutoLoggedVehicle(event: AutoLoggedVehicleEvent) {
        viewModelScope.launch {
            val classes = allClasses.value
            val chosenClass = classes.firstOrNull { it.code == event.mapperClassCode }
                ?: classes.firstOrNull { it.code == _uiState.value.activeClassCode }
                ?: DefaultVehicleClasses.ALL.first()
            val tier = _uiState.value.deviceReport.activeTier

            val saved: VehicleLogEntity? = try {
                vehicleRepository.addVehicleLog(
                    vehicleNumber = event.vehicleNumber,
                    mapperClass = chosenClass,
                    plateCategory = event.plateCategory,
                    confidence = event.confidence,
                    needsVerify = event.needsVerify,
                    thumbnailBitmap = event.thumbnailBitmap,
                    jpegQuality = tier.thumbnailJpegQuality,
                    vehicleBitmap = event.vehicleBitmap
                )
            } catch (_: Exception) {
                null
            } finally {
                event.thumbnailBitmap?.let { if (!it.isRecycled) it.recycle() }
                event.vehicleBitmap?.let { if (!it.isRecycled) it.recycle() }
            }
            if (saved == null) {
                showToast("Could not save ${event.vehicleNumber}")
                return@launch
            }

            val curSettings = settings.value
            feedbackManager.notifyVehicleLogged(
                needsVerify = saved.needsVerify,
                beepEnabled = curSettings.beepEnabled,
                vibrateEnabled = curSettings.vibrateEnabled
            )

            _uiState.update {
                it.copy(
                    activeClassCode = chosenClass.code,
                    lastAutoLoggedId = saved.id,
                    lastAutoLoggedTimestampMs = System.currentTimeMillis(),
                    toastMessage = if (saved.needsVerify) {
                        "Verify: ${saved.vehicleNumber} (${saved.confidence}%) • ${chosenClass.code} • ${saved.plateCategoryEnum().displayName}"
                    } else {
                        "Logged #${saved.srNo}: ${saved.vehicleNumber} • ${chosenClass.code} • ${saved.plateCategoryEnum().displayName}"
                    }
                )
            }
        }
    }

    /**
     * 1-Tap Class Pill override: sets active class AND retroactively updates
     * the most recent auto-logged entry if logged within the last 10 seconds.
     */
    fun onSelectClassPill(classCode: String) {
        val targetClass = allClasses.value.firstOrNull { it.code == classCode } ?: return
        val state = _uiState.value
        _uiState.update { it.copy(activeClassCode = classCode) }

        val recentId = state.lastAutoLoggedId
        val recentAgeMs = System.currentTimeMillis() - state.lastAutoLoggedTimestampMs
        if (recentId != null && recentAgeMs <= 10_000L) {
            val existing = allLogs.value.firstOrNull { it.id == recentId }
            if (existing != null && existing.mapperClassCode != classCode) {
                viewModelScope.launch {
                    vehicleRepository.updateVehicleLog(
                        existing.copy(
                            mapperClassCode = targetClass.code,
                            mapperClassName = targetClass.fullName
                        )
                    )
                    showToast("#${existing.srNo} updated → ${targetClass.shortLabel}")
                }
            }
        }
    }

    /**
     * Processes a Manual Capture (either sharp ImageCapture bitmap or 5-frame burst fallback)
     * and opens the pre-filled confirmation modal.
     */
    fun processManualCapture(fullResBitmap: Bitmap?) {
        if (_uiState.value.isProcessingStill) {
            fullResBitmap?.recycle()
            return
        }
        _uiState.update { it.copy(isProcessingStill = true) }
        viewModelScope.launch {
            try {
                val result = pipelineEngine.processStillOrBurst(
                    externalBitmap = fullResBitmap,
                    availableClasses = allClasses.value,
                    sourceLabel = if (fullResBitmap != null) "Manual Capture (Full-Res)" else "Manual Capture (5-Frame Burst)"
                )
                fullResBitmap?.let { if (!it.isRecycled) it.recycle() }
                _uiState.update {
                    it.copy(
                        isProcessingStill = false,
                        pendingCapture = result,
                        editingLog = null,
                        showManualEntryModal = true
                    )
                }
            } catch (_: Exception) {
                fullResBitmap?.let { if (!it.isRecycled) it.recycle() }
                _uiState.update {
                    it.copy(
                        isProcessingStill = false,
                        toastMessage = "Capture failed — try Manual Entry"
                    )
                }
            }
        }
    }

    /**
     * Processes a user-selected gallery photo via Android Photo Picker through the same ANPR pipeline.
     */
    fun processUploadedPhotoUri(uri: Uri) {
        if (_uiState.value.isProcessingStill) return
        _uiState.update { it.copy(isProcessingStill = true) }
        viewModelScope.launch {
            try {
                val decoded = withContext(Dispatchers.IO) { decodeSampledBitmap(uri, maxDimension = 1600) }
                if (decoded == null) {
                    _uiState.update {
                        it.copy(isProcessingStill = false, toastMessage = "Could not read selected image")
                    }
                    return@launch
                }
                val result = pipelineEngine.processStillOrBurst(
                    externalBitmap = decoded,
                    availableClasses = allClasses.value,
                    sourceLabel = "Photo Upload ANPR"
                )
                if (!decoded.isRecycled) decoded.recycle()
                _uiState.update {
                    it.copy(
                        isProcessingStill = false,
                        pendingCapture = result,
                        editingLog = null,
                        showManualEntryModal = true
                    )
                }
            } catch (_: Exception) {
                _uiState.update {
                    it.copy(isProcessingStill = false, toastMessage = "Photo processing failed")
                }
            }
        }
    }

    private fun decodeSampledBitmap(uri: Uri, maxDimension: Int): Bitmap? {
        val resolver = appContext.contentResolver
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, boundsOpts) }
        val maxSide = maxOf(boundsOpts.outWidth, boundsOpts.outHeight)
        var sampleSize = 1
        while (maxSide / sampleSize > maxDimension) sampleSize *= 2

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
    }

    // --- Search, Filter, Manual Entry & Log Editing ---

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query.take(24)) }
    }

    fun toggleVerifyOnlyFilter() {
        _uiState.update { it.copy(verifyOnlyFilter = !it.verifyOnlyFilter) }
    }

    fun openManualEntryModal() {
        _uiState.update {
            it.copy(
                showManualEntryModal = true,
                editingLog = null,
                pendingCapture = null
            )
        }
    }

    fun openEditLogModal(log: VehicleLogEntity) {
        _uiState.update {
            it.copy(
                showManualEntryModal = true,
                editingLog = log,
                pendingCapture = null
            )
        }
    }

    fun dismissManualEntryModal() {
        // Do NOT recycle the pending bitmaps here: the dialog may still draw them for one more frame
        // ("Canvas: trying to use a recycled bitmap" crash). The GC frees them once unreferenced.
        _uiState.update {
            it.copy(
                showManualEntryModal = false,
                editingLog = null,
                pendingCapture = null
            )
        }
    }

    fun saveManualOrEditedEntry(
        rawPlate: String,
        mapperClassCode: String,
        plateCategory: PlateCategory,
        markVerified: Boolean
    ) {
        val cleaned = rawPlate.trim().uppercase(Locale.US).take(20)
        if (cleaned.isBlank()) {
            showToast("Enter a vehicle number")
            return
        }
        val formatted = IndianPlateParser.extractBestPlate(cleaned)?.formatted ?: cleaned
        val classes = allClasses.value
        val mapperClass = classes.firstOrNull { it.code == mapperClassCode }
            ?: DefaultVehicleClasses.ALL.first()
        val state = _uiState.value
        val editing = state.editingLog
        val pending = state.pendingCapture

        viewModelScope.launch {
            if (editing != null) {
                vehicleRepository.updateVehicleLog(
                    editing.copy(
                        vehicleNumber = formatted,
                        mapperClassCode = mapperClass.code,
                        mapperClassName = mapperClass.fullName,
                        plateCategory = plateCategory.name,
                        needsVerify = !markVerified,
                        confidence = if (markVerified) maxOf(editing.confidence, 95) else editing.confidence
                    )
                )
                showToast("Updated #${editing.srNo}: $formatted")
            } else {
                val tier = state.deviceReport.activeTier
                val saved = vehicleRepository.addVehicleLog(
                    vehicleNumber = formatted,
                    mapperClass = mapperClass,
                    plateCategory = plateCategory,
                    confidence = pending?.confidence?.takeIf { it > 0 } ?: 100,
                    needsVerify = !markVerified,
                    thumbnailBitmap = pending?.thumbnailBitmap,
                    jpegQuality = tier.thumbnailJpegQuality,
                    vehicleBitmap = pending?.vehicleBitmap
                )
                val curSettings = settings.value
                feedbackManager.notifyVehicleLogged(
                    needsVerify = saved.needsVerify,
                    beepEnabled = curSettings.beepEnabled,
                    vibrateEnabled = curSettings.vibrateEnabled
                )
                showToast("Saved #${saved.srNo}: $formatted")
            }
            _uiState.update {
                it.copy(
                    showManualEntryModal = false,
                    editingLog = null,
                    pendingCapture = null,
                    activeClassCode = mapperClass.code
                )
            }
        }
    }

    fun deleteLog(log: VehicleLogEntity) {
        viewModelScope.launch {
            vehicleRepository.deleteLogById(log.id)
            showToast("Deleted #${log.srNo} (${log.vehicleNumber})")
        }
    }

    // --- Clear All Data ---

    fun openClearConfirmDialog() {
        _uiState.update { it.copy(showClearConfirmDialog = true) }
    }

    fun dismissClearConfirmDialog() {
        _uiState.update { it.copy(showClearConfirmDialog = false) }
    }

    fun confirmClearAllLogs() {
        viewModelScope.launch {
            vehicleRepository.clearAllLogs()
            pipelineEngine.resetSessionState()
            _uiState.update {
                it.copy(
                    showClearConfirmDialog = false,
                    lastAutoLoggedId = null,
                    toastMessage = "All logs cleared"
                )
            }
        }
    }

    // --- Settings, Custom Classes & Benchmark ---

    fun openSettingsModal() {
        _uiState.update { it.copy(showSettingsModal = true) }
    }

    fun dismissSettingsModal() {
        _uiState.update { it.copy(showSettingsModal = false) }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            settingsRepository.updateSettings(transform)
            val updated = settingsRepository.settingsFlow.first()
            val snap = governor.recordFrameLatency(
                latencyMs = _uiState.value.deviceReport.avgDetectMs.coerceAtLeast(10f),
                performanceMode = updated.performanceMode,
                tierOverride = updated.tierOverride
            )
            _uiState.update {
                it.copy(deviceReport = it.deviceReport.copy(activeTier = snap.activeTier))
            }
        }
    }

    fun saveCustomClass(code: String, shortLabel: String, fullName: String, description: String) {
        viewModelScope.launch {
            vehicleRepository.upsertCustomClass(code, shortLabel, fullName, description)
            showToast("Saved class ${code.uppercase(Locale.US)}")
        }
    }

    fun deleteCustomClass(code: String) {
        viewModelScope.launch {
            vehicleRepository.deleteCustomClass(code)
            showToast("Removed custom class $code")
        }
    }

    fun runDeviceBenchmark(showCompletionToast: Boolean = true) {
        if (_uiState.value.isBenchmarking) return
        _uiState.update { it.copy(isBenchmarking = true) }
        viewModelScope.launch {
            val report = DeviceBenchmark.runBenchmark(appContext)
            governor.configureBaseline(report.benchmarkTier)
            settingsRepository.saveBenchmarkProfile(
                StoredBenchmarkProfile(
                    tier = report.benchmarkTier,
                    avgDetectMs = report.avgDetectMs,
                    avgOcrMs = report.avgOcrMs,
                    timestampMs = report.lastBenchmarkTimeMs
                )
            )
            _uiState.update { state ->
                state.copy(
                    isBenchmarking = false,
                    deviceReport = report.copy(
                        cameraUsed = state.cameraCapabilities.lensLabel.ifBlank { state.deviceReport.cameraUsed },
                        cameraCaps = state.cameraCapabilities
                    ),
                    toastMessage = if (showCompletionToast) {
                        "Benchmark complete: ${report.benchmarkTier.displayName} (${report.avgDetectMs}ms / ${report.avgOcrMs}ms OCR)"
                    } else {
                        state.toastMessage
                    }
                )
            }
        }
    }

    // --- Excel Export (Android Share Sheet + Direct SAF Save Fallback) ---

    fun exportAndShareExcel(onShareIntentReady: (Intent) -> Unit) {
        viewModelScope.launch {
            val logs = vehicleRepository.getAllLogsAscending()
            if (logs.isEmpty()) {
                showToast("No vehicle logs to export yet")
                return@launch
            }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    ExcelExporter.exportToCacheAndBuildShareIntent(
                        context = appContext,
                        logs = logs,
                        classes = allClasses.value,
                        timeFormat = settings.value.timeFormat,
                        imageLoader = ReportFileSaver::loadExcelPlateImage
                    )
                }
            }
            result.onSuccess { (file, intent) ->
                showToast("Exported ${file.name}")
                onShareIntentReady(intent)
            }.onFailure {
                showToast("Export failed: ${it.localizedMessage ?: "I/O error"}")
            }
        }
    }

    fun exportExcelToUri(uri: Uri) {
        viewModelScope.launch {
            val logs = vehicleRepository.getAllLogsAscending()
            if (logs.isEmpty()) {
                showToast("No vehicle logs to export")
                return@launch
            }
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    appContext.contentResolver.openOutputStream(uri)?.use { out ->
                        ExcelExporter.writeWorkbook(
                            outputStream = out,
                            logs = logs,
                            classes = allClasses.value,
                            timeFormat = settings.value.timeFormat,
                            imageLoader = ReportFileSaver::loadExcelPlateImage
                        )
                    }
                }.isSuccess
            }
            showToast(if (ok) "Saved Excel report (${logs.size} rows)" else "Could not save file")
        }
    }

    // --- Reports Portal (search, vehicle summary, class / plate-type filters, downloads) ---

    fun openReportsPortal() {
        _uiState.update { it.copy(showReportsPortal = true, portalDetailLog = null) }
    }

    fun dismissReportsPortal() {
        _uiState.update { it.copy(showReportsPortal = false, portalDetailLog = null) }
    }

    fun updatePortalFilter(transform: (PortalFilter) -> PortalFilter) {
        _uiState.update { it.copy(portalFilter = transform(it.portalFilter)) }
    }

    fun clearPortalFilters() {
        _uiState.update { it.copy(portalFilter = PortalFilter()) }
    }

    fun openPortalDetail(log: VehicleLogEntity?) {
        _uiState.update { it.copy(portalDetailLog = log) }
    }

    /** Opens the edit dialog on top of the portal for a log picked in the portal. */
    fun editFromPortal(log: VehicleLogEntity) {
        _uiState.update {
            it.copy(
                portalDetailLog = null,
                showManualEntryModal = true,
                editingLog = log,
                pendingCapture = null
            )
        }
    }

    private fun exportFileName(kind: ExportKind): String = when (kind) {
        ExportKind.EXCEL -> ExcelExporter.defaultFileName()
        ExportKind.IMAGES_ZIP -> ImagesZipExporter.defaultFileName()
    }

    private fun exportMime(kind: ExportKind): String = when (kind) {
        ExportKind.EXCEL -> ExcelExporter.MIME_XLSX
        ExportKind.IMAGES_ZIP -> ImagesZipExporter.MIME_ZIP
    }

    /** Exactly what the portal shows (search + filters applied), in Sr. No. order. */
    private fun logsForPortalExport(): List<VehicleLogEntity> {
        val f = _uiState.value.portalFilter
        return filterPortalLogs(allLogs.value, f).sortedBy { it.srNo }
    }

    private fun writeExport(kind: ExportKind, logs: List<VehicleLogEntity>, out: OutputStream) {
        val classes = allClasses.value
        val timeFormat = settings.value.timeFormat
        when (kind) {
            ExportKind.EXCEL -> ExcelExporter.writeWorkbook(
                outputStream = out,
                logs = logs,
                classes = classes,
                timeFormat = timeFormat,
                imageLoader = ReportFileSaver::loadExcelPlateImage
            )
            ExportKind.IMAGES_ZIP -> ImagesZipExporter.writeZip(
                outputStream = out,
                logs = logs,
                classes = classes,
                timeFormat = timeFormat,
                includeExcel = true,
                excelImageLoader = ReportFileSaver::loadExcelPlateImage
            )
        }
    }

    /**
     * One-tap download into Downloads/VehicleMapper (Android 10+).
     * On Android 9 and below [onNeedFilePicker] is called so the UI can open the system "Save as" picker.
     */
    fun downloadPortalExport(kind: ExportKind, onNeedFilePicker: (fileName: String, mime: String) -> Unit) {
        if (_uiState.value.exportInProgress != null) return
        val logs = logsForPortalExport()
        if (logs.isEmpty()) {
            showToast("No vehicles match — nothing to download")
            return
        }
        _uiState.update { it.copy(exportInProgress = kind) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    ReportFileSaver.saveToDownloads(appContext, exportFileName(kind), exportMime(kind)) { out ->
                        writeExport(kind, logs, out)
                    }
                }
            }
            _uiState.update { it.copy(exportInProgress = null) }
            result.onSuccess { location ->
                if (location == null) {
                    pendingPickerExport = kind
                    onNeedFilePicker(exportFileName(kind), exportMime(kind))
                } else {
                    showToast("Saved ${logs.size} vehicles → $location")
                }
            }.onFailure {
                showToast("Download failed: ${it.localizedMessage ?: "storage error"}")
            }
        }
    }

    @Volatile
    private var pendingPickerExport: ExportKind? = null

    /** Called with the Uri chosen in the system "Save as" picker (Android 9 and below fallback). */
    fun writePendingPortalExportToUri(uri: Uri) {
        val kind = pendingPickerExport ?: ExportKind.EXCEL
        pendingPickerExport = null
        val logs = logsForPortalExport()
        _uiState.update { it.copy(exportInProgress = kind) }
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    appContext.contentResolver.openOutputStream(uri)?.use { out -> writeExport(kind, logs, out) }
                        ?: error("no stream")
                }.isSuccess
            }
            _uiState.update { it.copy(exportInProgress = null) }
            showToast(if (ok) "Saved ${logs.size} vehicles" else "Could not save file")
        }
    }

    /** Builds the export in app cache and hands back a share intent (WhatsApp, Gmail, Drive...). */
    fun sharePortalExport(kind: ExportKind, onShareIntentReady: (Intent) -> Unit) {
        if (_uiState.value.exportInProgress != null) return
        val logs = logsForPortalExport()
        if (logs.isEmpty()) {
            showToast("No vehicles match — nothing to share")
            return
        }
        _uiState.update { it.copy(exportInProgress = kind) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(appContext.cacheDir, "exports").apply { mkdirs() }
                    val file = File(dir, exportFileName(kind))
                    file.outputStream().use { out -> writeExport(kind, logs, out) }
                    ExcelExporter.buildShareIntent(
                        appContext,
                        file,
                        exportMime(kind),
                        "Vehicle Mapper ANPR report (${logs.size} vehicles)"
                    )
                }
            }
            _uiState.update { it.copy(exportInProgress = null) }
            result.onSuccess(onShareIntentReady).onFailure {
                showToast("Share failed: ${it.localizedMessage ?: "I/O error"}")
            }
        }
    }

    fun showToast(message: String) {
        _uiState.update { it.copy(toastMessage = message) }
    }

    fun clearToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }

    override fun onCleared() {
        super.onCleared()
        pipelineEngine.close()
    }
}
