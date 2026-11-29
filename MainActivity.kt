package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.system.ExcelExporter
import com.example.system.ImagesZipExporter
import com.example.ui.ExportKind
import com.example.ui.components.ReportsPortal
import kotlinx.coroutines.delay
import com.example.ui.MainViewModel
import com.example.ui.components.CameraViewport
import com.example.ui.components.ClassPillsBar
import com.example.ui.components.ConfirmClearDialog
import com.example.ui.components.LogPanel
import com.example.ui.components.ManualEntryDialog
import com.example.ui.components.PermissionFallbackPanel
import com.example.ui.components.SettingsModal
import com.example.ui.components.StartSplashOverlay
import com.example.ui.components.SummaryHeader
import com.example.ui.theme.CarbonBlack
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.TacticalElevated
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.VehicleMapperTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(CarbonBlack.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(CarbonBlack.toArgb())
        )

        setContent {
            VehicleMapperTheme {
                VehicleMapperAppScreen(
                    viewModel = viewModel,
                    onKeepScreenOnChanged = { keepOn ->
                        if (keepOn) {
                            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        } else {
                            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        }
                    },
                    onExitApp = { finish() }
                )
            }
        }
    }
}

@Composable
private fun VehicleMapperAppScreen(
    viewModel: MainViewModel,
    onKeepScreenOnChanged: (Boolean) -> Unit,
    onExitApp: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val allLogs by viewModel.allLogs.collectAsStateWithLifecycle()
    val filteredLogs by viewModel.filteredLogs.collectAsStateWithLifecycle()
    val classes by viewModel.allClasses.collectAsStateWithLifecycle()
    val classCounts by viewModel.classCounts.collectAsStateWithLifecycle()
    val portalLogs by viewModel.portalLogs.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var lastBackPressMs by remember { mutableLongStateOf(0L) }

    val verifyCount = remember(allLogs) { allLogs.count { it.needsVerify } }

    // Camera Permission Launcher (Runtime)
    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.onCameraPermissionChanged(granted)
    }

    // Zero-Permission Android Photo Picker for "Upload Photo" fallback
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.processUploadedPhotoUri(uri)
        }
    }

    // Direct SAF Document Creator fallback for Excel export
    val createExcelLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(ExcelExporter.MIME_XLSX)
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.exportExcelToUri(uri)
        }
    }

    // "Save as" pickers for portal downloads on Android 9 and below (Android 10+ saves straight to Downloads)
    val portalSaveExcelLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(ExcelExporter.MIME_XLSX)
    ) { uri: Uri? -> if (uri != null) viewModel.writePendingPortalExportToUri(uri) }
    val portalSaveZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(ImagesZipExporter.MIME_ZIP)
    ) { uri: Uri? -> if (uri != null) viewModel.writePendingPortalExportToUri(uri) }

    // Auto start: begin scanning without the "Start" tap once the benchmark is done
    LaunchedEffect(uiState.showStartSplash, uiState.isBenchmarking, settings.autoStartScanning) {
        if (uiState.showStartSplash && !uiState.isBenchmarking && settings.autoStartScanning) {
            delay(1_200L)
            viewModel.dismissStartSplash()
        }
    }

    // Check camera permission on start & on resume (e.g., returning from Android Settings)
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    val granted = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.CAMERA
                    ) == PackageManager.PERMISSION_GRANTED
                    viewModel.onCameraPermissionChanged(granted)
                }
                Lifecycle.Event.ON_PAUSE -> {
                    onKeepScreenOnChanged(false)
                    viewModel.onAppPausedToBackground()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            onKeepScreenOnChanged(false)
        }
    }

    // Request camera permission automatically once on launch if not already granted
    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        viewModel.onCameraPermissionChanged(granted)
        if (!granted) {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    // Keep screen awake (Wake Lock equivalent) while actively scanning
    LaunchedEffect(uiState.cameraPermissionGranted, uiState.isScanningPaused, uiState.showStartSplash) {
        val keepAwake = uiState.cameraPermissionGranted && !uiState.isScanningPaused && !uiState.showStartSplash
        onKeepScreenOnChanged(keepAwake)
    }

    // Show toast/snackbar messages cleanly
    LaunchedEffect(uiState.toastMessage) {
        val msg = uiState.toastMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(
            message = msg,
            duration = SnackbarDuration.Short
        )
        viewModel.clearToast()
    }

    // Logical Android Back Button Handling: close modals first, then double-back exit guard
    BackHandler {
        when {
            uiState.showManualEntryModal && uiState.showReportsPortal -> viewModel.dismissManualEntryModal()
            uiState.portalDetailLog != null -> viewModel.openPortalDetail(null)
            uiState.showReportsPortal -> viewModel.dismissReportsPortal()
            uiState.showSettingsModal -> viewModel.dismissSettingsModal()
            uiState.showManualEntryModal -> viewModel.dismissManualEntryModal()
            uiState.showClearConfirmDialog -> viewModel.dismissClearConfirmDialog()
            uiState.showStartSplash -> viewModel.dismissStartSplash()
            else -> {
                val now = System.currentTimeMillis()
                if (now - lastBackPressMs < 2_000L) {
                    onExitApp()
                } else {
                    lastBackPressMs = now
                    viewModel.showToast(context.getString(R.string.press_back_again_to_exit))
                }
            }
        }
    }

    val launchUploadPhoto = {
        photoPickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    val launchShareExcel = {
        viewModel.exportAndShareExcel { shareIntent ->
            runCatching { context.startActivity(shareIntent) }
                .onFailure {
                    createExcelLauncher.launch(ExcelExporter.defaultFileName())
                }
        }
    }

    val openSystemAppSettings: () -> Unit = {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        )
        runCatching { context.startActivity(intent) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CarbonBlack)
    ) {
        Scaffold(
            containerColor = CarbonBlack,
            snackbarHost = {
                SnackbarHost(hostState = snackbarHostState) { data ->
                    Snackbar(
                        snackbarData = data,
                        containerColor = TacticalElevated,
                        contentColor = TextPrimary,
                        actionColor = SignalAmber
                    )
                }
            }
        ) { innerPadding ->
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = 0.dp)
            ) {
                val isWideScreen = maxWidth >= 680.dp

                val cameraPane: @Composable (Modifier) -> Unit = { paneModifier ->
                    if (uiState.cameraPermissionGranted && uiState.cameraError == null) {
                        CameraViewport(
                            selectedCameraId = uiState.selectedCameraId,
                            activeTier = uiState.deviceReport.activeTier,
                            scanMode = settings.scanMode,
                            isPaused = uiState.isScanningPaused,
                            isProcessingStill = uiState.isProcessingStill,
                            torchEnabled = uiState.torchEnabled,
                            zoomRatio = uiState.zoomRatio,
                            capabilities = uiState.cameraCapabilities,
                            overlays = uiState.overlays,
                            liveHint = uiState.liveHint,
                            confidenceLevel = uiState.confidenceLevel,
                            onLensesEnumerated = viewModel::onLensesEnumerated,
                            onCapabilitiesUpdated = viewModel::onCameraCapabilitiesUpdated,
                            onCameraError = viewModel::onCameraError,
                            onFrameAvailable = viewModel::onCameraFrameAvailable,
                            onToggleTorch = viewModel::toggleTorch,
                            onTogglePause = viewModel::togglePauseScanning,
                            onManualCaptureBitmap = viewModel::processManualCapture,
                            onSwitchCamera = viewModel::cycleCameraLens,
                            onZoomChange = viewModel::setZoomRatio,
                            onUploadPhotoClick = launchUploadPhoto,
                            autoCaptureEnabled = settings.autoCaptureEnabled,
                            pendingPlate = uiState.pendingPlate,
                            onToggleAutoCapture = viewModel::toggleAutoCapture,
                            modifier = paneModifier
                        )
                    } else {
                        PermissionFallbackPanel(
                            cameraError = uiState.cameraError,
                            onRequestPermission = {
                                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                            },
                            onOpenAppSettings = openSystemAppSettings,
                            onRetryCamera = { viewModel.onCameraError(null) },
                            onUploadPhoto = launchUploadPhoto,
                            modifier = paneModifier
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(CarbonBlack)
                ) {
                    // Top Telemetry Header (always visible, respects statusBarsPadding internally)
                    SummaryHeader(
                        totalCount = allLogs.size,
                        verifyCount = verifyCount,
                        classes = classes,
                        classCounts = classCounts,
                        deviceReport = uiState.deviceReport,
                        tierOverride = settings.tierOverride,
                        onExportClick = launchShareExcel,
                        onSettingsClick = viewModel::openSettingsModal,
                        onReportsClick = viewModel::openReportsPortal
                    )

                    if (isWideScreen) {
                        // Canonical Tablet / Foldable Split-Pane Layout
                        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            cameraPane(Modifier.weight(0.52f).fillMaxHeight())
                            Column(modifier = Modifier.weight(0.48f).fillMaxHeight()) {
                                ClassPillsBar(
                                    classes = classes,
                                    activeClassCode = uiState.activeClassCode,
                                    onSelectClass = viewModel::onSelectClassPill
                                )
                                LogPanel(
                                    logs = filteredLogs,
                                    totalCount = allLogs.size,
                                    verifyCount = verifyCount,
                                    searchQuery = uiState.searchQuery,
                                    verifyOnlyFilter = uiState.verifyOnlyFilter,
                                    timeFormat = settings.timeFormat,
                                    onSearchQueryChange = viewModel::updateSearchQuery,
                                    onToggleVerifyOnly = viewModel::toggleVerifyOnlyFilter,
                                    onManualEntryClick = viewModel::openManualEntryModal,
                                    onClearAllClick = viewModel::openClearConfirmDialog,
                                    onEditLog = viewModel::openEditLogModal,
                                    onDeleteLog = viewModel::deleteLog,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    } else {
                        // Mobile-First One-Handed Portrait Layout: Camera -> Class Pills -> Log Panel
                        cameraPane(Modifier.weight(0.44f).fillMaxWidth())
                        ClassPillsBar(
                            classes = classes,
                            activeClassCode = uiState.activeClassCode,
                            onSelectClass = viewModel::onSelectClassPill
                        )
                        LogPanel(
                            logs = filteredLogs,
                            totalCount = allLogs.size,
                            verifyCount = verifyCount,
                            searchQuery = uiState.searchQuery,
                            verifyOnlyFilter = uiState.verifyOnlyFilter,
                            timeFormat = settings.timeFormat,
                            onSearchQueryChange = viewModel::updateSearchQuery,
                            onToggleVerifyOnly = viewModel::toggleVerifyOnlyFilter,
                            onManualEntryClick = viewModel::openManualEntryModal,
                            onClearAllClick = viewModel::openClearConfirmDialog,
                            onEditLog = viewModel::openEditLogModal,
                            onDeleteLog = viewModel::deleteLog,
                            modifier = Modifier.weight(0.56f)
                        )
                    }
                }
            }
        }

        // One-Time Launch Splash Overlay (camera initializes behind it)
        AnimatedVisibility(
            visible = uiState.showStartSplash,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            StartSplashOverlay(
                deviceReport = uiState.deviceReport,
                isBenchmarking = uiState.isBenchmarking,
                restoredLogCount = allLogs.size,
                onStartScanning = viewModel::dismissStartSplash
            )
        }

        // Reports portal: search, vehicle summary, class / plate-type filters, Excel + images downloads
        if (uiState.showReportsPortal) {
            ReportsPortal(
                allLogs = allLogs,
                results = portalLogs,
                classes = classes,
                filter = uiState.portalFilter,
                timeFormat = settings.timeFormat,
                exportInProgress = uiState.exportInProgress,
                detailLog = uiState.portalDetailLog,
                onFilterChange = viewModel::updatePortalFilter,
                onClearFilters = viewModel::clearPortalFilters,
                onOpenDetail = viewModel::openPortalDetail,
                onEditLog = viewModel::editFromPortal,
                onDeleteLog = viewModel::deleteLog,
                onDownload = { kind ->
                    viewModel.downloadPortalExport(kind) { fileName, _ ->
                        when (kind) {
                            ExportKind.EXCEL -> portalSaveExcelLauncher.launch(fileName)
                            ExportKind.IMAGES_ZIP -> portalSaveZipLauncher.launch(fileName)
                        }
                    }
                },
                onShare = { kind ->
                    viewModel.sharePortalExport(kind) { intent ->
                        runCatching { context.startActivity(intent) }
                    }
                },
                onDismiss = viewModel::dismissReportsPortal
            )
        }

        // Manual Entry / Edit / Manual Capture Confirmation Modal
        if (uiState.showManualEntryModal) {
            ManualEntryDialog(
                editingLog = uiState.editingLog,
                pendingCapture = uiState.pendingCapture,
                classes = classes,
                defaultClassCode = uiState.activeClassCode,
                onDismiss = viewModel::dismissManualEntryModal,
                onSave = viewModel::saveManualOrEditedEntry
            )
        }

        // Settings & Device Telemetry Report Modal
        if (uiState.showSettingsModal) {
            SettingsModal(
                settings = settings,
                classes = classes,
                deviceReport = uiState.deviceReport,
                isBenchmarking = uiState.isBenchmarking,
                onUpdateSettings = viewModel::updateSettings,
                onSaveCustomClass = viewModel::saveCustomClass,
                onDeleteCustomClass = viewModel::deleteCustomClass,
                onRerunBenchmark = { viewModel.runDeviceBenchmark(showCompletionToast = true) },
                onShareExcel = launchShareExcel,
                onSaveExcelFile = { createExcelLauncher.launch(ExcelExporter.defaultFileName()) },
                onDismiss = viewModel::dismissSettingsModal
            )
        }

        // Clear All Confirmation Dialog (offers Export First)
        if (uiState.showClearConfirmDialog) {
            ConfirmClearDialog(
                totalCount = allLogs.size,
                onExportFirst = launchShareExcel,
                onConfirmClear = viewModel::confirmClearAllLogs,
                onDismiss = viewModel::dismissClearConfirmDialog
            )
        }
    }
}
