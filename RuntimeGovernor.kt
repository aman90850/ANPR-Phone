package com.example.anpr

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import com.example.domain.DeviceTier
import com.example.domain.PerformanceMode
import com.example.domain.TierOverride

data class GovernorSnapshot(
    val activeTier: DeviceTier,
    val rollingAvgLatencyMs: Float,
    val realFps: Float,
    val droppedFrames: Int,
    val batteryLevel: Int,
    val isCharging: Boolean,
    val isWarm: Boolean,
    val intervalMultiplier: Float
)

/**
 * Dynamic thermal/battery/latency runtime governor with >= 10s hysteresis:
 * - Latency > 90ms sustained for 3s -> step DOWN one tier
 * - Latency < 45ms sustained for 10s -> step UP one tier (up to benchmark ceiling)
 * - Thermal throttling (PowerManager thermal status >= MODERATE or sustained creep) -> step down & signal warm hint
 * - Low battery (<20% or not charging <30%) -> cap at MID & lengthen scan interval
 */
class RuntimeGovernor(private val context: Context) {

    private var ceilingTier: DeviceTier = DeviceTier.MID
    private var activeTier: DeviceTier = DeviceTier.MID

    private val latencyWindow = ArrayDeque<Float>(24)
    private val frameTimestamps = ArrayDeque<Long>(30)
    private var droppedFrames = 0

    private var highLatencyStartMs = 0L
    private var lowLatencyStartMs = 0L
    private var lastTierChangeMs = 0L
    private var thermalCreepDetected = false

    companion object {
        private const val BUDGET_MS = 90f
        private const val STEP_DOWN_SUSTAIN_MS = 3_000L
        private const val STEP_UP_SUSTAIN_MS = 10_000L
        private const val HYSTERESIS_COOLDOWN_MS = 10_000L
    }

    @Synchronized
    fun configureBaseline(benchmarkTier: DeviceTier) {
        ceilingTier = benchmarkTier
        activeTier = benchmarkTier
        lastTierChangeMs = System.currentTimeMillis()
    }

    @Synchronized
    fun recordDroppedFrame() {
        droppedFrames++
    }

    @Synchronized
    fun recordFrameLatency(
        latencyMs: Float,
        performanceMode: PerformanceMode,
        tierOverride: TierOverride,
        nowMs: Long = System.currentTimeMillis()
    ): GovernorSnapshot {
        if (latencyWindow.size >= 20) latencyWindow.removeFirst()
        latencyWindow.addLast(latencyMs)

        if (frameTimestamps.size >= 24) frameTimestamps.removeFirst()
        frameTimestamps.addLast(nowMs)

        val avgLatency = if (latencyWindow.isNotEmpty()) {
            latencyWindow.sum() / latencyWindow.size
        } else {
            0f
        }

        val realFps = if (frameTimestamps.size >= 2) {
            val spanMs = (frameTimestamps.last() - frameTimestamps.first()).coerceAtLeast(1L)
            ((frameTimestamps.size - 1) * 1000f) / spanMs
        } else {
            0f
        }

        val (batteryPct, isCharging) = readBatteryState()
        val systemThermalWarm = readSystemThermalWarm()

        // Determine manual overrides first
        val manualTier = when (tierOverride) {
            TierOverride.LOW -> DeviceTier.LOW
            TierOverride.MID -> DeviceTier.MID
            TierOverride.HIGH -> DeviceTier.HIGH
            TierOverride.AUTO -> null
        }

        val modeCap = when (performanceMode) {
            PerformanceMode.BATTERY_SAVER -> DeviceTier.LOW
            PerformanceMode.BALANCED -> DeviceTier.MID
            PerformanceMode.MAX_ACCURACY -> DeviceTier.HIGH
            PerformanceMode.AUTO -> ceilingTier
        }

        val lowBatteryCap = if (batteryPct < 20 || (!isCharging && batteryPct < 30)) {
            DeviceTier.MID
        } else {
            DeviceTier.HIGH
        }

        if (manualTier != null) {
            activeTier = manualTier
        } else if (performanceMode == PerformanceMode.MAX_ACCURACY) {
            activeTier = DeviceTier.HIGH
        } else {
            val effectiveCeiling = minOf(modeCap, lowBatteryCap, DeviceTier.HIGH)
            if (activeTier > effectiveCeiling) {
                activeTier = effectiveCeiling
                lastTierChangeMs = nowMs
            }

            val canChange = (nowMs - lastTierChangeMs) >= HYSTERESIS_COOLDOWN_MS

            // High latency or OS thermal throttling -> step down after 3s
            if (avgLatency > BUDGET_MS || systemThermalWarm) {
                lowLatencyStartMs = 0L
                if (highLatencyStartMs == 0L) highLatencyStartMs = nowMs
                if (canChange && (nowMs - highLatencyStartMs) >= STEP_DOWN_SUSTAIN_MS) {
                    val next = activeTier.stepDown()
                    if (next != activeTier) {
                        activeTier = next
                        lastTierChangeMs = nowMs
                        thermalCreepDetected = true
                    }
                    highLatencyStartMs = 0L
                }
            } else if (avgLatency < (BUDGET_MS * 0.5f) && !systemThermalWarm) {
                highLatencyStartMs = 0L
                if (lowLatencyStartMs == 0L) lowLatencyStartMs = nowMs
                if (canChange && (nowMs - lowLatencyStartMs) >= STEP_UP_SUSTAIN_MS) {
                    val next = minOf(activeTier.stepUp(), effectiveCeiling)
                    if (next != activeTier) {
                        activeTier = next
                        lastTierChangeMs = nowMs
                        thermalCreepDetected = false
                    }
                    lowLatencyStartMs = 0L
                }
            } else {
                highLatencyStartMs = 0L
                lowLatencyStartMs = 0L
            }
        }

        val intervalMultiplier = when {
            performanceMode == PerformanceMode.BATTERY_SAVER -> 1.8f
            batteryPct < 20 || (!isCharging && batteryPct < 30) -> 1.45f
            systemThermalWarm || thermalCreepDetected -> 1.35f
            else -> 1.0f
        }

        return GovernorSnapshot(
            activeTier = activeTier,
            rollingAvgLatencyMs = avgLatency,
            realFps = realFps,
            droppedFrames = droppedFrames,
            batteryLevel = batteryPct,
            isCharging = isCharging,
            isWarm = systemThermalWarm || thermalCreepDetected,
            intervalMultiplier = intervalMultiplier
        )
    }

    fun currentSnapshot(): GovernorSnapshot {
        val (batteryPct, isCharging) = readBatteryState()
        val warm = readSystemThermalWarm() || thermalCreepDetected
        val avgLat = if (latencyWindow.isNotEmpty()) latencyWindow.sum() / latencyWindow.size else 0f
        val fps = if (frameTimestamps.size >= 2) {
            val span = (frameTimestamps.last() - frameTimestamps.first()).coerceAtLeast(1L)
            ((frameTimestamps.size - 1) * 1000f) / span
        } else 0f
        return GovernorSnapshot(
            activeTier = activeTier,
            rollingAvgLatencyMs = avgLat,
            realFps = fps,
            droppedFrames = droppedFrames,
            batteryLevel = batteryPct,
            isCharging = isCharging,
            isWarm = warm,
            intervalMultiplier = if (warm) 1.35f else 1f
        )
    }

    private fun readBatteryState(): Pair<Int, Boolean> {
        return runCatching {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) ?: 100
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
            val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            ((level * 100) / scale).coerceIn(0, 100) to charging
        }.getOrDefault(100 to false)
    }

    private fun readSystemThermalWarm(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        return runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val status = pm?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
            status >= PowerManager.THERMAL_STATUS_MODERATE
        }.getOrDefault(false)
    }
}
