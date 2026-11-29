package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.domain.AppSettings
import com.example.domain.DeviceReportData
import com.example.domain.PerformanceMode
import com.example.domain.ScanMode
import com.example.domain.TierOverride
import com.example.domain.TimeFormat
import com.example.domain.VehicleMapperClass
import com.example.ui.theme.CarbonBlack
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.SignalCrimson
import com.example.ui.theme.SignalCyan
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.TacticalBorder
import com.example.ui.theme.TacticalElevated
import com.example.ui.theme.TacticalSlate
import com.example.ui.theme.TacticalSurface
import com.example.ui.theme.TelemetryMonoStyle
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.util.Locale

@Composable
fun SettingsModal(
    settings: AppSettings,
    classes: List<VehicleMapperClass>,
    deviceReport: DeviceReportData,
    isBenchmarking: Boolean,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onSaveCustomClass: (code: String, shortLabel: String, fullName: String, desc: String) -> Unit,
    onDeleteCustomClass: (code: String) -> Unit,
    onRerunBenchmark: () -> Unit,
    onShareExcel: () -> Unit,
    onSaveExcelFile: () -> Unit,
    onDismiss: () -> Unit
) {
    var newClassCode by remember { mutableStateOf("") }
    var newClassName by remember { mutableStateOf("") }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = TacticalSlate,
            shape = RoundedCornerShape(20.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, TacticalBorder),
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.90f)
                .testTag("settings_modal")
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(TacticalSurface)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Settings & Device Report",
                        style = MaterialTheme.typography.titleLarge.copy(color = TextPrimary)
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("close_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close Settings",
                            tint = TextPrimary
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // 1. Device Report & Benchmark Card
                    DeviceReportCard(
                        report = deviceReport,
                        isBenchmarking = isBenchmarking,
                        onRerunBenchmark = onRerunBenchmark
                    )

                    // 2. Export Actions (Share Sheet + Direct Save)
                    SettingsSectionCard(title = "Excel Report Export (.xlsx)") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    onDismiss()
                                    onShareExcel()
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = SignalEmerald,
                                    contentColor = CarbonBlack
                                ),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("settings_share_excel_button")
                            ) {
                                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Share Sheet", fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = {
                                    onDismiss()
                                    onSaveExcelFile()
                                },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("settings_save_excel_button")
                            ) {
                                Icon(Icons.Default.Download, contentDescription = null, tint = SignalCyan, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Save File", color = SignalCyan, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    // 2b. Auto Capture
                    SettingsSectionCard(title = "Auto Capture") {
                        ToggleRow(
                            title = "Auto Capture plates (no shutter tap) — crops plate + vehicle and logs automatically",
                            checked = settings.autoCaptureEnabled,
                            onCheckedChange = { c -> onUpdateSettings { it.copy(autoCaptureEnabled = c) } }
                        )
                        ToggleRow(
                            title = "Start scanning as soon as the app opens",
                            checked = settings.autoStartScanning,
                            onCheckedChange = { c -> onUpdateSettings { it.copy(autoStartScanning = c) } }
                        )
                    }

                    // 3. Scan Mode & Performance Profile
                    SettingsSectionCard(title = "Scanning & Performance Governor") {
                        Text("Scan Mode", style = MaterialTheme.typography.labelLarge.copy(color = TextSecondary))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ScanMode.entries.forEach { mode ->
                                SegmentedChoiceChip(
                                    label = mode.label,
                                    selected = settings.scanMode == mode,
                                    onClick = { onUpdateSettings { it.copy(scanMode = mode) } },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        Spacer(Modifier.height(6.dp))
                        Text("Performance Mode", style = MaterialTheme.typography.labelLarge.copy(color = TextSecondary))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            PerformanceMode.entries.chunked(2).forEach { rowModes ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    rowModes.forEach { pm ->
                                        SegmentedChoiceChip(
                                            label = pm.label,
                                            selected = settings.performanceMode == pm,
                                            onClick = { onUpdateSettings { it.copy(performanceMode = pm) } },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(6.dp))
                        Text("Manual Tier Override", style = MaterialTheme.typography.labelLarge.copy(color = TextSecondary))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            TierOverride.entries.forEach { override ->
                                SegmentedChoiceChip(
                                    label = override.label,
                                    selected = settings.tierOverride == override,
                                    onClick = { onUpdateSettings { it.copy(tierOverride = override) } },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    // 4. Detection Thresholds
                    SettingsSectionCard(title = "Thresholds & Cooldown") {
                        SliderRow(
                            label = "Plate Cooldown",
                            valueText = "${settings.cooldownSeconds}s",
                            value = settings.cooldownSeconds.toFloat(),
                            range = 3f..60f,
                            onValueChange = { v -> onUpdateSettings { it.copy(cooldownSeconds = v.toInt()) } }
                        )
                        SliderRow(
                            label = "Blur Gate (Laplacian)",
                            valueText = "${settings.blurThreshold.toInt()}",
                            value = settings.blurThreshold,
                            range = 20f..140f,
                            onValueChange = { v -> onUpdateSettings { it.copy(blurThreshold = v) } }
                        )
                        val confLabel = if (settings.confidenceThresholdOverride == 0) {
                            "Auto (${deviceReport.activeTier.autoAcceptConfidence}%)"
                        } else {
                            "${settings.confidenceThresholdOverride}%"
                        }
                        SliderRow(
                            label = "Auto-Accept Confidence",
                            valueText = confLabel,
                            value = settings.confidenceThresholdOverride.toFloat(),
                            range = 0f..95f,
                            onValueChange = { v ->
                                val rounded = if (v < 45f) 0 else v.toInt()
                                onUpdateSettings { it.copy(confidenceThresholdOverride = rounded) }
                            }
                        )
                    }

                    // 5. Audio, Haptics, Optics & Time Format
                    SettingsSectionCard(title = "Feedback, Optics & Display") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TimeFormat.entries.forEach { tf ->
                                SegmentedChoiceChip(
                                    label = tf.label,
                                    selected = settings.timeFormat == tf,
                                    onClick = { onUpdateSettings { it.copy(timeFormat = tf) } },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        ToggleRow(
                            title = "Confirmation Beep (respects silent mode)",
                            checked = settings.beepEnabled,
                            onCheckedChange = { c -> onUpdateSettings { it.copy(beepEnabled = c) } }
                        )
                        ToggleRow(
                            title = "Haptic Vibration (1x Accept, 2x Verify)",
                            checked = settings.vibrateEnabled,
                            onCheckedChange = { c -> onUpdateSettings { it.copy(vibrateEnabled = c) } }
                        )
                        ToggleRow(
                            title = "Auto-Torch After 2s Low Light",
                            checked = settings.autoTorchEnabled,
                            onCheckedChange = { c -> onUpdateSettings { it.copy(autoTorchEnabled = c) } }
                        )
                        ToggleRow(
                            title = "Auto-Zoom Small Plates (< 120px)",
                            checked = settings.autoZoomEnabled,
                            onCheckedChange = { c -> onUpdateSettings { it.copy(autoZoomEnabled = c) } }
                        )
                    }

                    // 6. Custom Vehicle Mapper Classes
                    SettingsSectionCard(title = "Vehicle Mapper Classes") {
                        classes.forEach { cls ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(CarbonBlack.copy(alpha = 0.45f))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${cls.code} — ${cls.shortLabel}",
                                        style = MaterialTheme.typography.titleSmall.copy(color = TextPrimary)
                                    )
                                    Text(
                                        text = cls.fullName,
                                        style = MaterialTheme.typography.bodySmall.copy(color = TextMuted)
                                    )
                                }
                                if (cls.isCustom) {
                                    IconButton(onClick = { onDeleteCustomClass(cls.code) }) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = "Delete custom class ${cls.code}",
                                            tint = SignalCrimson
                                        )
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = TacticalBorder)
                        Text(
                            text = "Add Custom Class",
                            style = MaterialTheme.typography.labelLarge.copy(color = SignalAmber)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = newClassCode,
                                onValueChange = { newClassCode = it.uppercase(Locale.US).take(6) },
                                label = { Text("Code") },
                                placeholder = { Text("C14") },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = SignalAmber,
                                    unfocusedBorderColor = TacticalBorder
                                ),
                                modifier = Modifier.width(86.dp)
                            )
                            OutlinedTextField(
                                value = newClassName,
                                onValueChange = { newClassName = it.take(40) },
                                label = { Text("Class Name") },
                                placeholder = { Text("2-Wheeler / Auto") },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = SignalAmber,
                                    unfocusedBorderColor = TacticalBorder
                                ),
                                modifier = Modifier.weight(1f)
                            )
                            Button(
                                onClick = {
                                    if (newClassCode.isNotBlank() && newClassName.isNotBlank()) {
                                        onSaveCustomClass(
                                            newClassCode,
                                            newClassName.take(16),
                                            "${newClassCode.uppercase(Locale.US)}: $newClassName",
                                            "Custom survey vehicle class"
                                        )
                                        newClassCode = ""
                                        newClassName = ""
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = SignalAmber,
                                    contentColor = CarbonBlack
                                ),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("add_custom_class_button"),
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = "Add Custom Class")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceReportCard(
    report: DeviceReportData,
    isBenchmarking: Boolean,
    onRerunBenchmark: () -> Unit
) {
    SettingsSectionCard(title = "Device Telemetry & Benchmark Report") {
        ReportRow("Device", "${report.deviceModel} (${report.cpuCores} cores, ${report.ramGb} GB RAM)")
        ReportRow("OS", report.androidVersion)
        ReportRow("Adaptive Tier", "Active: ${report.activeTier.displayName} (Benchmark: ${report.benchmarkTier.displayName})")
        ReportRow("ML Backend", report.mlBackend)
        ReportRow("Camera Used", report.cameraUsed)
        ReportRow(
            "Camera Caps",
            "${report.cameraCaps.activeResolution} • Torch: ${if (report.cameraCaps.hasTorch) "Yes" else "No"} • Zoom: ${String.format(Locale.US, "%.1f-%.1fx", report.cameraCaps.minZoom, report.cameraCaps.maxZoom)} • EV: ${report.cameraCaps.exposureRange}"
        )
        ReportRow(
            "Live Latency",
            "FPS: ${report.realFps} • Detect: ${report.avgDetectMs}ms • OCR: ${report.avgOcrMs}ms • Drops: ${report.droppedFrames}"
        )
        ReportRow(
            "Power & Thermal",
            "Battery: ${report.batteryLevel}% ${if (report.isCharging) "(Charging)" else ""} • ${if (report.isWarm) "WARM (Throttled)" else "Nominal"}"
        )

        Spacer(Modifier.height(4.dp))
        Button(
            onClick = onRerunBenchmark,
            enabled = !isBenchmarking,
            colors = ButtonDefaults.buttonColors(
                containerColor = SignalCyan,
                contentColor = CarbonBlack
            ),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("rerun_benchmark_button")
        ) {
            if (isBenchmarking) {
                CircularProgressIndicator(
                    color = CarbonBlack,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text("Running 10x CV + 3x OCR Benchmark...", fontWeight = FontWeight.Bold)
            } else {
                Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Re-run Device Benchmark", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun ReportRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(color = TextMuted),
            modifier = Modifier.width(104.dp)
        )
        Text(
            text = value,
            style = TelemetryMonoStyle.copy(fontSize = 11.sp, color = TextPrimary),
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        color = TacticalSurface,
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, TacticalBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(color = SignalAmber)
            )
            content()
        }
    }
}

@Composable
private fun SegmentedChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) SignalAmber else CarbonBlack.copy(alpha = 0.55f))
            .border(1.dp, if (selected) SignalAmber else TacticalBorder, RoundedCornerShape(10.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = FontWeight.Bold,
                color = if (selected) CarbonBlack else TextSecondary
            ),
            maxLines = 1
        )
    }
}

@Composable
private fun SliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium.copy(color = TextSecondary))
            Text(valueText, style = TelemetryMonoStyle.copy(color = SignalCyan))
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = SignalAmber,
                activeTrackColor = SignalAmber,
                inactiveTrackColor = TacticalElevated
            )
        )
    }
}

@Composable
private fun ToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium.copy(color = TextPrimary),
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = CarbonBlack,
                checkedTrackColor = SignalAmber,
                uncheckedThumbColor = TextMuted,
                uncheckedTrackColor = TacticalElevated
            )
        )
    }
}
