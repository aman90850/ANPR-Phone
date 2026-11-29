package com.example.anpr

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import com.example.domain.DeviceTier
import kotlin.math.abs

data class PreprocessedPlateSet(
    val colorCrop: Bitmap,          // Original color crop (used for plate color + thumbnail)
    val enhancedPrimary: Bitmap,    // Upscaled, denoised, contrast-enhanced bitmap for OCR
    val enhancedInverted: Bitmap?,  // Optional inverted pass for HIGH tier dual OCR
    val sharpnessScore: Float
) {
    fun recycleProcessed() {
        if (!enhancedPrimary.isRecycled && enhancedPrimary !== colorCrop) {
            enhancedPrimary.recycle()
        }
        if (enhancedInverted != null && !enhancedInverted.isRecycled && enhancedInverted !== colorCrop) {
            enhancedInverted.recycle()
        }
    }
}

/**
 * Extracts lower-center vehicle plate ROI, refines bounds using Sobel vertical-edge density,
 * upscales to >= 280-360px wide, and applies tier-adaptive image enhancement:
 * - LOW:  Upscale + Grayscale + Otsu contrast stretch
 * - MID:  + Tile CLAHE + 3x3 Median Denoise + Unsharp Mask
 * - HIGH: + Mild Deskew + Dual Normal & Inverted OCR variant
 */
object PlatePreprocessor {

    /**
     * Crops the lower-center license plate region from a vehicle bounding box
     * and refines the tight band via vertical edge energy projection.
     */
    fun extractPlateRoi(frame: Bitmap, vehicleBox: Rect): Bitmap {
        val fw = frame.width
        val fh = frame.height
        val bw = vehicleBox.width().coerceAtLeast(16)
        val bh = vehicleBox.height().coerceAtLeast(16)

        // Lower-center ROI (y: 42%..95%, x: 10%..90%) with safety clamp
        val left = (vehicleBox.left + bw * 0.08f).toInt().coerceIn(0, fw - 2)
        val top = (vehicleBox.top + bh * 0.40f).toInt().coerceIn(0, fh - 2)
        val right = (vehicleBox.left + bw * 0.92f).toInt().coerceIn(left + 2, fw)
        val bottom = (vehicleBox.top + bh * 0.96f).toInt().coerceIn(top + 2, fh)

        val coarse = Bitmap.createBitmap(frame, left, top, right - left, bottom - top)
        val refined = refineByEdgeEnergy(coarse)
        if (refined !== coarse) {
            coarse.recycle()
        }
        return refined
    }

    /**
     * Refines a coarse vehicle-lower ROI around the horizontal band with maximum
     * vertical-edge density (characteristic of alphanumeric plate characters).
     */
    private fun refineByEdgeEnergy(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        if (w < 60 || h < 36) return src

        val sampleW = 120.coerceAtMost(w)
        val sampleH = ((h.toFloat() / w) * sampleW).toInt().coerceIn(20, 96)
        val small = Bitmap.createScaledBitmap(src, sampleW, sampleH, false)
        val px = IntArray(sampleW * sampleH)
        small.getPixels(px, 0, sampleW, 0, 0, sampleW, sampleH)
        small.recycle()

        val rowEnergy = FloatArray(sampleH)
        for (y in 0 until sampleH) {
            var energy = 0f
            val base = y * sampleW
            for (x in 1 until sampleW - 1) {
                val pL = px[base + x - 1]
                val pR = px[base + x + 1]
                val lumaL = ((pL shr 16) and 0xFF) * 0.3f + ((pL shr 8) and 0xFF) * 0.59f + (pL and 0xFF) * 0.11f
                val lumaR = ((pR shr 16) and 0xFF) * 0.3f + ((pR shr 8) and 0xFF) * 0.59f + (pR and 0xFF) * 0.11f
                energy += abs(lumaR - lumaL)
            }
            rowEnergy[y] = energy / sampleW
        }

        // Sliding window covering ~45% of coarse height to isolate plate strip
        val winH = (sampleH * 0.48f).toInt().coerceIn(8, sampleH)
        var bestStart = 0
        var bestSum = -1f
        for (start in 0..(sampleH - winH)) {
            var s = 0f
            for (k in 0 until winH) s += rowEnergy[start + k]
            if (s > bestSum) {
                bestSum = s
                bestStart = start
            }
        }

        // Only refine if strong edge concentration is present
        if (bestSum <= 0f) return src
        val padRows = (winH * 0.18f).toInt()
        val y0Ratio = ((bestStart - padRows).coerceAtLeast(0)).toFloat() / sampleH
        val y1Ratio = ((bestStart + winH + padRows).coerceAtMost(sampleH)).toFloat() / sampleH

        val cropTop = (y0Ratio * h).toInt().coerceIn(0, h - 8)
        val cropBottom = (y1Ratio * h).toInt().coerceIn(cropTop + 8, h)
        val cropH = cropBottom - cropTop
        if (cropH < 16 || cropH >= h - 4) return src

        return Bitmap.createBitmap(src, 0, cropTop, w, cropH)
    }

    /**
     * Runs tier-adaptive preprocessing on a plate ROI crop.
     */
    fun preprocess(colorCrop: Bitmap, tier: DeviceTier): PreprocessedPlateSet {
        // 1. Upscale to target minimum width for reliable small-character OCR
        val targetMinW = tier.minUpscaleWidth
        val upscaled = if (colorCrop.width < targetMinW && colorCrop.width > 0 && colorCrop.height > 0) {
            val scale = targetMinW.toFloat() / colorCrop.width.toFloat()
            val newH = (colorCrop.height * scale).toInt().coerceIn(48, 360)
            Bitmap.createScaledBitmap(colorCrop, targetMinW, newH, true)
        } else if (colorCrop.width > 640) {
            val scale = 640f / colorCrop.width.toFloat()
            val newH = (colorCrop.height * scale).toInt().coerceIn(48, 360)
            Bitmap.createScaledBitmap(colorCrop, 640, newH, true)
        } else {
            colorCrop.copy(Bitmap.Config.ARGB_8888, false)
        }

        val w = upscaled.width
        val h = upscaled.height
        val pixels = IntArray(w * h)
        upscaled.getPixels(pixels, 0, w, 0, 0, w, h)
        upscaled.recycle()

        // 2. Grayscale luma buffer
        val gray = IntArray(w * h)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            gray[i] = (0.299f * r + 0.587f * g + 0.114f * b).toInt().coerceIn(0, 255)
        }

        // 3. Contrast enhancement: Tile CLAHE-inspired local normalization on MID/HIGH, or global contrast stretch on LOW
        val contrasted = if (tier.useClaheAndDenoise) {
            applyLocalContrastClahe(gray, w, h)
        } else {
            applyOtsuContrastStretch(gray)
        }

        // 4. Light 3x3 median denoise + unsharp mask on MID/HIGH
        val cleaned = if (tier.useClaheAndDenoise) {
            val denoised = applyMedian3x3(contrasted, w, h)
            applyUnsharpMask(denoised, w, h, amount = 0.65f)
        } else {
            contrasted
        }

        // Build primary grayscale ARGB bitmap
        val outPixels = IntArray(w * h)
        for (i in cleaned.indices) {
            val v = cleaned[i].coerceIn(0, 255)
            outPixels[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        var primary = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        primary.setPixels(outPixels, 0, w, 0, 0, w, h)

        // 5. Mild deskew on HIGH tier
        if (tier.useDeskewAndDualOcr) {
            val deskewAngle = estimateMildSkewDegrees(cleaned, w, h)
            if (abs(deskewAngle) >= 1.2f) {
                val matrix = Matrix().apply { postRotate(-deskewAngle) }
                val rotated = Bitmap.createBitmap(primary, 0, 0, w, h, matrix, true)
                primary.recycle()
                primary = rotated
            }
        }

        // 6. Dual inverted OCR variant on HIGH tier (helps with white-on-green EV / night headlight glare)
        val inverted: Bitmap? = if (tier.useDeskewAndDualOcr) {
            val invPixels = IntArray(primary.width * primary.height)
            primary.getPixels(invPixels, 0, primary.width, 0, 0, primary.width, primary.height)
            for (i in invPixels.indices) {
                val v = 255 - (invPixels[i] and 0xFF)
                invPixels[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
            Bitmap.createBitmap(primary.width, primary.height, Bitmap.Config.ARGB_8888).apply {
                setPixels(invPixels, 0, width, 0, 0, width, height)
            }
        } else {
            null
        }

        val sharpness = FrameQualityGate.computeMetrics(primary, 50f).sharpnessLaplacian
        return PreprocessedPlateSet(
            colorCrop = colorCrop,
            enhancedPrimary = primary,
            enhancedInverted = inverted,
            sharpnessScore = sharpness
        )
    }

    /**
     * Global Otsu-anchored contrast stretch (fast for LOW tier devices).
     */
    private fun applyOtsuContrastStretch(gray: IntArray): IntArray {
        val hist = IntArray(256)
        for (v in gray) hist[v]++
        val total = gray.size
        var sum = 0L
        for (t in 0..255) sum += t * hist[t].toLong()

        var sumB = 0L
        var wB = 0
        var maxVar = -1.0
        var threshold = 128
        for (t in 0..255) {
            wB += hist[t]
            if (wB == 0) continue
            val wF = total - wB
            if (wF == 0) break
            sumB += t * hist[t].toLong()
            val mB = sumB.toDouble() / wB
            val mF = (sum - sumB).toDouble() / wF
            val between = wB.toDouble() * wF.toDouble() * (mB - mF) * (mB - mF)
            if (between > maxVar) {
                maxVar = between
                threshold = t
            }
        }

        // Soft S-curve around Otsu threshold to preserve anti-aliased edges for ML Kit
        val out = IntArray(gray.size)
        for (i in gray.indices) {
            val delta = gray[i] - threshold
            out[i] = (128 + (delta * 1.65f)).toInt().coerceIn(0, 255)
        }
        return out
    }

    /**
     * Lightweight 4x2 tile-based CLAHE (clip-limited adaptive histogram equalization)
     * that handles uneven shadows across plates in harsh sunlight.
     */
    private fun applyLocalContrastClahe(gray: IntArray, w: Int, h: Int): IntArray {
        val tilesX = 4
        val tilesY = 2
        val tileW = (w / tilesX).coerceAtLeast(16)
        val tileH = (h / tilesY).coerceAtLeast(16)
        val luts = Array(tilesY) { Array(tilesX) { IntArray(256) } }

        for (ty in 0 until tilesY) {
            val y0 = ty * tileH
            val y1 = if (ty == tilesY - 1) h else (y0 + tileH).coerceAtMost(h)
            for (tx in 0 until tilesX) {
                val x0 = tx * tileW
                val x1 = if (tx == tilesX - 1) w else (x0 + tileW).coerceAtMost(w)
                val hist = IntArray(256)
                var count = 0
                for (y in y0 until y1) {
                    val row = y * w
                    for (x in x0 until x1) {
                        hist[gray[row + x]]++
                        count++
                    }
                }
                if (count == 0) continue
                val clipLimit = ((count / 256f) * 2.5f).toInt().coerceAtLeast(2)
                var excess = 0
                for (i in 0..255) {
                    if (hist[i] > clipLimit) {
                        excess += hist[i] - clipLimit
                        hist[i] = clipLimit
                    }
                }
                val redist = excess / 256
                var cdf = 0
                val lut = luts[ty][tx]
                for (i in 0..255) {
                    cdf += hist[i] + redist
                    lut[i] = ((cdf * 255L) / count).toInt().coerceIn(0, 255)
                }
            }
        }

        val out = IntArray(gray.size)
        for (y in 0 until h) {
            val ty = (y / tileH).coerceIn(0, tilesY - 1)
            val row = y * w
            for (x in 0 until w) {
                val tx = (x / tileW).coerceIn(0, tilesX - 1)
                val orig = gray[row + x]
                // Blend 65% CLAHE + 35% original to avoid amplifying sensor grain
                out[row + x] = ((luts[ty][tx][orig] * 65 + orig * 35) / 100).coerceIn(0, 255)
            }
        }
        return out
    }

    private fun applyMedian3x3(src: IntArray, w: Int, h: Int): IntArray {
        val out = src.copyOf()
        val window = IntArray(9)
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                window[0] = src[row - w + x - 1]
                window[1] = src[row - w + x]
                window[2] = src[row - w + x + 1]
                window[3] = src[row + x - 1]
                window[4] = src[row + x]
                window[5] = src[row + x + 1]
                window[6] = src[row + w + x - 1]
                window[7] = src[row + w + x]
                window[8] = src[row + w + x + 1]
                window.sort()
                out[row + x] = window[4]
            }
        }
        return out
    }

    private fun applyUnsharpMask(src: IntArray, w: Int, h: Int, amount: Float): IntArray {
        val out = src.copyOf()
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val blur = (
                    src[row - w + x] +
                        src[row + x - 1] + src[row + x] * 4 + src[row + x + 1] +
                        src[row + w + x]
                    ) / 8
                val sharpened = src[row + x] + ((src[row + x] - blur) * amount).toInt()
                out[row + x] = sharpened.coerceIn(0, 255)
            }
        }
        return out
    }

    /**
     * Estimates mild plate tilt (-6..+6 deg) by testing horizontal projection variance.
     */
    private fun estimateMildSkewDegrees(gray: IntArray, w: Int, h: Int): Float {
        if (w < 80 || h < 24) return 0f
        var bestAngle = 0f
        var bestVariance = -1.0
        val angles = floatArrayOf(-5f, -3f, -1.5f, 0f, 1.5f, 3f, 5f)
        val cx = w / 2f
        val cy = h / 2f

        for (deg in angles) {
            val rad = Math.toRadians(deg.toDouble())
            val sinA = kotlin.math.sin(rad).toFloat()
            val cosA = kotlin.math.cos(rad).toFloat()
            val proj = DoubleArray(h)
            val counts = IntArray(h)

            var y = 0
            while (y < h) {
                val dy = y - cy
                var x = 0
                while (x < w) {
                    val dx = x - cx
                    val ry = (dy * cosA - dx * sinA + cy).toInt()
                    if (ry in 0 until h) {
                        proj[ry] += gray[y * w + x]
                        counts[ry]++
                    }
                    x += 3
                }
                y += 2
            }

            var mean = 0.0
            var validRows = 0
            for (r in 0 until h) {
                if (counts[r] > 0) {
                    proj[r] /= counts[r]
                    mean += proj[r]
                    validRows++
                }
            }
            if (validRows == 0) continue
            mean /= validRows
            var variance = 0.0
            for (r in 0 until h) {
                if (counts[r] > 0) {
                    val diff = proj[r] - mean
                    variance += diff * diff
                }
            }
            if (variance > bestVariance) {
                bestVariance = variance
                bestAngle = deg
            }
        }
        return bestAngle
    }
}
