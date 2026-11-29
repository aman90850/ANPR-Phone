package com.example.anpr

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import com.example.domain.DeviceReportData
import com.example.domain.DeviceTier
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/**
 * Runs a lightweight (~1-3s) real on-device hardware + CV + ML Kit OCR benchmark:
 * - Reads CPU cores, device RAM (<=2GB forces LOW, 4GB -> MID, >=6GB allows HIGH), OS/model
 * - Generates a synthetic Indian license plate ("HR 26 DQ 5551")
 * - Measures 10 preprocessing/quality passes + 3 ML Kit OCR passes
 * - Assigns LOW / MID / HIGH adaptive tier
 */
object DeviceBenchmark {

    fun probeHardware(context: Context): HardwareSpecs {
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val ramGb = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val info = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(info)
            info.totalMem.toFloat() / (1024f * 1024f * 1024f)
        }.getOrDefault(4f)

        val androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        val model = listOf(Build.MANUFACTURER, Build.MODEL)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()
            .ifEmpty { "Android Device" }

        return HardwareSpecs(
            cpuCores = cores,
            ramGb = (ramGb * 10f).roundToInt() / 10f,
            androidVersion = androidVersion,
            deviceModel = model
        )
    }

    suspend fun runBenchmark(context: Context): DeviceReportData = withContext(Dispatchers.Default) {
        val hw = probeHardware(context)
        val syntheticPlate = createSyntheticIndianPlateBitmap()

        // 10 quality + preprocessing passes
        val detectStart = System.nanoTime()
        repeat(10) {
            FrameQualityGate.computeMetrics(syntheticPlate, 50f)
            val set = PlatePreprocessor.preprocess(syntheticPlate, DeviceTier.MID)
            set.recycleProcessed()
        }
        val avgDetectMs = ((System.nanoTime() - detectStart) / 1_000_000f) / 10f

        // 3 real ML Kit OCR passes
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val ocrStart = System.nanoTime()
        repeat(3) {
            runCatching {
                suspendCancellableCoroutine<String> { cont ->
                    val input = InputImage.fromBitmap(syntheticPlate, 0)
                    recognizer.process(input)
                        .addOnSuccessListener { result ->
                            if (cont.isActive) cont.resume(result.text)
                        }
                        .addOnFailureListener {
                            if (cont.isActive) cont.resume("")
                        }
                }
            }
        }
        val avgOcrMs = ((System.nanoTime() - ocrStart) / 1_000_000f) / 3f
        runCatching { recognizer.close() }
        syntheticPlate.recycle()

        // Assign tier combining deviceMemory rules + measured latency
        val tier = when {
            hw.ramGb <= 2.4f -> DeviceTier.LOW
            avgDetectMs > 55f || avgOcrMs > 240f -> DeviceTier.LOW
            hw.ramGb >= 5.5f && hw.cpuCores >= 6 && avgDetectMs < 24f && avgOcrMs < 115f -> DeviceTier.HIGH
            else -> DeviceTier.MID
        }

        DeviceReportData(
            benchmarkTier = tier,
            activeTier = tier,
            mlBackend = "ML Kit Bundled On-Device (NNAPI/CPU)",
            avgDetectMs = (avgDetectMs * 10f).roundToInt() / 10f,
            avgOcrMs = (avgOcrMs * 10f).roundToInt() / 10f,
            cpuCores = hw.cpuCores,
            ramGb = hw.ramGb,
            androidVersion = hw.androidVersion,
            deviceModel = hw.deviceModel,
            lastBenchmarkTimeMs = System.currentTimeMillis()
        )
    }

    private fun createSyntheticIndianPlateBitmap(): Bitmap {
        val bmp = Bitmap.createBitmap(380, 96, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 4f
        }
        canvas.drawRect(6f, 6f, 374f, 90f, borderPaint)

        val blueStrip = Paint().apply { color = Color.rgb(25, 65, 190) }
        canvas.drawRect(8f, 8f, 36f, 88f, blueStrip)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 44f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        canvas.drawText("HR 26 DQ 5551", 48f, 64f, textPaint)
        return bmp
    }
}

data class HardwareSpecs(
    val cpuCores: Int,
    val ramGb: Float,
    val androidVersion: String,
    val deviceModel: String
)
