package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.domain.PlateCategory
import com.example.domain.VehicleMapperClass

@Entity(tableName = "vehicle_logs")
data class VehicleLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val srNo: Int,
    val date: String,           // DD-MM-YYYY
    val time24: String,         // HH:MM:SS
    val timestampMillis: Long,
    val vehicleNumber: String,
    val mapperClassCode: String,
    val mapperClassName: String,
    val plateCategory: String,  // PRIVATE / COMMERCIAL / EV
    val confidence: Int,        // 0..100
    val needsVerify: Boolean,
    val thumbnailPath: String? = null,      // Cropped number-plate image (up to 640px wide)
    val vehicleImagePath: String? = null    // Cropped vehicle image around the plate (up to 960px wide)
) {
    fun plateCategoryEnum(): PlateCategory = PlateCategory.fromString(plateCategory)
}

@Entity(tableName = "vehicle_classes")
data class CustomClassEntity(
    @PrimaryKey val code: String,
    val shortLabel: String,
    val fullName: String,
    val description: String,
    val isCustom: Boolean = true,
    val sortOrder: Int = 100
) {
    fun toDomain(): VehicleMapperClass = VehicleMapperClass(
        code = code,
        shortLabel = shortLabel,
        fullName = fullName,
        description = description,
        isCustom = isCustom
    )
}
