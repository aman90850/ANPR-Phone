package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.AppSettings
import com.example.domain.DeviceTier
import com.example.domain.PerformanceMode
import com.example.domain.ScanMode
import com.example.domain.TierOverride
import com.example.domain.TimeFormat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.anprDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "vehicle_mapper_settings"
)

data class StoredBenchmarkProfile(
    val tier: DeviceTier,
    val avgDetectMs: Float,
    val avgOcrMs: Float,
    val timestampMs: Long
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val COOLDOWN_SECONDS = intPreferencesKey("cooldown_seconds")
        val SCAN_MODE = stringPreferencesKey("scan_mode")
        val BLUR_THRESHOLD = floatPreferencesKey("blur_threshold")
        val CONFIDENCE_OVERRIDE = intPreferencesKey("confidence_override")
        val TIME_FORMAT = stringPreferencesKey("time_format")
        val BEEP_ENABLED = booleanPreferencesKey("beep_enabled")
        val VIBRATE_ENABLED = booleanPreferencesKey("vibrate_enabled")
        val AUTO_TORCH_ENABLED = booleanPreferencesKey("auto_torch_enabled")
        val AUTO_ZOOM_ENABLED = booleanPreferencesKey("auto_zoom_enabled")
        val PERFORMANCE_MODE = stringPreferencesKey("performance_mode")
        val TIER_OVERRIDE = stringPreferencesKey("tier_override")
        val PREFERRED_CAMERA_ID = stringPreferencesKey("preferred_camera_id")
        val AUTO_CAPTURE_ENABLED = booleanPreferencesKey("auto_capture_enabled")
        val AUTO_START_SCANNING = booleanPreferencesKey("auto_start_scanning")
        val NEXT_SR_NO = intPreferencesKey("next_sr_no")
        val BENCHMARK_TIER = stringPreferencesKey("benchmark_tier")
        val BENCHMARK_DETECT_MS = floatPreferencesKey("benchmark_detect_ms")
        val BENCHMARK_OCR_MS = floatPreferencesKey("benchmark_ocr_ms")
        val BENCHMARK_TIMESTAMP = longPreferencesKey("benchmark_timestamp")
    }

    val settingsFlow: Flow<AppSettings> = context.anprDataStore.data.map { prefs ->
        AppSettings(
            cooldownSeconds = (prefs[Keys.COOLDOWN_SECONDS] ?: 20).coerceIn(3, 120),
            scanMode = runCatching {
                ScanMode.valueOf(prefs[Keys.SCAN_MODE] ?: ScanMode.FAST.name)
            }.getOrDefault(ScanMode.FAST),
            blurThreshold = (prefs[Keys.BLUR_THRESHOLD] ?: 55f).coerceIn(15f, 180f),
            confidenceThresholdOverride = (prefs[Keys.CONFIDENCE_OVERRIDE] ?: 0).coerceIn(0, 95),
            timeFormat = runCatching {
                TimeFormat.valueOf(prefs[Keys.TIME_FORMAT] ?: TimeFormat.H24.name)
            }.getOrDefault(TimeFormat.H24),
            beepEnabled = prefs[Keys.BEEP_ENABLED] ?: true,
            vibrateEnabled = prefs[Keys.VIBRATE_ENABLED] ?: true,
            autoTorchEnabled = prefs[Keys.AUTO_TORCH_ENABLED] ?: true,
            autoZoomEnabled = prefs[Keys.AUTO_ZOOM_ENABLED] ?: true,
            performanceMode = runCatching {
                PerformanceMode.valueOf(prefs[Keys.PERFORMANCE_MODE] ?: PerformanceMode.AUTO.name)
            }.getOrDefault(PerformanceMode.AUTO),
            tierOverride = runCatching {
                TierOverride.valueOf(prefs[Keys.TIER_OVERRIDE] ?: TierOverride.AUTO.name)
            }.getOrDefault(TierOverride.AUTO),
            preferredCameraId = prefs[Keys.PREFERRED_CAMERA_ID] ?: "",
            autoCaptureEnabled = prefs[Keys.AUTO_CAPTURE_ENABLED] ?: true,
            autoStartScanning = prefs[Keys.AUTO_START_SCANNING] ?: true
        )
    }

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val current = settingsFlow.first()
        val updated = transform(current)
        context.anprDataStore.edit { prefs ->
            prefs[Keys.COOLDOWN_SECONDS] = updated.cooldownSeconds.coerceIn(3, 120)
            prefs[Keys.SCAN_MODE] = updated.scanMode.name
            prefs[Keys.BLUR_THRESHOLD] = updated.blurThreshold.coerceIn(15f, 180f)
            prefs[Keys.CONFIDENCE_OVERRIDE] = updated.confidenceThresholdOverride.coerceIn(0, 95)
            prefs[Keys.TIME_FORMAT] = updated.timeFormat.name
            prefs[Keys.BEEP_ENABLED] = updated.beepEnabled
            prefs[Keys.VIBRATE_ENABLED] = updated.vibrateEnabled
            prefs[Keys.AUTO_TORCH_ENABLED] = updated.autoTorchEnabled
            prefs[Keys.AUTO_ZOOM_ENABLED] = updated.autoZoomEnabled
            prefs[Keys.PERFORMANCE_MODE] = updated.performanceMode.name
            prefs[Keys.TIER_OVERRIDE] = updated.tierOverride.name
            prefs[Keys.PREFERRED_CAMERA_ID] = updated.preferredCameraId.take(64)
            prefs[Keys.AUTO_CAPTURE_ENABLED] = updated.autoCaptureEnabled
            prefs[Keys.AUTO_START_SCANNING] = updated.autoStartScanning
        }
    }

    suspend fun savePreferredCameraId(cameraId: String) {
        context.anprDataStore.edit { prefs ->
            prefs[Keys.PREFERRED_CAMERA_ID] = cameraId.take(64)
        }
    }

    /**
     * Atomically allocates the next monotonic Sr. No., guaranteed to stay ahead of
     * existing database entries even after deletions or app restarts.
     */
    suspend fun allocateNextSrNo(currentMaxInDb: Int): Int {
        var allocated = 1
        context.anprDataStore.edit { prefs ->
            val storedNext = prefs[Keys.NEXT_SR_NO] ?: 1
            allocated = maxOf(storedNext, currentMaxInDb + 1)
            prefs[Keys.NEXT_SR_NO] = allocated + 1
        }
        return allocated
    }

    suspend fun resetSrNoCounter() {
        context.anprDataStore.edit { prefs ->
            prefs[Keys.NEXT_SR_NO] = 1
        }
    }

    suspend fun getStoredBenchmark(): StoredBenchmarkProfile? {
        val prefs = context.anprDataStore.data.first()
        val ts = prefs[Keys.BENCHMARK_TIMESTAMP] ?: return null
        if (ts <= 0L) return null
        val tier = runCatching {
            DeviceTier.valueOf(prefs[Keys.BENCHMARK_TIER] ?: DeviceTier.MID.name)
        }.getOrDefault(DeviceTier.MID)
        return StoredBenchmarkProfile(
            tier = tier,
            avgDetectMs = prefs[Keys.BENCHMARK_DETECT_MS] ?: 35f,
            avgOcrMs = prefs[Keys.BENCHMARK_OCR_MS] ?: 80f,
            timestampMs = ts
        )
    }

    suspend fun saveBenchmarkProfile(profile: StoredBenchmarkProfile) {
        context.anprDataStore.edit { prefs ->
            prefs[Keys.BENCHMARK_TIER] = profile.tier.name
            prefs[Keys.BENCHMARK_DETECT_MS] = profile.avgDetectMs
            prefs[Keys.BENCHMARK_OCR_MS] = profile.avgOcrMs
            prefs[Keys.BENCHMARK_TIMESTAMP] = profile.timestampMs
        }
    }
}
