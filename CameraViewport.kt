package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.Size
import androidx.camera.core.Camera
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.domain.CameraCapabilitiesReport
import com.example.domain.CameraLensInfo
import com.example.domain.DeviceTier
import com.example.domain.LiveHint
import com.example.domain.ScanMode
import com.example.domain.TrackedVehicleOverlay
import com.example.system.CameraCapabilitiesHelper
import com.example.ui.theme.CarbonBlack
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.SignalCrimson
import com.example.ui.theme.SignalCyan
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.TacticalElevated
import com.example.ui.theme.TacticalSlate
import com.example.ui.theme.TelemetryMonoStyle
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

@Composable
fun CameraViewport(
    selectedCameraId: String?,
    activeTier: DeviceTier,
    scanMode: ScanMode,
    isPaused: Boolean,
    isProcessingStill: Boolean,
    torchEnabled: Boolean,
    zoomRatio: Float,
    capabilities: CameraCapabilitiesReport,
    overlays: List<TrackedVehicleOverlay>,
    liveHint: LiveHint,
    confidenceLevel: Int,
    onLensesEnumerated: (List<CameraLensInfo>) -> Unit,
    onCapabilitiesUpdated: (CameraCapabilitiesReport) -> Unit,
    onCameraError: (String?) -> Unit,
    onFrameAvailable: (Bitmap) -> Unit,
    onToggleTorch: () -> Unit,
    onTogglePause: () -> Unit,
    onManualCaptureBitmap: (Bitmap?) -> Unit,
    onSwitchCamera: () -> Unit,
    onZoomChange: (Float) -> Unit,
    onUploadPhotoClick: () -> Unit,
    autoCaptureEnabled: Boolean = true,
    pendingPlate: String? = null,
    onToggleAutoCapture: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }

    val latestFrameCallback by rememberUpdatedState(onFrameAvailable)
    val latestLensesCallback by rememberUpdatedState(onLensesEnumerated)
    val latestCapsCallback by rememberUpdatedState(onCapabilitiesUpdated)
    val latestErrorCallback by rememberUpdatedState(onCameraError)

    var previewViewRef by remember { mutableStateOf<PreviewView?>(null) }
    var cameraRef by remember { mutableStateOf<Camera?>(null) }
    var imageCaptureRef by remember { mutableStateOf<ImageCapture?>(null) }
    var focusTapOffset by remember { mutableStateOf<Offset?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { analysisExecutor.shutdown() }
        }
    }

    // Bind / Re-bind CameraX whenever selected camera or tier resolution target changes
    DisposableEffect(lifecycleOwner, previewViewRef, selectedCameraId, activeTier.targetWidth) {
        val pv = previewViewRef ?: return@DisposableEffect onDispose {}
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        val mainExecutor = ContextCompat.getMainExecutor(context)

        val listener = Runnable {
            runCatching {
                val provider = cameraProviderFuture.get()
                val lenses = CameraCapabilitiesHelper.enumerateLenses(context, provider)
                latestLensesCallback(lenses)

                val effectiveId = selectedCameraId
                    ?: lenses.firstOrNull { it.isPreferredMainRear }?.cameraId
                    ?: lenses.firstOrNull()?.cameraId
                val lensLabel = lenses.firstOrNull { it.cameraId == effectiveId }?.label ?: "Rear Camera"
                val selector = CameraCapabilitiesHelper.selectorForCameraId(effectiveId)

                val targetSize = Size(activeTier.targetWidth, activeTier.targetHeight)
                val resSelector = ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            targetSize,
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()

                val preview = Preview.Builder()
                    .setResolutionSelector(resSelector)
                    .build()
                    .also { it.surfaceProvider = pv.surfaceProvider }

                val imageAnalysis = ImageAnalysis.Builder()
                    .setResolutionSelector(resSelector)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                    .also { analysis ->
                        analysis.setAnalyzer(analysisExecutor) { proxy ->
                            try {
                                val bmp = proxyToUprightBitmap(proxy)
                                if (bmp != null) {
                                    latestFrameCallback(bmp)
                                }
                            } catch (_: Throwable) {
                                // Ignore corrupted frame
                            } finally {
                                proxy.close()
                            }
                        }
                    }

                // Cap still resolution: full 12-50MP stills + rotation copies caused OOM crashes
                val imageCapture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .setResolutionSelector(
                        ResolutionSelector.Builder()
                            .setResolutionStrategy(
                                ResolutionStrategy(
                                    Size(2560, 1440),
                                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                                )
                            )
                            .build()
                    )
                    .build()

                provider.unbindAll()
                val boundCamera = try {
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        selector,
                        preview,
                        imageAnalysis,
                        imageCapture
                    )
                } catch (_: Exception) {
                    // Relaxed fallback if camera refuses target constraints (OverconstrainedError equivalent)
                    provider.unbindAll()
                    val relaxedPreview = Preview.Builder().build().also {
                        it.surfaceProvider = pv.surfaceProvider
                    }
                    val relaxedAnalysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .build()
                        .also { analysis ->
                            analysis.setAnalyzer(analysisExecutor) { proxy ->
                                try {
                                    proxyToUprightBitmap(proxy)?.let { latestFrameCallback(it) }
                                } catch (_: Throwable) {
                                    // Ignore corrupted frame / transient OOM instead of crashing the executor
                                } finally {
                                    proxy.close()
                                }
                            }
                        }
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        androidx.camera.core.CameraSelector.DEFAULT_BACK_CAMERA,
                        relaxedPreview,
                        relaxedAnalysis,
                        imageCapture
                    )
                }

                cameraRef = boundCamera
                imageCaptureRef = imageCapture
                CameraCapabilitiesHelper.applyAntiGlareExposure(boundCamera)
                latestCapsCallback(
                    CameraCapabilitiesHelper.inspectCapabilities(
                        camera = boundCamera,
                        lensLabel = lensLabel,
                        activeResolution = "${activeTier.targetWidth}x${activeTier.targetHeight}"
                    )
                )
                latestErrorCallback(null)
            }.onFailure { err ->
                latestErrorCallback(err.localizedMessage ?: "Unable to initialize camera")
            }
        }

        cameraProviderFuture.addListener(listener, mainExecutor)

        onDispose {
            runCatching {
                if (cameraProviderFuture.isDone) {
                    cameraProviderFuture.get().unbindAll()
                }
            }
            cameraRef = null
            imageCaptureRef = null
        }
    }

    // Sync torch state safely
    LaunchedEffect(cameraRef, torchEnabled) {
        val cam = cameraRef ?: return@LaunchedEffect
        runCatching {
            if (cam.cameraInfo.hasFlashUnit()) {
                cam.cameraControl.enableTorch(torchEnabled)
            }
        }
    }

    // Sync zoom state safely
    LaunchedEffect(cameraRef, zoomRatio) {
        val cam = cameraRef ?: return@LaunchedEffect
        runCatching {
            cam.cameraControl.setZoomRatio(zoomRatio)
        }
    }

    // Periodic center autofocus pulse every ~2.5s in Stationary mode
    LaunchedEffect(cameraRef, previewViewRef, scanMode, isPaused) {
        if (scanMode != ScanMode.STATIONARY || isPaused) return@LaunchedEffect
        while (true) {
            delay(2_500L)
            val cam = cameraRef ?: continue
            val pv = previewViewRef ?: continue
            if (pv.width > 0 && pv.height > 0) {
                runCatching {
                    val point = pv.meteringPointFactory.createPoint(pv.width / 2f, pv.height / 2f)
                    val action = FocusMeteringAction.Builder(point)
                        .setAutoCancelDuration(2, TimeUnit.SECONDS)
                        .build()
                    cam.cameraControl.startFocusAndMetering(action)
                }
            }
        }
    }

    // Auto-hide tap-to-focus ring after 900ms
    LaunchedEffect(focusTapOffset) {
        if (focusTapOffset != null) {
            delay(900L)
            focusTapOffset = null
        }
    }

    val scanTransition = rememberInfiniteTransition(label = "laserSweep")
    val laserProgress by scanTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "laserProgress"
    )

    val frameColor = when {
        isPaused -> SignalAmber.copy(alpha = 0.55f)
        confidenceLevel >= 2 -> SignalEmerald
        confidenceLevel == 1 -> SignalAmber
        else -> SignalCrimson
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(CarbonBlack)
            .pointerInput(cameraRef, previewViewRef) {
                detectTapGestures { offset ->
                    val cam = cameraRef ?: return@detectTapGestures
                    val pv = previewViewRef ?: return@detectTapGestures
                    focusTapOffset = offset
                    runCatching {
                        val pt = pv.meteringPointFactory.createPoint(offset.x, offset.y)
                        val action = FocusMeteringAction.Builder(pt, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
                            .setAutoCancelDuration(3, TimeUnit.SECONDS)
                            .build()
                        cam.cameraControl.startFocusAndMetering(action)
                    }
                }
            }
            .testTag("camera_viewport")
    ) {
        // 1. Live CameraX PreviewView
        AndroidView(
            factory = { ctx ->
                PreviewView(ctx).apply {
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    previewViewRef = this
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        // 2. Confidence-Coded Target Trigger Frame + Tracked Vehicle Overlays Canvas
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // Subtle vignette at top & bottom for HUD legibility
            drawRect(
                brush = Brush.verticalGradient(
                    0.0f to CarbonBlack.copy(alpha = 0.52f),
                    0.22f to Color.Transparent,
                    0.72f to Color.Transparent,
                    1.0f to CarbonBlack.copy(alpha = 0.72f)
                )
            )

            // Virtual center trigger zone brackets (x: 10%..90%, y: 20%..76%)
            val zoneLeft = w * 0.10f
            val zoneRight = w * 0.90f
            val zoneTop = h * 0.20f
            val zoneBottom = h * 0.74f
            val cornerLen = 28.dp.toPx()
            val strokeW = 3.5.dp.toPx()

            // Top-Left corner
            drawLine(frameColor, Offset(zoneLeft, zoneTop), Offset(zoneLeft + cornerLen, zoneTop), strokeW, StrokeCap.Round)
            drawLine(frameColor, Offset(zoneLeft, zoneTop), Offset(zoneLeft, zoneTop + cornerLen), strokeW, StrokeCap.Round)
            // Top-Right corner
            drawLine(frameColor, Offset(zoneRight, zoneTop), Offset(zoneRight - cornerLen, zoneTop), strokeW, StrokeCap.Round)
            drawLine(frameColor, Offset(zoneRight, zoneTop), Offset(zoneRight, zoneTop + cornerLen), strokeW, StrokeCap.Round)
            // Bottom-Left corner
            drawLine(frameColor, Offset(zoneLeft, zoneBottom), Offset(zoneLeft + cornerLen, zoneBottom), strokeW, StrokeCap.Round)
            drawLine(frameColor, Offset(zoneLeft, zoneBottom), Offset(zoneLeft, zoneBottom - cornerLen), strokeW, StrokeCap.Round)
            // Bottom-Right corner
            drawLine(frameColor, Offset(zoneRight, zoneBottom), Offset(zoneRight - cornerLen, zoneBottom), strokeW, StrokeCap.Round)
            drawLine(frameColor, Offset(zoneRight, zoneBottom), Offset(zoneRight, zoneBottom - cornerLen), strokeW, StrokeCap.Round)

            // Center horizontal trigger line (animated sweep when live)
            if (!isPaused) {
                val sweepY = zoneTop + (zoneBottom - zoneTop) * (0.20f + 0.60f * laserProgress)
                drawLine(
                    brush = Brush.horizontalGradient(
                        0f to Color.Transparent,
                        0.15f to frameColor.copy(alpha = 0.75f),
                        0.5f to SignalCyan.copy(alpha = 0.9f),
                        0.85f to frameColor.copy(alpha = 0.75f),
                        1f to Color.Transparent
                    ),
                    start = Offset(zoneLeft + 10.dp.toPx(), sweepY),
                    end = Offset(zoneRight - 10.dp.toPx(), sweepY),
                    strokeWidth = 2.dp.toPx()
                )
            }

            // Tracked Vehicle Bounding Boxes
            for (ov in overlays) {
                val bx = ov.normalizedBox.left * w
                val by = ov.normalizedBox.top * h
                val bw = ov.normalizedBox.width() * w
                val bh = ov.normalizedBox.height() * h
                val boxColor = if (ov.inTriggerZone) SignalEmerald else SignalCyan
                drawRoundRect(
                    color = boxColor,
                    topLeft = Offset(bx, by),
                    size = androidx.compose.ui.geometry.Size(bw, bh),
                    cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                    style = Stroke(width = 2.5.dp.toPx())
                )
            }
        }

        // Tap-to-focus ring indicator
        focusTapOffset?.let { tap ->
            Box(
                modifier = Modifier
                    .offset { IntOffset((tap.x - 28.dp.toPx()).roundToInt(), (tap.y - 28.dp.toPx()).roundToInt()) }
                    .size(56.dp)
                    .border(2.dp, SignalAmber, CircleShape)
            )
        }

        // 3. Top HUD Strip: Scan Mode Chip + Live Hint Pill + Lens Label
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Auto Capture toggle (tap to switch Auto <-> Manual shutter) + scan mode
            val autoColor = if (autoCaptureEnabled) SignalEmerald else TextMuted
            Surface(
                onClick = onToggleAutoCapture,
                color = if (autoCaptureEnabled) SignalEmerald.copy(alpha = 0.22f) else CarbonBlack.copy(alpha = 0.72f),
                shape = RoundedCornerShape(10.dp),
                border = androidx.compose.foundation.BorderStroke(1.5.dp, autoColor),
                modifier = Modifier.testTag("auto_capture_toggle")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(autoColor)
                    )
                    Text(
                        text = if (autoCaptureEnabled) "AUTO ON" else "AUTO OFF",
                        style = TelemetryMonoStyle.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (autoCaptureEnabled) SignalEmerald else TextPrimary
                        )
                    )
                    Text(
                        text = if (scanMode == ScanMode.FAST) "FAST" else "STATIC",
                        style = TelemetryMonoStyle.copy(fontSize = 10.sp, color = TextMuted)
                    )
                }
            }

            // Live Quality / Thermal / Pause Hint Pill
            val hintText = when {
                isPaused -> "PAUSED"
                pendingPlate != null && autoCaptureEnabled -> "READING ${pendingPlate}…"
                liveHint != LiveHint.NONE -> liveHint.message
                confidenceLevel >= 2 && autoCaptureEnabled -> "CAPTURED ✓"
                overlays.isNotEmpty() -> "TRACKING ${overlays.size} VEH"
                autoCaptureEnabled -> "AUTO • AIM AT NUMBER PLATE"
                else -> "MANUAL • TAP SHUTTER"
            }
            val hintColor = when {
                isPaused -> SignalAmber
                liveHint.isWarning -> SignalAmber
                confidenceLevel >= 2 -> SignalEmerald
                else -> SignalCyan
            }
            Surface(
                color = CarbonBlack.copy(alpha = 0.78f),
                shape = RoundedCornerShape(8.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, hintColor.copy(alpha = 0.65f)),
                modifier = Modifier.testTag("live_hint_pill")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (liveHint.isWarning || isPaused) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = hintColor,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                    Text(
                        text = hintText,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = hintColor
                        )
                    )
                }
            }
        }

        // 4. Optional Zoom Slider (only shown if camera reports zoom capability)
        if (capabilities.maxZoom > capabilities.minZoom + 0.08f) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 72.dp, start = 20.dp, end = 20.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(CarbonBlack.copy(alpha = 0.68f))
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = String.format(Locale.US, "%.1fx", zoomRatio),
                    style = TelemetryMonoStyle.copy(fontSize = 12.sp, color = SignalCyan),
                    modifier = Modifier.width(38.dp)
                )
                Slider(
                    value = zoomRatio.coerceIn(capabilities.minZoom, capabilities.maxZoom),
                    onValueChange = onZoomChange,
                    valueRange = capabilities.minZoom..capabilities.maxZoom.coerceAtMost(8f),
                    colors = SliderDefaults.colors(
                        thumbColor = SignalAmber,
                        activeTrackColor = SignalAmber,
                        inactiveTrackColor = TacticalElevated
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(28.dp)
                        .testTag("camera_zoom_slider")
                )
            }
        }

        // 5. Processing indicator for Manual Capture / Photo Upload
        AnimatedVisibility(
            visible = isProcessingStill,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Surface(
                color = CarbonBlack.copy(alpha = 0.88f),
                shape = RoundedCornerShape(14.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, SignalAmber)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        color = SignalAmber,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Reading license plate...",
                        style = MaterialTheme.typography.titleSmall.copy(color = TextPrimary)
                    )
                }
            }
        }

        // 6. Bottom Thumb-Zone Camera Controls Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, CarbonBlack.copy(alpha = 0.86f))
                    )
                )
                .padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Torch Button (hidden if device camera lacks flash unit)
            if (capabilities.hasTorch) {
                ControlCircleButton(
                    icon = if (torchEnabled) Icons.Default.FlashOn else Icons.Default.FlashOff,
                    contentDescription = if (torchEnabled) "Turn Torch Off" else "Turn Torch On",
                    active = torchEnabled,
                    activeColor = SignalAmber,
                    testTag = "torch_button",
                    onClick = onToggleTorch
                )
            }

            // Pause / Resume Button
            ControlCircleButton(
                icon = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                contentDescription = if (isPaused) "Resume Scanning" else "Pause Scanning",
                active = isPaused,
                activeColor = SignalCyan,
                testTag = "pause_resume_button",
                onClick = onTogglePause
            )

            // Prominent Manual Capture Shutter (takes sharp ImageCapture still or 5-frame burst fallback)
            Surface(
                onClick = {
                    val ic = imageCaptureRef
                    if (ic != null) {
                        ic.takePicture(
                            analysisExecutor,
                            object : ImageCapture.OnImageCapturedCallback() {
                                override fun onCaptureSuccess(image: ImageProxy) {
                                    val bmp = try {
                                        proxyToUprightBitmap(image, maxLongSide = 2560)
                                    } catch (_: Throwable) {
                                        null
                                    } finally {
                                        image.close()
                                    }
                                    onManualCaptureBitmap(bmp)
                                }

                                override fun onError(exception: ImageCaptureException) {
                                    // Fallback to sharpest frame from 5-frame rolling burst buffer
                                    onManualCaptureBitmap(null)
                                }
                            }
                        )
                    } else {
                        onManualCaptureBitmap(null)
                    }
                },
                shape = CircleShape,
                color = SignalAmber,
                shadowElevation = 6.dp,
                modifier = Modifier
                    .size(56.dp)
                    .border(3.dp, TextPrimary.copy(alpha = 0.9f), CircleShape)
                    .testTag("manual_capture_button")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.CameraAlt,
                        contentDescription = "Manual Sharp Capture",
                        tint = CarbonBlack,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }

            // Camera Lens Switch Button
            ControlCircleButton(
                icon = Icons.Default.Cameraswitch,
                contentDescription = "Switch Camera Lens",
                active = false,
                activeColor = SignalCyan,
                testTag = "camera_switch_button",
                onClick = onSwitchCamera
            )

            // Upload Photo Fallback Button (Zero-permission Android Photo Picker)
            ControlCircleButton(
                icon = Icons.Default.PhotoLibrary,
                contentDescription = "Scan Plate From Gallery Photo",
                active = false,
                activeColor = SignalEmerald,
                testTag = "upload_photo_button",
                onClick = onUploadPhotoClick
            )
        }
    }
}

@Composable
private fun ControlCircleButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    active: Boolean,
    activeColor: Color,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = if (active) activeColor.copy(alpha = 0.24f) else TacticalSlate.copy(alpha = 0.84f),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = if (active) activeColor else TacticalElevated
        ),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .size(48.dp)
    ) {
        IconButton(
            onClick = onClick,
            modifier = Modifier
                .fillMaxSize()
                .testTag(testTag)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (active) activeColor else TextPrimary,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

private fun proxyToUprightBitmap(proxy: ImageProxy, maxLongSide: Int = 0): Bitmap? {
    val raw = runCatching { proxy.toBitmap() }.getOrNull() ?: return null
    val rotation = proxy.imageInfo.rotationDegrees
    val longSide = maxOf(raw.width, raw.height)
    val scale = if (maxLongSide in 1 until longSide) maxLongSide.toFloat() / longSide else 1f
    if (rotation == 0 && scale == 1f) return raw
    // Rotate and downscale in ONE pass so we never hold two full-resolution copies
    val matrix = Matrix().apply {
        if (scale != 1f) postScale(scale, scale)
        if (rotation != 0) postRotate(rotation.toFloat())
    }
    val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, scale != 1f)
    if (rotated !== raw) raw.recycle()
    return rotated
}
