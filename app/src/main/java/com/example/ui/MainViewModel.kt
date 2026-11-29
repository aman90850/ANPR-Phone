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
import java.util.Locale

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
    val toastMessage: String? = null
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
        _uiState.update { state ->
            val nowPaused = !state.isScanningPaused
            if (!nowPaused) pipelineEngine.resetSessionState()
            state.copy(
                isScanningPaused = nowPaused,
                overlays = if (nowPaused) emptyList() else state.overlays,
                liveHint = if (nowPaused) LiveHint.NONE else state.liveHint
            )
        }
    }

    fun onAppPausedToBackground() {
        pipelineEngine.resetSessionState()
    }

    /**
     * Called directly from CameraX ImageAnalysis background executor.
     */
    fun onCameraFrameAvailable(bitmap: Bitmap) {
        val state = _uiState.value
        if (state.isScanningPaused || state.showSettingsModal || state.showManualEntryModal || state.isProcessingStill) {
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
            if (feedback.autoZoomFactorSuggestion != null &&
                state.cameraCapabilities.maxZoom > 1.2f &&
                settings.value.autoZoomEnabled
            ) {
                val targetZoom = (state.zoomRatio * 1.12f)
                    .coerceAtMost(minOf(2.5f, state.cameraCapabilities.maxZoom))
                nextZoom = targetZoom
            }

            state.copy(
                overlays = feedback.overlays,
                liveHint = effectiveHint,
                confidenceLevel = feedback.confidenceLevel,
                torchEnabled = nextTorch,
                zoomRatio = nextZoom,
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

            val saved = vehicleRepository.addVehicleLog(
                vehicleNumber = event.vehicleNumber,
                mapperClass = chosenClass,
                plateCategory = event.plateCategory,
                confidence = event.confidence,
                needsVerify = event.needsVerify,
                thumbnailBitmap = event.thumbnailBitmap,
                jpegQuality = tier.thumbnailJpegQuality
            )
            event.thumbnailBitmap?.let { if (!it.isRecycled) it.recycle() }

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
                        "Verify: ${saved.vehicleNumber} (${saved.confidence}%)"
                    } else {
                        "Logged #${saved.srNo}: ${saved.vehicleNumber} • ${chosenClass.code}"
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
        _uiState.value.pendingCapture?.thumbnailBitmap?.let { if (!it.isRecycled) it.recycle() }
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
                    jpegQuality = tier.thumbnailJpegQuality
                )
                pending?.thumbnailBitmap?.let { if (!it.isRecycled) it.recycle() }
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
                        timeFormat = settings.value.timeFormat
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
                            timeFormat = settings.value.timeFormat
                        )
                    }
                }.isSuccess
            }
            showToast(if (ok) "Saved Excel report (${logs.size} rows)" else "Could not save file")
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
