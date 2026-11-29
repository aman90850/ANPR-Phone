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
import com.google.mlkit.vision.text.Text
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
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.math.roundToInt

data class AutoLoggedVehicleEvent(
    val vehicleNumber: String,
    val confidence: Int,
    val plateCategory: PlateCategory,
    val mapperClassCode: String,
    val needsVerify: Boolean,
    val thumbnailBitmap: Bitmap?,   // cropped plate (ownership passes to the receiver)
    val vehicleBitmap: Bitmap?,     // cropped vehicle (ownership passes to the receiver)
    val trackId: Int?
)

data class LiveFrameFeedback(
    val overlays: List<TrackedVehicleOverlay>,
    val hint: LiveHint,
    val autoTorchRequested: Boolean,
    val autoZoomFactorSuggestion: Float?, // > 1.0f if plate too small
    val frameLatencyMs: Float,
    val lastOcrMs: Float,
    val confidenceLevel: Int, // 0 = idle/red, 1 = tracking/amber, 2 = locked/emerald
    val pendingPlate: String? = null // plate currently being confirmed by Auto Capture
)

/**
 * 100% offline ANPR pipeline engine.
 *
 * - Single-flight frame gate: drops a frame if the previous one is still processing (never queues).
 * - FAST mode: ML Kit object detection drives the on-screen vehicle boxes; STATIONARY mode skips it.
 * - AUTO CAPTURE: every few hundred ms the whole frame goes through ML Kit text recognition,
 *   [AutoPlateLocator] finds valid Indian plates, the plate + vehicle are cropped from the frame,
 *   reads are voted across frames, and the vehicle is logged automatically (no shutter tap).
 * - Manual capture / gallery upload reuse the same locator with full HIGH-tier fallbacks.
 */
class AnprPipelineEngine(
    private val governor: RuntimeGovernor,
    private val onAutoVehicleLogged: (AutoLoggedVehicleEvent) -> Unit,
    private val onFrameFeedback: (LiveFrameFeedback) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val frameBusy = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)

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

    // Rolling buffer of recent frames for Manual Capture fallback (throttled copies, not every frame)
    private val burstBuffer = ArrayDeque<Bitmap>(5)
    private val burstLock = Any()

    @Volatile private var lastDetectDispatchMs = 0L
    @Volatile private var lastLocatorMs = 0L
    @Volatile private var lastBurstCacheMs = 0L
    @Volatile private var lastOcrDurationMs = 0f
    @Volatile private var lastLockTimestampMs = 0L
    @Volatile private var lastDetections: List<DetectionCandidate> = emptyList()
    @Volatile private var lastDetectionsMs = 0L

    // ---- Auto Capture candidate voting (only touched from the single-flight frame coroutine) ----
    private class PlateCandidate(
        var compact: String,
        val firstSeenMs: Long,
        var lastSeenMs: Long,
        var bestSharpness: Float,
        var plateCrop: Bitmap?,
        var vehicleCrop: Bitmap?,
        var vehicleLabel: String,
        var vehicleNormBox: RectF?,
        val reads: MutableList<PlateOcrRead> = mutableListOf()
    ) {
        fun recycleCrops() {
            plateCrop?.let { if (!it.isRecycled) it.recycle() }
            vehicleCrop?.let { if (!it.isRecycled) it.recycle() }
            plateCrop = null
            vehicleCrop = null
        }
    }

    private val candidates = mutableListOf<PlateCandidate>()
    private val candidateLock = Any()

    fun submitLiveFrame(
        frameBitmap: Bitmap,
        settings: AppSettings,
        tier: DeviceTier,
        availableClasses: List<VehicleMapperClass>,
        intervalMultiplier: Float
    ) {
        if (closed.get()) {
            frameBitmap.recycle()
            return
        }
        val nowMs = System.currentTimeMillis()
        val minIntervalMs = when (settings.scanMode) {
            ScanMode.STATIONARY -> (250f * intervalMultiplier).toLong()
            ScanMode.FAST -> ((1000f / tier.detectionMaxFps.coerceAtLeast(4)) * intervalMultiplier).toLong()
        }

        if (nowMs - lastDetectDispatchMs < minIntervalMs) {
            frameBitmap.recycle()
            return
        }

        // Single-flight drop policy: if the previous frame is still processing, DROP this one
        if (!frameBusy.compareAndSet(false, true)) {
            governor.recordDroppedFrame()
            frameBitmap.recycle()
            return
        }
        lastDetectDispatchMs = nowMs

        scope.launch {
            val startNs = System.nanoTime()
            try {
                processSingleFrame(frameBitmap, settings, tier, availableClasses, nowMs, intervalMultiplier)
            } catch (_: Throwable) {
                // Never let one bad frame kill the pipeline
            } finally {
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000f
                governor.recordFrameLatency(
                    latencyMs = elapsedMs,
                    performanceMode = settings.performanceMode,
                    tierOverride = settings.tierOverride,
                    nowMs = System.currentTimeMillis()
                )
                cacheForManualBurst(frameBitmap, nowMs)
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
        nowMs: Long,
        intervalMultiplier: Float
    ) {
        val startNs = System.nanoTime()
        val (metrics, shouldAutoTorch) = qualityGate.evaluate(frame, settings.blurThreshold, nowMs)
        val autoTorch = shouldAutoTorch && settings.autoTorchEnabled

        val qualityHint = when {
            metrics.isTooDark -> LiveHint.TOO_DARK
            metrics.isOverexposed -> LiveHint.OVEREXPOSED
            metrics.isBlurry -> LiveHint.BLURRY
            else -> LiveHint.NONE
        }

        if (metrics.isTooDark || metrics.isOverexposed) {
            finalizeDueCandidates(settings, tier, availableClasses, nowMs, force = false)
            emitFeedback(emptyList(), qualityHint, autoTorch, null, startNs, 0, null)
            return
        }

        val locatorInterval = (locatorIntervalMs(tier, settings.scanMode) * intervalMultiplier).toLong()
        val locatorDue = settings.autoCaptureEnabled && (nowMs - lastLocatorMs) >= locatorInterval

        var overlays: List<TrackedVehicleOverlay> = emptyList()
        var hint = qualityHint
        var zoomSuggestion: Float? = null

        if (locatorDue) {
            lastLocatorMs = nowMs
            val smallestPlateW = runLocatorPass(frame, settings, tier, nowMs)
            if (smallestPlateW != null && smallestPlateW < 110 && settings.autoZoomEnabled) {
                zoomSuggestion = 1.12f
                hint = LiveHint.MOVE_CLOSER
            }
        } else if (settings.scanMode == ScanMode.FAST) {
            // Object detection only drives the on-screen boxes and vehicle crop/class hints
            val detections = detectObjects(frame)
            lastDetections = detections
            lastDetectionsMs = nowMs
            val (ov, finalized) = tracker.update(
                detections = detections,
                frameBitmap = frame,
                frameMetrics = metrics,
                tier = tier,
                nowMs = nowMs,
                collectCrops = false
            )
            finalized.forEach { t -> t.crops.forEach { c -> if (!c.bitmap.isRecycled) c.bitmap.recycle() } }
            overlays = ov
        }

        finalizeDueCandidates(settings, tier, availableClasses, nowMs, force = false)

        val pending = synchronized(candidateLock) { candidates.maxByOrNull { it.reads.size }?.compact }
        if (hint == LiveHint.NONE && pending != null) hint = LiveHint.HOLD_STEADY

        val lockedRecently = (nowMs - lastLockTimestampMs) < 1_500L
        val confLevel = when {
            lockedRecently -> 2
            pending != null || overlays.any { it.inTriggerZone } -> 1
            metrics.isBlurry -> 0
            else -> 1
        }
        if (lockedRecently && hint == LiveHint.HOLD_STEADY) hint = LiveHint.NONE
        emitFeedback(overlays, hint, autoTorch, zoomSuggestion, startNs, confLevel, pending)
    }

    private fun emitFeedback(
        overlays: List<TrackedVehicleOverlay>,
        hint: LiveHint,
        autoTorch: Boolean,
        zoom: Float?,
        startNs: Long,
        confidenceLevel: Int,
        pendingPlate: String?
    ) {
        onFrameFeedback(
            LiveFrameFeedback(
                overlays = overlays,
                hint = hint,
                autoTorchRequested = autoTorch,
                autoZoomFactorSuggestion = zoom,
                frameLatencyMs = (System.nanoTime() - startNs) / 1_000_000f,
                lastOcrMs = lastOcrDurationMs,
                confidenceLevel = confidenceLevel,
                pendingPlate = pendingPlate
            )
        )
    }

    private fun locatorIntervalMs(tier: DeviceTier, mode: ScanMode): Long {
        val base = when (tier) {
            DeviceTier.LOW -> 650L
            DeviceTier.MID -> 420L
            DeviceTier.HIGH -> 280L
        }
        return if (mode == ScanMode.STATIONARY) base + 120L else base
    }

    /**
     * Reads all text in the frame, locates valid plates, crops plate + vehicle and adds the reads
     * to the cross-frame vote. Returns the smallest plate width seen (for auto-zoom), or null.
     */
    private suspend fun runLocatorPass(
        frame: Bitmap,
        settings: AppSettings,
        tier: DeviceTier,
        nowMs: Long
    ): Int? {
        val ocrStart = System.nanoTime()
        val located = locatePlates(frame)
        lastOcrDurationMs = ((System.nanoTime() - ocrStart) / 1_000_000f * 10f).roundToInt() / 10f
        if (located.isEmpty()) return null

        val detections = if (nowMs - lastDetectionsMs < 800L) lastDetections else emptyList()
        var smallestWidth: Int? = null

        for (plate in located) {
            smallestWidth = minOf(smallestWidth ?: Int.MAX_VALUE, plate.plateBox.width)
            // Skip work entirely for a vehicle that was just logged (parked car / queue)
            if (tracker.isInCooldown(plate.parsed.compact, settings.cooldownSeconds, nowMs)) continue

            val cropBox = AutoPlateLocator.plateCropBox(plate.plateBox, frame.width, frame.height)
            val plateCrop = cropBitmap(frame, cropBox) ?: continue
            val sharpness = FrameQualityGate.computeMetrics(plateCrop, 40f).sharpnessLaplacian

            val read = PlateOcrRead(plate.parsed, estimateOcrConfidence(plate.rawText, plate.parsed), sharpness)
            val extraReads = mutableListOf(read)

            // Second, independent read on the enhanced crop (not on LOW tier, to keep budget phones smooth)
            val existing = synchronized(candidateLock) { findCandidate(plate.parsed.compact) }
            if (tier != DeviceTier.LOW && (existing == null || existing.reads.size < 2)) {
                val pre = PlatePreprocessor.preprocess(plateCrop, tier)
                try {
                    val t = recognizeText(pre.enhancedPrimary)
                    IndianPlateParser.extractBestPlate(t)?.let { parsed ->
                        extraReads.add(PlateOcrRead(parsed, estimateOcrConfidence(t, parsed), pre.sharpnessScore))
                    }
                } finally {
                    pre.recycleProcessed()
                }
            }

            val vehicleDet = detections
                .filter { it.pixelBox.contains(plate.plateBox.centerX, plate.plateBox.centerY) }
                .maxByOrNull { it.pixelBox.width() * it.pixelBox.height() }
            val detBox = vehicleDet?.let { PixelBox(it.pixelBox.left, it.pixelBox.top, it.pixelBox.right, it.pixelBox.bottom) }

            synchronized(candidateLock) {
                val cand = findCandidate(plate.parsed.compact)
                if (cand == null) {
                    val vehicleCrop = cropBitmap(
                        frame,
                        AutoPlateLocator.vehicleCropBox(plate.plateBox, detBox, frame.width, frame.height)
                    )
                    candidates.add(
                        PlateCandidate(
                            compact = plate.parsed.compact,
                            firstSeenMs = nowMs,
                            lastSeenMs = nowMs,
                            bestSharpness = sharpness,
                            plateCrop = plateCrop,
                            vehicleCrop = vehicleCrop,
                            vehicleLabel = vehicleDet?.label ?: "Vehicle",
                            vehicleNormBox = vehicleDet?.normalizedBox?.let { RectF(it) }
                        ).also { it.reads.addAll(extraReads) }
                    )
                    // Bound memory: never keep more than 4 pending plates
                    while (candidates.size > 4) {
                        candidates.minByOrNull { it.lastSeenMs }?.let { old ->
                            old.recycleCrops()
                            candidates.remove(old)
                        }
                    }
                } else {
                    cand.reads.addAll(extraReads)
                    cand.lastSeenMs = nowMs
                    if (vehicleDet != null && cand.vehicleNormBox == null) {
                        cand.vehicleLabel = vehicleDet.label
                        cand.vehicleNormBox = RectF(vehicleDet.normalizedBox)
                    }
                    if (sharpness > cand.bestSharpness) {
                        // Keep the sharpest plate + matching vehicle crop for the log
                        val vehicleCrop = cropBitmap(
                            frame,
                            AutoPlateLocator.vehicleCropBox(plate.plateBox, detBox, frame.width, frame.height)
                        )
                        cand.recycleCrops()
                        cand.plateCrop = plateCrop
                        cand.vehicleCrop = vehicleCrop
                        cand.bestSharpness = sharpness
                    } else {
                        plateCrop.recycle()
                    }
                }
            }
        }
        return smallestWidth
    }

    private fun findCandidate(compact: String): PlateCandidate? = candidates.firstOrNull {
        it.compact == compact || IndianPlateParser.levenshtein(it.compact, compact) <= 1
    }

    /**
     * Logs a candidate once it has enough agreeing reads, or once the vehicle has left the view.
     */
    private fun finalizeDueCandidates(
        settings: AppSettings,
        tier: DeviceTier,
        availableClasses: List<VehicleMapperClass>,
        nowMs: Long,
        force: Boolean
    ) {
        val due = synchronized(candidateLock) {
            val ready = candidates.filter { c ->
                val confirmed = c.reads.size >= 3 || (c.reads.size >= 2 && nowMs - c.firstSeenMs >= 250L)
                val leftView = nowMs - c.lastSeenMs >= 900L
                val tooOld = nowMs - c.firstSeenMs >= 4_000L
                force || confirmed || leftView || tooOld
            }
            candidates.removeAll(ready)
            ready
        }
        for (c in due) {
            val threshold = if (settings.confidenceThresholdOverride > 0) {
                settings.confidenceThresholdOverride
            } else {
                tier.autoAcceptConfidence
            }
            val voted = PlateVoter.vote(c.reads, threshold)
            val plateCrop = c.plateCrop
            if (voted == null || plateCrop == null || plateCrop.isRecycled ||
                !tracker.canLogVehicle(null, voted.compactPlate, settings.cooldownSeconds, nowMs)
            ) {
                c.recycleCrops()
                continue
            }
            val plateCategory = PlateColorClassifier.classify(plateCrop)
            val classCode = VehicleClassMapper.inferClassCode(
                detectedLabel = c.vehicleLabel,
                normalizedBox = c.vehicleNormBox,
                plateCategory = plateCategory,
                availableClasses = availableClasses
            )
            lastLockTimestampMs = nowMs
            val vehicleCrop = c.vehicleCrop
            c.plateCrop = null
            c.vehicleCrop = null
            onAutoVehicleLogged(
                AutoLoggedVehicleEvent(
                    vehicleNumber = voted.formattedPlate,
                    confidence = voted.confidence,
                    plateCategory = plateCategory,
                    mapperClassCode = classCode,
                    needsVerify = !voted.autoAccept,
                    thumbnailBitmap = plateCrop,
                    vehicleBitmap = vehicleCrop,
                    trackId = null
                )
            )
        }
    }

    /**
     * Processes either a full-res still (ImageCapture / Photo Picker) OR the sharpest frame
     * from the rolling burst buffer using the plate locator first, then HIGH-tier fallbacks.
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
        val reads = mutableListOf<PlateOcrRead>()
        var rawCombinedText = ""
        var plateCrop: Bitmap? = null
        var vehicleCrop: Bitmap? = null
        var primaryDet: DetectionCandidate? = null

        // 1. Plate locator on the whole still: finds the plate wherever it is in the photo
        val located = locatePlates(candidateBitmap).firstOrNull()
        if (located != null) {
            rawCombinedText = located.rawText
            reads.add(PlateOcrRead(located.parsed, estimateOcrConfidence(located.rawText, located.parsed), 100f))
            plateCrop = cropBitmap(
                candidateBitmap,
                AutoPlateLocator.plateCropBox(located.plateBox, candidateBitmap.width, candidateBitmap.height)
            )
            primaryDet = detections
                .filter { it.pixelBox.contains(located.plateBox.centerX, located.plateBox.centerY) }
                .maxByOrNull { it.pixelBox.width() * it.pixelBox.height() }
            val detBox = primaryDet?.let { PixelBox(it.pixelBox.left, it.pixelBox.top, it.pixelBox.right, it.pixelBox.bottom) }
            vehicleCrop = cropBitmap(
                candidateBitmap,
                AutoPlateLocator.vehicleCropBox(located.plateBox, detBox, candidateBitmap.width, candidateBitmap.height)
            )
        }

        // 2. Fallback: plate ROI from the biggest detected object, or the centre trigger zone
        if (plateCrop == null) {
            primaryDet = detections.maxByOrNull { it.pixelBox.width() * it.pixelBox.height() }
            plateCrop = if (primaryDet != null) {
                PlatePreprocessor.extractPlateRoi(candidateBitmap, primaryDet.pixelBox)
            } else {
                val rect = centerTriggerRect(candidateBitmap.width, candidateBitmap.height)
                Bitmap.createBitmap(candidateBitmap, rect.left, rect.top, rect.width(), rect.height())
            }
        }
        val crop = plateCrop!!

        // 3. HIGH-tier preprocessing + dual normal/inverted OCR for extra votes
        val preprocessed = PlatePreprocessor.preprocess(crop, DeviceTier.HIGH)
        try {
            val text1 = recognizeText(preprocessed.enhancedPrimary)
            if (rawCombinedText.isBlank()) rawCombinedText = text1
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
            if (reads.isEmpty()) {
                val textRawCrop = recognizeText(crop)
                if (rawCombinedText.isBlank()) rawCombinedText = textRawCrop
                IndianPlateParser.extractBestPlate(textRawCrop)?.let { parsed ->
                    reads.add(PlateOcrRead(parsed, estimateOcrConfidence(textRawCrop, parsed), preprocessed.sharpnessScore))
                }
            }
        } finally {
            preprocessed.recycleProcessed()
        }

        val plateCategory = PlateColorClassifier.classify(crop)
        val classCode = VehicleClassMapper.inferClassCode(
            detectedLabel = primaryDet?.label ?: "Vehicle",
            normalizedBox = primaryDet?.normalizedBox,
            plateCategory = plateCategory,
            availableClasses = availableClasses
        )

        val voted = PlateVoter.vote(reads, confidenceThreshold = 70)
        if (vehicleCrop == null) {
            vehicleCrop = scaleDown(candidateBitmap, 960)
        }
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
            thumbnailBitmap = crop,
            sourceLabel = sourceLabel,
            vehicleBitmap = vehicleCrop
        )
    }

    // ---------------------------------------------------------------- ML Kit helpers

    private suspend fun locatePlates(frame: Bitmap): List<LocatedPlate> {
        // Text recognition cost grows with pixels: analyse at most 1280px on the long side
        val longSide = maxOf(frame.width, frame.height)
        val scale = if (longSide > 1280) 1280f / longSide else 1f
        val analysed = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                frame,
                (frame.width * scale).toInt().coerceAtLeast(1),
                (frame.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else {
            frame
        }
        val text = try {
            recognizeTextResult(analysed)
        } finally {
            if (analysed !== frame) analysed.recycle()
        }
        if (text == null) return emptyList()

        val inv = 1f / scale
        val lines = ArrayList<OcrLine>()
        text.textBlocks.forEachIndexed { blockIdx, block ->
            for (line in block.lines) {
                val b = line.boundingBox ?: continue
                lines.add(OcrLine(line.text, PixelBox(b.left, b.top, b.right, b.bottom).scaled(inv), blockIdx))
            }
        }
        return AutoPlateLocator.locate(lines, frame.width, frame.height)
    }

    private suspend fun detectObjects(bitmap: Bitmap): List<DetectionCandidate> {
        if (closed.get()) return emptyList()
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

    private suspend fun recognizeTextResult(bitmap: Bitmap): Text? {
        if (closed.get()) return null
        return suspendCancellableCoroutine { cont ->
            val input = InputImage.fromBitmap(bitmap, 0)
            textRecognizer.process(input)
                .addOnSuccessListener { result -> if (cont.isActive) cont.resume(result) }
                .addOnFailureListener { if (cont.isActive) cont.resume(null) }
        }
    }

    private suspend fun recognizeText(bitmap: Bitmap): String = recognizeTextResult(bitmap)?.text ?: ""

    private fun estimateOcrConfidence(rawText: String, parsed: ParsedPlate): Int {
        val cleanedLen = rawText.count { it.isLetterOrDigit() }
        val noisePenalty = ((cleanedLen - parsed.compact.length).coerceAtLeast(0) * 3).coerceAtMost(20)
        return (parsed.formatScore - noisePenalty).coerceIn(40, 98)
    }

    private fun cropBitmap(src: Bitmap, box: PixelBox): Bitmap? {
        if (src.isRecycled) return null
        val b = box.clampTo(src.width, src.height)
        if (b.width < 4 || b.height < 4) return null
        return runCatching { Bitmap.createBitmap(src, b.left, b.top, b.width, b.height) }
            .getOrNull()
            ?.let { if (it === src) it.copy(Bitmap.Config.ARGB_8888, false) else it }
    }

    private fun scaleDown(src: Bitmap, maxWidth: Int): Bitmap? {
        if (src.isRecycled) return null
        return runCatching {
            if (src.width <= maxWidth) {
                src.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                val h = (src.height * (maxWidth.toFloat() / src.width)).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(src, maxWidth, h, true)
            }
        }.getOrNull()
    }

    private fun centerTriggerRect(w: Int, h: Int): Rect {
        val left = (w * 0.12f).toInt().coerceIn(0, w - 16)
        val top = (h * 0.28f).toInt().coerceIn(0, h - 16)
        val right = (w * 0.88f).toInt().coerceIn(left + 16, w)
        val bottom = (h * 0.72f).toInt().coerceIn(top + 16, h)
        return Rect(left, top, right, bottom)
    }

    /** Copies at most ~3 frames per second (copying every frame caused lag on mid/low phones). */
    private fun cacheForManualBurst(frame: Bitmap, nowMs: Long) {
        if (frame.isRecycled || nowMs - lastBurstCacheMs < 330L) return
        lastBurstCacheMs = nowMs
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
        synchronized(candidateLock) {
            candidates.forEach { it.recycleCrops() }
            candidates.clear()
        }
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        scope.cancel()
        resetSessionState()
        synchronized(burstLock) {
            burstBuffer.forEach { if (!it.isRecycled) it.recycle() }
            burstBuffer.clear()
        }
        runCatching { objectDetector.close() }
        runCatching { textRecognizer.close() }
    }
}
