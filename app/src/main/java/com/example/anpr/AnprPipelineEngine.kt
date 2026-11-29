package com.example.anpr

import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import com.example.domain.AppSettings
import com.example.domain.DeviceTier
import com.example.domain.LiveHint
import com.example.domain.PendingCaptureResult
import com.example.domain.PlateCategory
import com.example.domain.ScanMode
import com.example.domain.TrackedVehicleOverlay
import com.example.domain.VehicleMapperClass
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.ObjectDetector
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.math.roundToInt

data class AutoLoggedVehicleEvent(
    val vehicleNumber: String,
    val confidence: Int,
    val plateCategory: PlateCategory,
    val mapperClassCode: String,
    val needsVerify: Boolean,
    val thumbnailBitmap: Bitmap?,
    val trackId: Int?
)

data class LiveFrameFeedback(
    val overlays: List<TrackedVehicleOverlay>,
    val hint: LiveHint,
    val autoTorchRequested: Boolean,
    val autoZoomFactorSuggestion: Float?, // > 1.0f if plate too small
    val frameLatencyMs: Float,
    val lastOcrMs: Float,
    val confidenceLevel: Int // 0 = idle/red, 1 = tracking/amber, 2 = locked/emerald
)

/**
 * 100% Offline ANPR Pipeline Engine:
 * - Single-flight frame processing gate (drops incoming frame if busy; never queues video frames)
 * - Bundled offline ML Kit Object Detection (STREAM_MODE) + Bundled ML Kit Text Recognition
 * - Bounded async OCR job queue (max 3 jobs, drops oldest)
 * - Supports Fast Traffic tracking mode, Stationary 500ms mode, 5-frame burst Manual Capture, and Photo Upload
 */
class AnprPipelineEngine(
    private val governor: RuntimeGovernor,
    private val onAutoVehicleLogged: (AutoLoggedVehicleEvent) -> Unit,
    private val onFrameFeedback: (LiveFrameFeedback) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val frameBusy = AtomicBoolean(false)

    private val objectDetector: ObjectDetector = ObjectDetection.getClient(
        ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
            .enableMultipleObjects()
            .enableClassification()
            .build()
    )
    private val textRecognizer: TextRecognizer = TextRecognition.getClient(
        TextRecognizerOptions.DEFAULT_OPTIONS
    )

    private val qualityGate = FrameQualityGate()
    private val tracker = VehicleTracker()

    // Rolling buffer of recent sharp frames for 5-frame Manual Capture burst fallback
    private val burstBuffer = ArrayDeque<Bitmap>(5)
    private val burstLock = Any()

    // Bounded async OCR queue (max 3 jobs; drops oldest when saturated)
    private data class OcrJob(
        val trackId: Int?,
        val vehicleLabel: String,
        val normalizedBox: RectF?,
        val crops: List<ScoredPlateCrop>,
        val tier: DeviceTier,
        val settings: AppSettings,
        val availableClasses: List<VehicleMapperClass>
    )

    private val ocrQueue = ArrayBlockingQueue<OcrJob>(3)
    private val ocrWorkerRunning = AtomicBoolean(false)

    @Volatile
    private var lastDetectDispatchMs = 0L

    @Volatile
    private var lastDirectScanMs = 0L

    @Volatile
    private var lastOcrDurationMs = 0f

    @Volatile
    private var lastConfidenceSignal = 0

    @Volatile
    private var lastLockTimestampMs = 0L

    fun submitLiveFrame(
        frameBitmap: Bitmap,
        settings: AppSettings,
        tier: DeviceTier,
        availableClasses: List<VehicleMapperClass>,
        intervalMultiplier: Float
    ) {
        val nowMs = System.currentTimeMillis()
        val minIntervalMs = when (settings.scanMode) {
            ScanMode.STATIONARY -> (500f * intervalMultiplier).toLong()
            ScanMode.FAST -> ((1000f / tier.detectionMaxFps.coerceAtLeast(4)) * intervalMultiplier).toLong()
        }

        if (nowMs - lastDetectDispatchMs < minIntervalMs) {
            frameBitmap.recycle()
            return
        }

        // Single-flight drop policy: if previous frame is still processing, DROP this one immediately
        if (!frameBusy.compareAndSet(false, true)) {
            governor.recordDroppedFrame()
            frameBitmap.recycle()
            return
        }
        lastDetectDispatchMs = nowMs

        scope.launch {
            val startNs = System.nanoTime()
            try {
                processSingleFrame(frameBitmap, settings, tier, availableClasses, nowMs)
            } finally {
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000f
                val govSnap = governor.recordFrameLatency(
                    latencyMs = elapsedMs,
                    performanceMode = settings.performanceMode,
                    tierOverride = settings.tierOverride,
                    nowMs = System.currentTimeMillis()
                )
                if (govSnap.isWarm && lastConfidenceSignal < 2) {
                    // Warm hint is surfaced in UI header + live feedback
                }
                // Keep a lightweight copy in burst buffer for Manual Capture, then recycle source
                cacheForManualBurst(frameBitmap)
                frameBitmap.recycle()
                frameBusy.set(false)
            }
        }
    }

    private suspend fun processSingleFrame(
        frame: Bitmap,
        settings: AppSettings,
        tier: DeviceTier,
        availableClasses: List<VehicleMapperClass>,
        nowMs: Long
    ) {
        val startNs = System.nanoTime()
        val (metrics, shouldAutoTorch) = qualityGate.evaluate(frame, settings.blurThreshold, nowMs)

        val qualityHint = when {
            metrics.isTooDark -> LiveHint.TOO_DARK
            metrics.isOverexposed -> LiveHint.OVEREXPOSED
            metrics.isBlurry -> LiveHint.BLURRY
            else -> LiveHint.NONE
        }

        if (metrics.isTooDark || metrics.isOverexposed) {
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000f
            onFrameFeedback(
                LiveFrameFeedback(
                    overlays = emptyList(),
                    hint = qualityHint,
                    autoTorchRequested = shouldAutoTorch && settings.autoTorchEnabled,
                    autoZoomFactorSuggestion = null,
                    frameLatencyMs = elapsedMs,
                    lastOcrMs = lastOcrDurationMs,
                    confidenceLevel = 0
                )
            )
            return
        }

        if (settings.scanMode == ScanMode.STATIONARY) {
            // Stationary 500ms mode: direct center trigger-zone crop OCR
            val centerBox = centerTriggerRect(frame.width, frame.height)
            val crop = Bitmap.createBitmap(
                frame,
                centerBox.left,
                centerBox.top,
                centerBox.width(),
                centerBox.height()
            )
            val cropMetrics = FrameQualityGate.computeMetrics(crop, settings.blurThreshold * 0.8f)
            if (!cropMetrics.isBlurry) {
                enqueueOcrJob(
                    OcrJob(
                        trackId = null,
                        vehicleLabel = "Vehicle",
                        normalizedBox = RectF(0.12f, 0.25f, 0.88f, 0.75f),
                        crops = listOf(ScoredPlateCrop(crop, cropMetrics.compositeScore, cropMetrics.sharpnessLaplacian, crop.width)),
                        tier = tier,
                        settings = settings,
                        availableClasses = availableClasses
                    )
                )
            } else {
                crop.recycle()
            }

            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000f
            val lockedRecently = (nowMs - lastLockTimestampMs) < 1_800L
            onFrameFeedback(
                LiveFrameFeedback(
                    overlays = emptyList(),
                    hint = if (lockedRecently) LiveHint.NONE else qualityHint,
                    autoTorchRequested = false,
                    autoZoomFactorSuggestion = null,
                    frameLatencyMs = elapsedMs,
                    lastOcrMs = lastOcrDurationMs,
                    confidenceLevel = if (lockedRecently) 2 else if (metrics.isBlurry) 0 else 1
                )
            )
            return
        }

        // FAST TRAFFIC MODE: Run bundled offline ML Kit Object Detection
        val detections = detectObjects(frame)
        val (overlays, finalizedTracks) = tracker.update(
            detections = detections,
            frameBitmap = frame,
            frameMetrics = metrics,
            tier = tier,
            nowMs = nowMs
        )

        var activeHint = qualityHint
        var zoomSuggestion: Float? = null

        // Enqueue finalized vehicle tracks for async OCR voting
        for (track in finalizedTracks) {
            if (track.wasTooFast) {
                activeHint = LiveHint.VEHICLE_TOO_FAST
            } else if (track.crops.isNotEmpty()) {
                val maxPlateW = track.crops.maxOf { it.plateWidthPx }
                if (maxPlateW < 120 && settings.autoZoomEnabled) {
                    zoomSuggestion = 1.25f
                    activeHint = LiveHint.MOVE_CLOSER
                }
                enqueueOcrJob(
                    OcrJob(
                        trackId = track.trackId,
                        vehicleLabel = track.vehicleLabel,
                        normalizedBox = track.normalizedBox,
                        crops = track.crops,
                        tier = tier,
                        settings = settings,
                        availableClasses = availableClasses
                    )
                )
            }
        }

        // Direct close-up plate fallback: if no object box is active for 700ms and frame is sharp,
        // scan the center trigger zone directly (handles close-up handheld plate captures cleanly!)
        if (overlays.isEmpty() && !metrics.isBlurry && (nowMs - lastDirectScanMs) >= 750L) {
            lastDirectScanMs = nowMs
            val centerBox = centerTriggerRect(frame.width, frame.height)
            val crop = Bitmap.createBitmap(
                frame,
                centerBox.left,
                centerBox.top,
                centerBox.width(),
                centerBox.height()
            )
            enqueueOcrJob(
                OcrJob(
                    trackId = null,
                    vehicleLabel = "Vehicle",
                    normalizedBox = RectF(0.14f, 0.28f, 0.86f, 0.72f),
                    crops = listOf(ScoredPlateCrop(crop, metrics.compositeScore, metrics.sharpnessLaplacian, crop.width)),
                    tier = tier,
                    settings = settings,
                    availableClasses = availableClasses
                )
            )
        } else if (overlays.any { it.inTriggerZone } && activeHint == LiveHint.NONE) {
            activeHint = LiveHint.HOLD_STEADY
        }

        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000f
        val lockedRecently = (nowMs - lastLockTimestampMs) < 1_800L
        val confLevel = when {
            lockedRecently -> 2
            overlays.any { it.inTriggerZone } -> 1
            metrics.isBlurry -> 0
            else -> 1
        }
        lastConfidenceSignal = confLevel

        onFrameFeedback(
            LiveFrameFeedback(
                overlays = overlays,
                hint = activeHint,
                autoTorchRequested = shouldAutoTorch && settings.autoTorchEnabled,
                autoZoomFactorSuggestion = zoomSuggestion,
                frameLatencyMs = elapsedMs,
                lastOcrMs = lastOcrDurationMs,
                confidenceLevel = confLevel
            )
        )
    }

    private fun enqueueOcrJob(job: OcrJob) {
        // Queue max 3 jobs; drop oldest (recycling its bitmaps) to prevent lag buildup
        while (!ocrQueue.offer(job)) {
            val dropped = ocrQueue.poll() ?: break
            dropped.crops.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
        }
        if (ocrWorkerRunning.compareAndSet(false, true)) {
            scope.launch(Dispatchers.Default) {
                try {
                    while (true) {
                        val next = ocrQueue.poll() ?: break
                        processOcrJob(next)
                    }
                } finally {
                    ocrWorkerRunning.set(false)
                    if (ocrQueue.isNotEmpty() && ocrWorkerRunning.compareAndSet(false, true)) {
                        scope.launch(Dispatchers.Default) {
                            try {
                                while (true) {
                                    val next = ocrQueue.poll() ?: break
                                    processOcrJob(next)
                                }
                            } finally {
                                ocrWorkerRunning.set(false)
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun processOcrJob(job: OcrJob) {
        val ocrStartNs = System.nanoTime()
        val reads = mutableListOf<PlateOcrRead>()
        var bestCrop: Bitmap? = null

        try {
            val sortedCrops = job.crops.sortedByDescending { it.qualityScore }
            bestCrop = sortedCrops.firstOrNull()?.bitmap

            for (scored in sortedCrops) {
                if (scored.bitmap.isRecycled) continue
                val preprocessed = PlatePreprocessor.preprocess(scored.bitmap, job.tier)
                try {
                    val primaryText = recognizeText(preprocessed.enhancedPrimary)
                    val primaryParsed = IndianPlateParser.extractBestPlate(primaryText)
                    if (primaryParsed != null) {
                        reads.add(
                            PlateOcrRead(
                                parsedPlate = primaryParsed,
                                rawConfidence = estimateOcrConfidence(primaryText, primaryParsed),
                                sharpnessScore = scored.sharpness
                            )
                        )
                    }

                    // Dual inverted pass on HIGH tier if needed or for higher voting confidence
                    val invertedBmp = preprocessed.enhancedInverted
                    if (invertedBmp != null) {
                        val invText = recognizeText(invertedBmp)
                        val invParsed = IndianPlateParser.extractBestPlate(invText)
                        if (invParsed != null) {
                            reads.add(
                                PlateOcrRead(
                                    parsedPlate = invParsed,
                                    rawConfidence = estimateOcrConfidence(invText, invParsed),
                                    sharpnessScore = scored.sharpness
                                )
                            )
                        }
                    }
                } finally {
                    preprocessed.recycleProcessed()
                }
            }

            lastOcrDurationMs = ((System.nanoTime() - ocrStartNs) / 1_000_000f * 10f).roundToInt() / 10f
            if (reads.isEmpty()) return

            val threshold = if (job.settings.confidenceThresholdOverride > 0) {
                job.settings.confidenceThresholdOverride
            } else {
                job.tier.autoAcceptConfidence
            }

            val voted = PlateVoter.vote(reads, threshold) ?: return
            if (!tracker.canLogVehicle(job.trackId, voted.compactPlate, job.settings.cooldownSeconds)) {
                return
            }

            val colorCropCopy = bestCrop?.takeIf { !it.isRecycled }?.let {
                it.copy(Bitmap.Config.ARGB_8888, false)
            }
            val plateCategory = colorCropCopy?.let { PlateColorClassifier.classify(it) }
                ?: PlateCategory.PRIVATE
            val classCode = VehicleClassMapper.inferClassCode(
                detectedLabel = job.vehicleLabel,
                normalizedBox = job.normalizedBox,
                plateCategory = plateCategory,
                availableClasses = job.availableClasses
            )

            lastLockTimestampMs = System.currentTimeMillis()
            onAutoVehicleLogged(
                AutoLoggedVehicleEvent(
                    vehicleNumber = voted.formattedPlate,
                    confidence = voted.confidence,
                    plateCategory = plateCategory,
                    mapperClassCode = classCode,
                    needsVerify = !voted.autoAccept,
                    thumbnailBitmap = colorCropCopy,
                    trackId = job.trackId
                )
            )
        } finally {
            job.crops.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
        }
    }

    /**
     * Processes either a full-res still (ImageCapture / Photo Picker) OR the sharpest frame
     * from the 5-frame rolling burst buffer using full HIGH-tier preprocessing + dual OCR.
     */
    suspend fun processStillOrBurst(
        externalBitmap: Bitmap?,
        availableClasses: List<VehicleMapperClass>,
        sourceLabel: String
    ): PendingCaptureResult = withContext(Dispatchers.Default) {
        val candidateBitmap: Bitmap? = externalBitmap ?: pickSharpestBurstFrame()
        if (candidateBitmap == null) {
            return@withContext PendingCaptureResult(
                vehicleNumber = "",
                confidence = 0,
                plateCategory = PlateCategory.PRIVATE,
                mapperClassCode = availableClasses.firstOrNull()?.code ?: "C4",
                needsVerify = true,
                rawOcrText = "",
                thumbnailBitmap = null,
                sourceLabel = sourceLabel
            )
        }

        val detections = detectObjects(candidateBitmap)
        val primaryDet = detections.maxByOrNull { it.pixelBox.width() * it.pixelBox.height() }
        val plateCrop = if (primaryDet != null) {
            PlatePreprocessor.extractPlateRoi(candidateBitmap, primaryDet.pixelBox)
        } else {
            val rect = centerTriggerRect(candidateBitmap.width, candidateBitmap.height)
            Bitmap.createBitmap(candidateBitmap, rect.left, rect.top, rect.width(), rect.height())
        }

        val reads = mutableListOf<PlateOcrRead>()
        var rawCombinedText = ""

        // Run HIGH-tier preprocessing + dual normal/inverted OCR + direct full-frame fallback
        val preprocessed = PlatePreprocessor.preprocess(plateCrop, DeviceTier.HIGH)
        try {
            val text1 = recognizeText(preprocessed.enhancedPrimary)
            rawCombinedText = text1
            IndianPlateParser.extractBestPlate(text1)?.let { parsed ->
                reads.add(PlateOcrRead(parsed, estimateOcrConfidence(text1, parsed), preprocessed.sharpnessScore))
            }

            preprocessed.enhancedInverted?.let { inv ->
                val text2 = recognizeText(inv)
                if (rawCombinedText.isBlank()) rawCombinedText = text2
                IndianPlateParser.extractBestPlate(text2)?.let { parsed ->
                    reads.add(PlateOcrRead(parsed, estimateOcrConfidence(text2, parsed), preprocessed.sharpnessScore))
                }
            }

            // Fallback: also scan raw color crop & full still image if plate sits off-center
            if (reads.isEmpty()) {
                val textRawCrop = recognizeText(plateCrop)
                if (rawCombinedText.isBlank()) rawCombinedText = textRawCrop
                IndianPlateParser.extractBestPlate(textRawCrop)?.let { parsed ->
                    reads.add(PlateOcrRead(parsed, estimateOcrConfidence(textRawCrop, parsed), preprocessed.sharpnessScore))
                }
            }
            if (reads.isEmpty()) {
                val textFull = recognizeText(candidateBitmap)
                if (rawCombinedText.isBlank()) rawCombinedText = textFull
                IndianPlateParser.extractBestPlate(textFull)?.let { parsed ->
                    reads.add(PlateOcrRead(parsed, estimateOcrConfidence(textFull, parsed), preprocessed.sharpnessScore))
                }
            }
        } finally {
            preprocessed.recycleProcessed()
        }

        val plateCategory = PlateColorClassifier.classify(plateCrop)
        val classCode = VehicleClassMapper.inferClassCode(
            detectedLabel = primaryDet?.label ?: "Vehicle",
            normalizedBox = primaryDet?.normalizedBox,
            plateCategory = plateCategory,
            availableClasses = availableClasses
        )

        val voted = PlateVoter.vote(reads, confidenceThreshold = 70)
        val thumbCopy = plateCrop.copy(Bitmap.Config.ARGB_8888, false)
        plateCrop.recycle()
        if (externalBitmap == null && !candidateBitmap.isRecycled) {
            candidateBitmap.recycle()
        }

        PendingCaptureResult(
            vehicleNumber = voted?.formattedPlate ?: rawCombinedText
                .uppercase()
                .replace(Regex("[^A-Z0-9 ]"), "")
                .trim()
                .take(16),
            confidence = voted?.confidence ?: if (rawCombinedText.isNotBlank()) 45 else 0,
            plateCategory = plateCategory,
            mapperClassCode = classCode,
            needsVerify = voted == null || !voted.autoAccept,
            rawOcrText = rawCombinedText.trim(),
            thumbnailBitmap = thumbCopy,
            sourceLabel = sourceLabel
        )
    }

    private suspend fun detectObjects(bitmap: Bitmap): List<DetectionCandidate> {
        return suspendCancellableCoroutine { cont ->
            val input = InputImage.fromBitmap(bitmap, 0)
            objectDetector.process(input)
                .addOnSuccessListener { objects ->
                    val fw = bitmap.width.toFloat().coerceAtLeast(1f)
                    val fh = bitmap.height.toFloat().coerceAtLeast(1f)
                    val candidates = objects.mapNotNull { obj ->
                        val box = obj.boundingBox
                        if (box.width() < 48 || box.height() < 36) return@mapNotNull null
                        val clamped = Rect(
                            box.left.coerceIn(0, bitmap.width - 1),
                            box.top.coerceIn(0, bitmap.height - 1),
                            box.right.coerceIn(1, bitmap.width),
                            box.bottom.coerceIn(1, bitmap.height)
                        )
                        val label = obj.labels.maxByOrNull { it.confidence }?.text ?: "Vehicle"
                        DetectionCandidate(
                            pixelBox = clamped,
                            normalizedBox = RectF(
                                clamped.left / fw,
                                clamped.top / fh,
                                clamped.right / fw,
                                clamped.bottom / fh
                            ),
                            label = label,
                            mlKitTrackId = obj.trackingId
                        )
                    }
                    if (cont.isActive) cont.resume(candidates)
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume(emptyList())
                }
        }
    }

    private suspend fun recognizeText(bitmap: Bitmap): String {
        return suspendCancellableCoroutine { cont ->
            val input = InputImage.fromBitmap(bitmap, 0)
            textRecognizer.process(input)
                .addOnSuccessListener { result ->
                    if (cont.isActive) cont.resume(result.text)
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume("")
                }
        }
    }

    private fun estimateOcrConfidence(rawText: String, parsed: ParsedPlate): Int {
        val cleanedLen = rawText.count { it.isLetterOrDigit() }
        val noisePenalty = ((cleanedLen - parsed.compact.length).coerceAtLeast(0) * 3).coerceAtMost(20)
        return (parsed.formatScore - noisePenalty).coerceIn(40, 98)
    }

    private fun centerTriggerRect(w: Int, h: Int): Rect {
        val left = (w * 0.12f).toInt().coerceIn(0, w - 16)
        val top = (h * 0.28f).toInt().coerceIn(0, h - 16)
        val right = (w * 0.88f).toInt().coerceIn(left + 16, w)
        val bottom = (h * 0.72f).toInt().coerceIn(top + 16, h)
        return Rect(left, top, right, bottom)
    }

    private fun cacheForManualBurst(frame: Bitmap) {
        synchronized(burstLock) {
            if (burstBuffer.size >= 5) {
                val oldest = burstBuffer.removeFirst()
                if (!oldest.isRecycled) oldest.recycle()
            }
            runCatching {
                burstBuffer.addLast(frame.copy(Bitmap.Config.ARGB_8888, false))
            }
        }
    }

    private fun pickSharpestBurstFrame(): Bitmap? {
        synchronized(burstLock) {
            if (burstBuffer.isEmpty()) return null
            var best: Bitmap? = null
            var bestSharp = -1f
            for (bmp in burstBuffer) {
                if (bmp.isRecycled) continue
                val sharp = FrameQualityGate.computeMetrics(bmp, 40f).sharpnessLaplacian
                if (sharp > bestSharp) {
                    bestSharp = sharp
                    best = bmp
                }
            }
            return best?.copy(Bitmap.Config.ARGB_8888, false)
        }
    }

    fun resetSessionState() {
        tracker.reset()
        qualityGate.resetLowLightTimer()
    }

    fun close() {
        resetSessionState()
        synchronized(burstLock) {
            burstBuffer.forEach { if (!it.isRecycled) it.recycle() }
            burstBuffer.clear()
        }
        while (true) {
            val job = ocrQueue.poll() ?: break
            job.crops.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
        }
        runCatching { objectDetector.close() }
        runCatching { textRecognizer.close() }
        scope.cancel()
    }
}
