package com.example.data

import android.content.Context
import android.graphics.Bitmap
import com.example.domain.DefaultVehicleClasses
import com.example.domain.PlateCategory
import com.example.domain.VehicleMapperClass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class VehicleRepository(
    private val context: Context,
    private val logDao: VehicleLogDao,
    private val classDao: VehicleClassDao,
    private val settingsRepository: SettingsRepository
) {
    val allLogs: Flow<List<VehicleLogEntity>> = logDao.observeAllLogs()

    val allClasses: Flow<List<VehicleMapperClass>> = classDao.observeAllClasses().map { list ->
        if (list.isEmpty()) DefaultVehicleClasses.ALL else list.map { it.toDomain() }
    }

    suspend fun ensureDefaultClassesSeeded() = withContext(Dispatchers.IO) {
        if (classDao.getClassCount() == 0) {
            val defaults = DefaultVehicleClasses.ALL.mapIndexed { index, cls ->
                CustomClassEntity(
                    code = cls.code,
                    shortLabel = cls.shortLabel,
                    fullName = cls.fullName,
                    description = cls.description,
                    isCustom = false,
                    sortOrder = index
                )
            }
            classDao.insertAllIgnore(defaults)
        }
    }

    suspend fun getExistingLogCount(): Int = withContext(Dispatchers.IO) {
        logDao.getLogCount()
    }

    suspend fun getAllLogsAscending(): List<VehicleLogEntity> = withContext(Dispatchers.IO) {
        logDao.getAllLogsAscending()
    }

    suspend fun addVehicleLog(
        vehicleNumber: String,
        mapperClass: VehicleMapperClass,
        plateCategory: PlateCategory,
        confidence: Int,
        needsVerify: Boolean,
        thumbnailBitmap: Bitmap?,
        jpegQuality: Int,
        timestampMillis: Long = System.currentTimeMillis()
    ): VehicleLogEntity = withContext(Dispatchers.IO) {
        val sanitizedPlate = vehicleNumber.trim().uppercase(Locale.US).take(20)
        val maxInDb = logDao.getMaxSrNo()
        val srNo = settingsRepository.allocateNextSrNo(maxInDb)

        val dateFormat = SimpleDateFormat("dd-MM-yyyy", Locale.US)
        val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
        val now = Date(timestampMillis)

        val thumbPath = thumbnailBitmap?.let { bmp ->
            saveThumbnailCapped(bmp, srNo, timestampMillis, jpegQuality)
        }

        val entity = VehicleLogEntity(
            srNo = srNo,
            date = dateFormat.format(now),
            time24 = timeFormat.format(now),
            timestampMillis = timestampMillis,
            vehicleNumber = sanitizedPlate,
            mapperClassCode = mapperClass.code,
            mapperClassName = mapperClass.fullName,
            plateCategory = plateCategory.name,
            confidence = confidence.coerceIn(0, 100),
            needsVerify = needsVerify,
            thumbnailPath = thumbPath
        )
        val rowId = logDao.insertLog(entity)
        entity.copy(id = rowId)
    }

    suspend fun updateVehicleLog(entry: VehicleLogEntity) = withContext(Dispatchers.IO) {
        val sanitized = entry.copy(
            vehicleNumber = entry.vehicleNumber.trim().uppercase(Locale.US).take(20),
            confidence = entry.confidence.coerceIn(0, 100)
        )
        logDao.updateLog(sanitized)
    }

    suspend fun deleteLogById(id: Long) = withContext(Dispatchers.IO) {
        val thumbPath = logDao.getThumbnailPath(id)
        logDao.deleteById(id)
        if (!thumbPath.isNullOrBlank()) {
            runCatching { File(thumbPath).delete() }
        }
    }

    suspend fun clearAllLogs() = withContext(Dispatchers.IO) {
        val paths = logDao.getAllThumbnailPaths()
        logDao.clearAllLogs()
        settingsRepository.resetSrNoCounter()
        paths.forEach { path -> runCatching { File(path).delete() } }
    }

    suspend fun upsertCustomClass(
        code: String,
        shortLabel: String,
        fullName: String,
        description: String
    ) = withContext(Dispatchers.IO) {
        val cleanCode = code.trim().uppercase(Locale.US).replace(Regex("[^A-Z0-9_-]"), "").take(8)
        if (cleanCode.isEmpty()) return@withContext
        val cleanShort = shortLabel.trim().take(20).ifEmpty { cleanCode }
        val cleanFull = fullName.trim().take(64).ifEmpty { "$cleanShort ($cleanCode)" }
        val cleanDesc = description.trim().take(96)
        classDao.upsertClass(
            CustomClassEntity(
                code = cleanCode,
                shortLabel = cleanShort,
                fullName = cleanFull,
                description = cleanDesc,
                isCustom = true,
                sortOrder = 200
            )
        )
    }

    suspend fun deleteCustomClass(code: String) = withContext(Dispatchers.IO) {
        classDao.deleteCustomClass(code)
    }

    /**
     * Scales thumbnail to max 160px wide to keep disk and memory overhead tiny
     * across multi-hour traffic logging sessions.
     */
    private fun saveThumbnailCapped(
        source: Bitmap,
        srNo: Int,
        timestampMillis: Long,
        jpegQuality: Int
    ): String? {
        return runCatching {
            val dir = File(context.filesDir, "thumbnails").apply { mkdirs() }
            val maxWidth = 160
            val scaled = if (source.width > maxWidth && source.width > 0 && source.height > 0) {
                val scale = maxWidth.toFloat() / source.width.toFloat()
                val newHeight = (source.height * scale).toInt().coerceAtLeast(24)
                Bitmap.createScaledBitmap(source, maxWidth, newHeight, true)
            } else {
                source
            }
            val file = File(dir, "plate_${srNo}_${timestampMillis}.jpg")
            FileOutputStream(file).use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(50, 90), out)
            }
            if (scaled !== source) {
                scaled.recycle()
            }
            file.absolutePath
        }.getOrNull()
    }
}
