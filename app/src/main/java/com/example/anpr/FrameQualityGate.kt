package com.example.anpr

import android.graphics.Bitmap
import kotlin.math.sqrt

data class FrameQualityMetrics(
    val sharpnessLaplacian: Float,
    val meanBrightness: Float,       // 0..255
    val contrastStdDev: Float,
    val overexposedRatio: Float,     // 0..1 fraction of pixels > 245
    val isBlurry: Boolean,
    val isTooDark: Boolean,
    val isOverexposed: Boolean,
    val compositeScore: Float
)

/**
 * Fast strided Laplacian variance + exposure/contrast quality gate.
 * Tracks consecutive low-light duration to advise auto-torch activation after 2 seconds.
 */
class FrameQualityGate {

    private var lowLightStartMs: Long = 0L

    fun evaluate(
        bitmap: Bitmap,
        blurThreshold: Float,
        nowMs: Long = System.currentTimeMillis()
    ): Pair<FrameQualityMetrics, Boolean> {
        val metrics = computeMetrics(bitmap, blurThreshold)

        // Track sustained low-light duration (2s trigger for auto-torch)
        val shouldTriggerAutoTorch = if (metrics.isTooDark) {
            if (lowLightStartMs == 0L) lowLightStartMs = nowMs
            (nowMs - lowLightStartMs) >= 2_000L
        } else {
            lowLightStartMs = 0L
            false
        }
        return metrics to shouldTriggerAutoTorch
    }

    fun resetLowLightTimer() {
        lowLightStartMs = 0L
    }

    companion object {
        fun computeMetrics(bitmap: Bitmap, blurThreshold: Float): FrameQualityMetrics {
            val w = bitmap.width
            val h = bitmap.height
            if (w < 16 || h < 16) {
                return FrameQualityMetrics(0f, 0f, 0f, 0f, true, true, false, 0f)
            }

            // Downsample onto a fast analysis grid (~120px wide) to keep latency < 2ms on budget phones
            val targetW = 120.coerceAtMost(w)
            val targetH = ((h.toFloat() / w.toFloat()) * targetW).toInt().coerceIn(24, 160)
            val sampleBmp = if (w > targetW) {
                Bitmap.createScaledBitmap(bitmap, targetW, targetH, false)
            } else {
                bitmap
            }

            val sw = sampleBmp.width
            val sh = sampleBmp.height
            val pixels = IntArray(sw * sh)
            sampleBmp.getPixels(pixels, 0, sw, 0, 0, sw, sh)
            if (sampleBmp !== bitmap) {
                sampleBmp.recycle()
            }

            val luma = FloatArray(pixels.size)
            var sum = 0.0
            var sumSq = 0.0
            var brightCount = 0

            for (i in pixels.indices) {
                val p = pixels[i]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val y = 0.299f * r + 0.587f * g + 0.114f * b
                luma[i] = y
                sum += y
                sumSq += y * y
                if (y > 245f) brightCount++
            }

            val n = pixels.size.toDouble()
            val mean = (sum / n).toFloat()
            val variance = ((sumSq / n) - (mean * mean)).coerceAtLeast(0.0)
            val stdDev = sqrt(variance).toFloat()
            val overexposedRatio = brightCount.toFloat() / pixels.size.toFloat()

            // 4-neighbor Laplacian variance for sharpness
            var lapSum = 0.0
            var lapSqSum = 0.0
            var lapCount = 0
            for (y in 1 until sh - 1) {
                val row = y * sw
                for (x in 1 until sw - 1) {
                    val idx = row + x
                    val lap = -4f * luma[idx] +
                        luma[idx - 1] + luma[idx + 1] +
                        luma[idx - sw] + luma[idx + sw]
                    lapSum += lap
                    lapSqSum += lap * lap
                    lapCount++
                }
            }
            val lapMean = if (lapCount > 0) lapSum / lapCount else 0.0
            val lapVar = if (lapCount > 0) {
                ((lapSqSum / lapCount) - (lapMean * lapMean)).coerceAtLeast(0.0).toFloat()
            } else {
                0f
            }

            val isTooDark = mean < 44f
            val isOverexposed = mean > 228f || overexposedRatio > 0.35f
            val isBlurry = lapVar < blurThreshold

            // Composite quality score (0..100)
            val sharpNorm = (lapVar / (blurThreshold * 2.5f).coerceAtLeast(1f)).coerceIn(0f, 1f)
            val lightNorm = (1f - kotlin.math.abs(mean - 130f) / 130f).coerceIn(0f, 1f)
            val contrastNorm = (stdDev / 65f).coerceIn(0f, 1f)
            val composite = (sharpNorm * 55f + lightNorm * 25f + contrastNorm * 20f).coerceIn(0f, 100f)

            return FrameQualityMetrics(
                sharpnessLaplacian = lapVar,
                meanBrightness = mean,
                contrastStdDev = stdDev,
                overexposedRatio = overexposedRatio,
                isBlurry = isBlurry,
                isTooDark = isTooDark,
                isOverexposed = isOverexposed,
                compositeScore = composite
            )
        }
    }
}
