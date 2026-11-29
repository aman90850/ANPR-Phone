package com.example.system

import com.example.data.VehicleLogEntity
import com.example.domain.TimeFormat
import com.example.domain.VehicleMapperClass
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Builds the "Images ZIP" download:
 *
 * ```
 * Vehicle_Mapper_Report_2026-11-29.xlsx        (optional, same report as the Excel button)
 * index.csv                                    (one row per vehicle, matches the Excel "Image File" column)
 * C4/Private/0001_UP16AB1234_plate.jpg
 * C4/Private/0001_UP16AB1234_vehicle.jpg
 * C7/Commercial/0002_HR55K9087_plate.jpg
 * ...
 * ```
 */
object ImagesZipExporter {

    const val MIME_ZIP = "application/zip"

    enum class ImageKind(val suffix: String) { PLATE("plate"), VEHICLE("vehicle") }

    fun defaultFileName(nowMillis: Long = System.currentTimeMillis()): String {
        val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMillis))
        return "Vehicle_Mapper_Images_$dateStr.zip"
    }

    /** Folder path of an image inside the ZIP: `<ClassCode>/<Plate Type>/<SrNo>_<PLATE>_<kind>.jpg`. */
    fun zipImagePath(log: VehicleLogEntity, kind: ImageKind): String {
        val classFolder = safeName(log.mapperClassCode).ifEmpty { "Unclassified" }
        val categoryFolder = log.plateCategoryEnum().displayName
        val plate = safeName(log.vehicleNumber.replace(" ", "")).ifEmpty { "UNKNOWN" }
        val sr = log.srNo.toString().padStart(4, '0')
        return "$classFolder/$categoryFolder/${sr}_${plate}_${kind.suffix}.jpg"
    }

    fun writeZip(
        outputStream: OutputStream,
        logs: List<VehicleLogEntity>,
        classes: List<VehicleMapperClass>,
        timeFormat: TimeFormat,
        includeExcel: Boolean,
        excelImageLoader: ((VehicleLogEntity) -> ExportImage?)?
    ): Int {
        var imageCount = 0
        ZipOutputStream(outputStream).use { zip ->
            val usedPaths = HashSet<String>()
            for (log in logs) {
                for ((kind, path) in listOf(
                    ImageKind.PLATE to log.thumbnailPath,
                    ImageKind.VEHICLE to log.vehicleImagePath
                )) {
                    val file = path?.let { File(it) }?.takeIf { it.isFile && it.length() > 0 } ?: continue
                    val entryName = zipImagePath(log, kind)
                    if (!usedPaths.add(entryName)) continue
                    zip.putNextEntry(ZipEntry(entryName).apply { time = log.timestampMillis })
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                    imageCount++
                }
            }

            zip.putNextEntry(ZipEntry("index.csv"))
            zip.write(buildIndexCsv(logs, timeFormat).toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            if (includeExcel) {
                zip.putNextEntry(ZipEntry(ExcelExporter.defaultFileName()))
                // writeWorkbook closes the stream it is given, so write into a buffer first
                val buffer = java.io.ByteArrayOutputStream()
                ExcelExporter.writeWorkbook(buffer, logs, classes, timeFormat, excelImageLoader)
                zip.write(buffer.toByteArray())
                zip.closeEntry()
            }
        }
        return imageCount
    }

    private fun buildIndexCsv(logs: List<VehicleLogEntity>, timeFormat: TimeFormat): String = buildString {
        append('﻿') // BOM so Excel opens UTF-8 correctly
        append("Sr. No.,Date,Time,Vehicle Number,Class Code,Mapper Class,Plate Type,Confidence %,Status,Plate Image,Vehicle Image\r\n")
        for (log in logs) {
            val cells = listOf(
                log.srNo.toString(),
                log.date,
                ExcelExporter.formatLogTime(log.time24, timeFormat),
                log.vehicleNumber,
                log.mapperClassCode,
                log.mapperClassName,
                log.plateCategoryEnum().displayName,
                log.confidence.toString(),
                if (log.needsVerify) "Verify" else "Verified",
                if (log.thumbnailPath != null) zipImagePath(log, ImageKind.PLATE) else "",
                if (log.vehicleImagePath != null) zipImagePath(log, ImageKind.VEHICLE) else ""
            )
            append(cells.joinToString(",") { csvCell(it) }).append("\r\n")
        }
    }

    private fun csvCell(raw: String): String {
        val v = if (raw.isNotEmpty() && raw[0] in "=+-@") "'$raw" else raw
        return if (v.any { it == ',' || it == '"' || it == '\n' }) "\"" + v.replace("\"", "\"\"") + "\"" else v
    }

    private fun safeName(raw: String): String =
        raw.uppercase(Locale.US).replace(Regex("[^A-Z0-9_-]"), "")
}
