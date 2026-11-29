package com.example.anpr

import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import com.example.domain.DeviceTier
import com.example.domain.TrackedVehicleOverlay
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class DetectionCandidate(
    val pixelBox: Rect,
    val normalizedBox: RectF,
    val label: String,
    val mlKitTrackId: Int?
)

data class ScoredPlateCrop(
    val bitmap: Bitmap,
    val qualityScore: Float,
    val sharpness: Float,
    val plateWidthPx: Int
)

data class FinalizedVehicleTrack(
    val trackId: Int,
    val vehicleLabel: String,
    val normalizedBox: RectF,
    val speedPxPerSec: Float,
    val crops: List<ScoredPlateCrop>,
    val wasTooFast: Boolean
)

/**
 * Multi-object tracker with IoU + centroid matching and constant-velocity Kalman prediction (HIGH tier).
 * Maintains a bounded buffer of the sharpest plate crops per track inside the virtual trigger zone,
 * finalizes on zone exit or 1.5s max dwell, and enforces per-Track-ID and per-plate cooldown deduplication.
 */
class VehicleTracker {

    private data class ActiveTrack(
        val trackId: Int,
        var normalizedBox: RectF,
        var pixelBox: Rect,
        var velocityX: Float = 0f,          // normalized units / sec
        var velocityY: Float = 0f,
        var speedPxPerSec: Float = 0f,
        var label: String,
        var mlKitTrackId: Int?,
        var firstSeenMs: Long,
        var lastSeenMs: Long,
        var missedFrames: Int = 0,
        var enteredTriggerZoneMs: Long = 0L,
        var inTriggerZone: Boolean = false,
        var finalized: Boolean = false,
        val crops: MutableList<ScoredPlateCrop> = mutableListOf()
    ) {
        fun recycleAllCrops() {
            crops.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
            crops.clear()
        }
    }

    private val tracks = mutableListOf<ActiveTrack>()
    private val recentPlates = HashMap<String, Long>() // compactPlate -> lastLoggedMs
    private val loggedTrackIds = HashSet<Int>()
    private var nextTrackId = 1

    // Virtual center trigger zone in normalized frame coordinates
    private val triggerZone = RectF(0.06f, 0.14f, 0.94f, 0.86f)

    @Synchronized
    fun update(
        detections: List<DetectionCandidate>,
        frameBitmap: Bitmap,
        frameMetrics: FrameQualityMetrics,
        tier: DeviceTier,
        nowMs: Long,
        collectCrops: Boolean = true
    ): Pair<List<TrackedVehicleOverlay>, List<FinalizedVehicleTrack>> {
        val finalizedNow = mutableListOf<FinalizedVehicleTrack>()
        val matchedTrackIds = HashSet<Int>()

        // 1. Predict track positions (Kalman constant velocity on HIGH tier)
        val predictedBoxes = tracks.associate { track ->
            val dtSec = ((nowMs - track.lastSeenMs).coerceIn(1L, 300L)) / 1000f
            val box = if (tier.useKalmanTracker) {
                RectF(
                    track.normalizedBox.left + track.velocityX * dtSec,
                    track.normalizedBox.top + track.velocityY * dtSec,
                    track.normalizedBox.right + track.velocityX * dtSec,
                    track.normalizedBox.bottom + track.velocityY * dtSec
                )
            } else {
                track.normalizedBox
            }
            track.trackId to box
        }

        // 2. Match incoming detections to active tracks (ML Kit ID -> IoU -> Centroid distance)
        for (det in detections) {
            var bestTrack: ActiveTrack? = null
            var bestScore = 0f

            for (track in tracks) {
                if (track.trackId in matchedTrackIds) continue

                if (det.mlKitTrackId != null && det.mlKitTrackId == track.mlKitTrackId) {
                    bestTrack = track
                    bestScore = 10f
                    break
                }

                val pred = predictedBoxes[track.trackId] ?: track.normalizedBox
                val iou = computeIoU(pred, det.normalizedBox)
                val dist = hypot(
                    (pred.centerX() - det.normalizedBox.centerX()).toDouble(),
                    (pred.centerY() - det.normalizedBox.centerY()).toDouble()
                ).toFloat()

                val matchScore = when {
                    iou >= 0.20f -> iou + (1f - dist).coerceAtLeast(0f) * 0.5f
                    tier != DeviceTier.LOW && dist < 0.22f -> (0.22f - dist) * 1.4f
                    else -> 0f
                }

                if (matchScore > bestScore) {
                    bestScore = matchScore
                    bestTrack = track
                }
            }

            if (bestTrack != null && bestScore > 0.15f) {
                matchedTrackIds.add(bestTrack.trackId)
                val dtSec = ((nowMs - bestTrack.lastSeenMs).coerceIn(16L, 500L)) / 1000f
                val dxNorm = det.normalizedBox.centerX() - bestTrack.normalizedBox.centerX()
                val dyNorm = det.normalizedBox.centerY() - bestTrack.normalizedBox.centerY()

                // Exponential velocity smoothing (Kalman-like gain = 0.45)
                bestTrack.velocityX = bestTrack.velocityX * 0.55f + (dxNorm / dtSec) * 0.45f
                bestTrack.velocityY = bestTrack.velocityY * 0.55f + (dyNorm / dtSec) * 0.45f
                val dxPx = det.pixelBox.centerX() - bestTrack.pixelBox.centerX()
                val dyPx = det.pixelBox.centerY() - bestTrack.pixelBox.centerY()
                val instSpeed = hypot(dxPx.toDouble(), dyPx.toDouble()).toFloat() / dtSec
                bestTrack.speedPxPerSec = bestTrack.speedPxPerSec * 0.5f + instSpeed * 0.5f

                bestTrack.normalizedBox = RectF(det.normalizedBox)
                bestTrack.pixelBox = Rect(det.pixelBox)
                bestTrack.lastSeenMs = nowMs
                bestTrack.missedFrames = 0
                bestTrack.label = det.label

                collectCropIfEligible(bestTrack, frameBitmap, frameMetrics, tier, nowMs, collectCrops)
            } else {
                // Spawn new track
                val newTrack = ActiveTrack(
                    trackId = nextTrackId++,
                    normalizedBox = RectF(det.normalizedBox),
                    pixelBox = Rect(det.pixelBox),
                    label = det.label,
                    mlKitTrackId = det.mlKitTrackId,
                    firstSeenMs = nowMs,
                    lastSeenMs = nowMs
                )
                collectCropIfEligible(newTrack, frameBitmap, frameMetrics, tier, nowMs, collectCrops)
                tracks.add(newTrack)
                matchedTrackIds.add(newTrack.trackId)
            }
        }

        // 3. Age unmatched tracks & finalize tracks exiting trigger zone or exceeding 1.5s dwell
        val iter = tracks.iterator()
        while (iter.hasNext()) {
            val track = iter.next()
            if (track.trackId !in matchedTrackIds) {
                track.missedFrames++
            }

            val dwellMs = if (track.enteredTriggerZoneMs > 0L) nowMs - track.enteredTriggerZoneMs else 0L
            val exitedZone = track.enteredTriggerZoneMs > 0L && !track.inTriggerZone
            val exceededDwell = track.enteredTriggerZoneMs > 0L && dwellMs >= 1_500L
            val lostAfterEntering = track.enteredTriggerZoneMs > 0L && track.missedFrames >= 3
            val hasFullCrops = track.crops.size >= tier.cropsPerTrack && dwellMs >= 550L

            if (!track.finalized && (exitedZone || exceededDwell || lostAfterEntering || hasFullCrops)) {
                track.finalized = true
                if (track.trackId !in loggedTrackIds) {
                    val sortedCrops = track.crops
                        .sortedByDescending { it.qualityScore }
                        .take(tier.ocrReadsPerVehicle)
                    // Transfer ownership of top crops, recycle surplus
                    val keptSet = sortedCrops.toSet()
                    track.crops.filter { it !in keptSet }.forEach {
                        if (!it.bitmap.isRecycled) it.bitmap.recycle()
                    }
                    track.crops.clear()

                    val wasTooFast = collectCrops && sortedCrops.isEmpty() && track.speedPxPerSec > 480f
                    if (sortedCrops.isNotEmpty() || wasTooFast) {
                        finalizedNow.add(
                            FinalizedVehicleTrack(
                                trackId = track.trackId,
                                vehicleLabel = track.label,
                                normalizedBox = RectF(track.normalizedBox),
                                speedPxPerSec = track.speedPxPerSec,
                                crops = sortedCrops,
                                wasTooFast = wasTooFast
                            )
                        )
                    }
                }
            }

            // Keep alive ~10 frames after loss to preserve Track ID through brief occlusion
            if (track.missedFrames > 10) {
                track.recycleAllCrops()
                iter.remove()
            }
        }

        val overlays = tracks
            .filter { it.missedFrames <= 2 }
            .map { t ->
                TrackedVehicleOverlay(
                    trackId = t.trackId,
                    normalizedBox = RectF(t.normalizedBox),
                    speedPxPerSec = t.speedPxPerSec,
                    vehicleLabel = t.label,
                    platePreview = null,
                    confidence = 0,
                    inTriggerZone = t.inTriggerZone
                )
            }

        return overlays to finalizedNow
    }

    private fun collectCropIfEligible(
        track: ActiveTrack,
        frameBitmap: Bitmap,
        frameMetrics: FrameQualityMetrics,
        tier: DeviceTier,
        nowMs: Long,
        collectCrops: Boolean
    ) {
        val centerInside = triggerZone.contains(
            track.normalizedBox.centerX(),
            track.normalizedBox.centerY()
        )
        track.inTriggerZone = centerInside
        if (centerInside && track.enteredTriggerZoneMs == 0L) {
            track.enteredTriggerZoneMs = nowMs
        }
        if (!collectCrops || track.finalized || !centerInside) return
        if (frameMetrics.isTooDark || frameMetrics.isOverexposed) return

        // Edge-clipping penalty if bounding box touches frame borders
        val isClipped = track.normalizedBox.left < 0.02f ||
            track.normalizedBox.right > 0.98f ||
            track.normalizedBox.top < 0.02f ||
            track.normalizedBox.bottom > 0.98f

        val plateCrop = PlatePreprocessor.extractPlateRoi(frameBitmap, track.pixelBox)
        val cropMetrics = FrameQualityGate.computeMetrics(plateCrop, 40f)

        // Score crop by sharpness, plate pixel width, contrast, low motion speed, and non-clipped bbox
        val widthScore = (plateCrop.width / 200f).coerceIn(0f, 1f) * 28f
        val sharpScore = (cropMetrics.sharpnessLaplacian / 140f).coerceIn(0f, 1f) * 42f
        val contrastScore = (cropMetrics.contrastStdDev / 65f).coerceIn(0f, 1f) * 20f
        val clipPenalty = if (isClipped) 18f else 0f
        val speedBonusForClose = if (track.speedPxPerSec > 320f) widthScore * 0.45f else 0f
        val totalScore = (widthScore + sharpScore + contrastScore + speedBonusForClose - clipPenalty)
            .coerceAtLeast(0f)

        // Reject extremely blurry crops unless vehicle is very fast and we have nothing better
        if (cropMetrics.sharpnessLaplacian < 18f && track.crops.isNotEmpty()) {
            plateCrop.recycle()
            return
        }

        val scored = ScoredPlateCrop(
            bitmap = plateCrop,
            qualityScore = totalScore,
            sharpness = cropMetrics.sharpnessLaplacian,
            plateWidthPx = plateCrop.width
        )

        track.crops.add(scored)
        if (track.crops.size > tier.cropsPerTrack) {
            val worst = track.crops.minByOrNull { it.qualityScore }
            if (worst != null) {
                track.crops.remove(worst)
                if (!worst.bitmap.isRecycled) worst.bitmap.recycle()
            }
        }
    }

    /**
     * Checks & marks deduplication: ensures ONE log entry per Track ID + per-plate cooldown.
     */
    @Synchronized
    fun canLogVehicle(
        trackId: Int?,
        compactPlate: String,
        cooldownSeconds: Int,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (trackId != null && trackId in loggedTrackIds) return false

        // Prune stale cooldown entries
        val cooldownMs = cooldownSeconds.coerceAtLeast(3) * 1000L
        val staleKeys = recentPlates.filterValues { nowMs - it > cooldownMs * 3 }.keys
        staleKeys.forEach { recentPlates.remove(it) }

        val lastLogged = recentPlates[compactPlate]
        if (lastLogged != null && (nowMs - lastLogged) < cooldownMs) {
            return false
        }

        // Also check near-duplicate (Levenshtein == 1) within half cooldown to avoid double logging a moving car
        for ((existingPlate, ts) in recentPlates) {
            if ((nowMs - ts) < (cooldownMs / 2) &&
                IndianPlateParser.levenshtein(existingPlate, compactPlate) <= 1
            ) {
                return false
            }
        }

        if (trackId != null) loggedTrackIds.add(trackId)
        recentPlates[compactPlate] = nowMs
        return true
    }

    /** Read-only check: true if this plate (or a 1-character variant) was logged within the cooldown. */
    @Synchronized
    fun isInCooldown(
        compactPlate: String,
        cooldownSeconds: Int,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val cooldownMs = cooldownSeconds.coerceAtLeast(3) * 1000L
        return recentPlates.any { (plate, ts) ->
            (nowMs - ts) < cooldownMs &&
                (plate == compactPlate || IndianPlateParser.levenshtein(plate, compactPlate) <= 1)
        }
    }

    @Synchronized
    fun reset() {
        tracks.forEach { it.recycleAllCrops() }
        tracks.clear()
        loggedTrackIds.clear()
        recentPlates.clear()
    }

    companion object {
        fun computeIoU(a: RectF, b: RectF): Float {
            val interLeft = max(a.left, b.left)
            val interTop = max(a.top, b.top)
            val interRight = min(a.right, b.right)
            val interBottom = min(a.bottom, b.bottom)
            val interW = (interRight - interLeft).coerceAtLeast(0f)
            val interH = (interBottom - interTop).coerceAtLeast(0f)
            val interArea = interW * interH
            if (interArea <= 0f) return 0f
            val areaA = (a.width() * a.height()).coerceAtLeast(1e-6f)
            val areaB = (b.width() * b.height()).coerceAtLeast(1e-6f)
            return interArea / (areaA + areaB - interArea)
        }
    }
}
