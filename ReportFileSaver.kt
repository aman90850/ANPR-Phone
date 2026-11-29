package com.example.system

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.data.VehicleLogEntity
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream

/**
 * Android-side helpers for the Reports portal downloads.
 */
object ReportFileSaver {

    const val DOWNLOAD_SUBFOLDER = "VehicleMapper"

    /**
     * Loads a log's plate crop, downscaled to <= 300px wide, for embedding in the Excel report.
     * Returns null when the log has no saved plate image.
     */
    fun loadExcelPlateImage(log: VehicleLogEntity): ExportImage? {
        val file = log.thumbnailPath?.let { File(it) }?.takeIf { it.isFile && it.length() > 0 } ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 300) sample *= 2
        val decoded = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample }
        ) ?: return null

        val scaled = if (decoded.width > 300) {
            val h = (decoded.height * (300f / decoded.width)).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(decoded, 300, h, true)
        } else {
            decoded
        }
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
        val result = ExportImage(out.toByteArray(), scaled.width, scaled.height)
        if (scaled !== decoded) scaled.recycle()
        decoded.recycle()
        return result
    }

    /**
     * Saves straight into the public Downloads/VehicleMapper folder (Android 10+, no permission needed).
     * Returns a user-readable location, or null on Android 9 and below (caller then uses the file picker).
     */
    fun saveToDownloads(
        context: Context,
        fileName: String,
        mime: String,
        writer: (OutputStream) -> Unit
    ): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$DOWNLOAD_SUBFOLDER")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Could not create file in Downloads")
        try {
            resolver.openOutputStream(uri)?.use { writer(it) }
                ?: throw IllegalStateException("Could not open Downloads file")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
        return "Downloads/$DOWNLOAD_SUBFOLDER/$fileName"
    }
}
