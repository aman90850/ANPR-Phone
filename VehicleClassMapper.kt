package com.example.anpr

import android.graphics.RectF
import com.example.domain.PlateCategory
import com.example.domain.VehicleMapperClass
import java.util.Locale

/**
 * Auto-assigns Indian toll/traffic survey Vehicle Mapper Class from:
 * - ML Kit object classification label (if available)
 * - Normalized vehicle bounding-box geometry (width/height aspect ratio & frame coverage)
 * - Detected license plate category (White = Private, Yellow = Commercial, Green = EV)
 */
object VehicleClassMapper {

    fun inferClassCode(
        detectedLabel: String,
        normalizedBox: RectF?,
        plateCategory: PlateCategory,
        availableClasses: List<VehicleMapperClass>
    ): String {
        val label = detectedLabel.lowercase(Locale.US)
        val area = normalizedBox?.let { it.width() * it.height() } ?: 0.12f
        val aspect = normalizedBox?.let {
            if (it.height() > 0.01f) it.width() / it.height() else 1.4f
        } ?: 1.4f

        val inferred = when {
            label.contains("bus") -> "C7"
            label.contains("truck") -> when {
                area > 0.52f && aspect > 1.75f -> "C11"
                area > 0.42f -> "C10"
                area > 0.28f -> "C7"
                else -> "C5"
            }
            label.contains("van") || label.contains("tempo") -> {
                if (plateCategory == PlateCategory.COMMERCIAL) "C5" else "C4"
            }
            plateCategory == PlateCategory.COMMERCIAL -> when {
                area > 0.56f && aspect > 1.85f -> "C12"
                area > 0.46f && aspect > 1.65f -> "C11"
                area > 0.36f -> "C10"
                area > 0.25f -> "C7"
                area > 0.15f -> "C5"
                else -> "C4" // Commercial yellow cab / taxi
            }
            // Private (White) or EV (Green) passenger vehicle
            else -> "C4"
        }

        // Ensure inferred code exists in available classes (fallback to first class)
        return if (availableClasses.any { it.code == inferred }) {
            inferred
        } else {
            availableClasses.firstOrNull()?.code ?: "C4"
        }
    }
}
