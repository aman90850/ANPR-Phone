package com.example.anpr

import android.graphics.Bitmap
import android.graphics.Color
import com.example.domain.PlateCategory

/**
 * Classifies Indian license plate background color via interior HSV histogram:
 * - Yellow background -> Commercial (Transport)
 * - Green background  -> Electric Vehicle (EV)
 * - White background  -> Private (Non-Transport)
 */
object PlateColorClassifier {

    fun classify(plateCrop: Bitmap): PlateCategory {
        val w = plateCrop.width
        val h = plateCrop.height
        if (w < 8 || h < 4) return PlateCategory.PRIVATE

        // Sample central 70% band to avoid bumper/frame edges
        val startX = (w * 0.15f).toInt()
        val endX = (w * 0.85f).toInt().coerceAtLeast(startX + 1)
        val startY = (h * 0.15f).toInt()
        val endY = (h * 0.85f).toInt().coerceAtLeast(startY + 1)
        val stepX = ((endX - startX) / 24).coerceAtLeast(1)
        val stepY = ((endY - startY) / 10).coerceAtLeast(1)

        val hsv = FloatArray(3)
        var yellowVotes = 0
        var greenVotes = 0
        var whiteVotes = 0
        var totalSamples = 0

        var y = startY
        while (y < endY) {
            var x = startX
            while (x < endX) {
                val pixel = plateCrop.getPixel(x, y)
                Color.colorToHSV(pixel, hsv)
                val hue = hsv[0]
                val sat = hsv[1]
                val value = hsv[2]

                // Ignore dark character strokes (value < 0.25)
                if (value >= 0.28f) {
                    totalSamples++
                    when {
                        // Indian commercial yellow plate: Hue 36..68, moderate-high saturation
                        hue in 34f..68f && sat >= 0.34f && value >= 0.40f -> yellowVotes++
                        // Indian EV green plate: Hue 88..162, moderate-high saturation
                        hue in 86f..165f && sat >= 0.30f && value >= 0.28f -> greenVotes++
                        // White / light gray background: low saturation, high brightness
                        sat < 0.24f && value >= 0.45f -> whiteVotes++
                    }
                }
                x += stepX
            }
            y += stepY
        }

        if (totalSamples < 8) return PlateCategory.PRIVATE

        val yellowRatio = yellowVotes.toFloat() / totalSamples
        val greenRatio = greenVotes.toFloat() / totalSamples

        return when {
            greenRatio >= 0.26f && greenRatio > yellowRatio -> PlateCategory.EV
            yellowRatio >= 0.24f -> PlateCategory.COMMERCIAL
            else -> PlateCategory.PRIVATE
        }
    }
}
