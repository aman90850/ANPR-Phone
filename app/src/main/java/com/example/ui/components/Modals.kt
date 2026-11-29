package com.example.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.VehicleLogEntity
import com.example.domain.DeviceReportData
import com.example.domain.PendingCaptureResult
import com.example.domain.PlateCategory
import com.example.domain.VehicleMapperClass
import com.example.ui.theme.CarbonBlack
import com.example.ui.theme.PlateCommercialYellowBg
import com.example.ui.theme.PlateCommercialYellowFg
import com.example.ui.theme.PlateEvGreenBg
import com.example.ui.theme.PlateEvGreenFg
import com.example.ui.theme.PlateTextStyle
import com.example.ui.theme.PlateWhiteBg
import com.example.ui.theme.PlateWhiteFg
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.SignalAmberContainer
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
fun StartSplashOverlay(
    deviceReport: DeviceReportData,
    isBenchmarking: Boolean,
    restoredLogCount: Int,
    onStartScanning: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(CarbonBlack.copy(alpha = 0.92f))
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = TacticalSlate,
            shape = RoundedCornerShape(22.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, TacticalBorder),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("start_splash_card")
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(186.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_anpr_scanner_hero_1795886480596),
                        contentDescription = "Vehicle Mapper ANPR Scanner",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Transparent, TacticalSlate)
                                )
                            )
                    )
                    Surface(
                        color = SignalAmber,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(12.dp)
                    ) {
                        Text(
                            text = "100% OFFLINE ANPR",
                            style = TelemetryMonoStyle.copy(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = CarbonBlack
                            ),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineSmall.copy(color = TextPrimary)
                    )
                    Text(
                        text = "Adaptive Indian plate recognition & traffic mapper built for fast-moving vehicles, low-light optics, and multi-hour outdoor shifts.",
                        style = MaterialTheme.typography.bodyMedium.copy(color = TextSecondary),
                        textAlign = TextAlign.Center
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SplashStatChip(
                            icon = Icons.Default.Speed,
                            label = if (isBenchmarking) "Benchmarking..." else "Tier: ${deviceReport.activeTier.displayName}",
                            tint = SignalCyan,
                            modifier = Modifier.weight(1f)
                        )
                        SplashStatChip(
                            icon = Icons.Default.Shield,
                            label = if (restoredLogCount > 0) "$restoredLogCount Saved" else "Zero Cloud",
                            tint = SignalEmerald,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Spacer(Modifier.height(4.dp))

                    Button(
                        onClick = onStartScanning,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SignalAmber,
                            contentColor = CarbonBlack
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .testTag("start_scanning_button")
                    ) {
                        if (isBenchmarking) {
                            CircularProgressIndicator(
                                color = CarbonBlack,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                        } else {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            text = stringResource(R.string.tap_to_start_scanning),
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = CarbonBlack
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SplashStatChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(TacticalSurface)
            .border(1.dp, TacticalBorder, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            style = TelemetryMonoStyle.copy(fontSize = 12.sp, color = TextPrimary),
            maxLines = 1
        )
    }
}

@Composable
fun PermissionFallbackPanel(
    cameraError: String?,
    onRequestPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onRetryCamera: () -> Unit,
    onUploadPhoto: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = TacticalSlate,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Default.CameraAlt,
                contentDescription = null,
                tint = SignalAmber,
                modifier = Modifier.size(34.dp)
            )
            Text(
                text = if (cameraError != null) "Camera Unavailable" else stringResource(R.string.camera_permission_title),
                style = MaterialTheme.typography.titleMedium.copy(color = TextPrimary)
            )
            Text(
                text = cameraError ?: stringResource(R.string.camera_permission_rationale),
                style = MaterialTheme.typography.bodyMedium.copy(color = TextSecondary),
                textAlign = TextAlign.Center
            )
            Surface(
                color = TacticalSurface,
                shape = RoundedCornerShape(8.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, TacticalBorder)
            ) {
                Text(
                    text = stringResource(R.string.camera_permission_steps),
                    style = TelemetryMonoStyle.copy(fontSize = 11.sp, color = SignalCyan),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = if (cameraError != null) onRetryCamera else onRequestPermission,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SignalAmber,
                        contentColor = CarbonBlack
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("grant_camera_button")
                ) {
                    Icon(
                        imageVector = if (cameraError != null) Icons.Default.Refresh else Icons.Default.CameraAlt,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (cameraError != null) "Retry" else "Allow Camera",
                        fontWeight = FontWeight.Bold
                    )
                }

                OutlinedButton(
                    onClick = onOpenAppSettings,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("open_app_settings_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = "Open Android Settings",
                        tint = TextPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            OutlinedButton(
                onClick = onUploadPhoto,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("permission_upload_photo_button")
            ) {
                Icon(
                    imageVector = Icons.Default.PhotoLibrary,
                    contentDescription = null,
                    tint = SignalEmerald,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.action_upload_photo),
                    color = SignalEmerald,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
fun ManualEntryDialog(
    editingLog: VehicleLogEntity?,
    pendingCapture: PendingCaptureResult?,
    classes: List<VehicleMapperClass>,
    defaultClassCode: String,
    onDismiss: () -> Unit,
    onSave: (plate: String, classCode: String, category: PlateCategory, verified: Boolean) -> Unit
) {
    var plateText by remember(editingLog, pendingCapture) {
        mutableStateOf(
            editingLog?.vehicleNumber
                ?: pendingCapture?.vehicleNumber
                ?: ""
        )
    }
    var selectedClassCode by remember(editingLog, pendingCapture, defaultClassCode) {
        mutableStateOf(
            editingLog?.mapperClassCode
                ?: pendingCapture?.mapperClassCode
                ?: defaultClassCode
        )
    }
    var selectedCategory by remember(editingLog, pendingCapture) {
        mutableStateOf(
            editingLog?.plateCategoryEnum()
                ?: pendingCapture?.plateCategory
                ?: PlateCategory.PRIVATE
        )
    }
    var markVerified by remember(editingLog, pendingCapture) {
        mutableStateOf(true)
    }

    val title = when {
        editingLog != null -> "Edit Entry #${editingLog.srNo}"
        pendingCapture != null -> pendingCapture.sourceLabel
        else -> "Manual Vehicle Entry"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = TacticalSlate,
            shape = RoundedCornerShape(20.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, TacticalBorder),
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .testTag("manual_entry_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge.copy(color = TextPrimary)
                    )
                    if (pendingCapture != null) {
                        Text(
                            text = "${pendingCapture.confidence}% OCR",
                            style = TelemetryMonoStyle.copy(
                                color = if (pendingCapture.needsVerify) SignalAmber else SignalEmerald
                            )
                        )
                    }
                }

                // Show captured plate crop preview when coming from Manual Capture / Photo Upload
                pendingCapture?.thumbnailBitmap?.takeIf { !it.isRecycled }?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Captured plate crop preview",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(84.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(CarbonBlack)
                            .border(1.dp, TacticalBorder, RoundedCornerShape(10.dp))
                    )
                }

                OutlinedTextField(
                    value = plateText,
                    onValueChange = { input ->
                        plateText = input.uppercase(Locale.US).take(18)
                    },
                    label = { Text("Vehicle Number (e.g. HR 26 DQ 5551)") },
                    singleLine = true,
                    textStyle = PlateTextStyle.copy(fontSize = 18.sp, color = TextPrimary),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SignalAmber,
                        unfocusedBorderColor = TacticalBorder,
                        focusedContainerColor = TacticalSurface,
                        unfocusedContainerColor = TacticalSurface
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("manual_plate_input")
                )

                // Plate Category Selector (White Private / Yellow Commercial / Green EV)
                Text(
                    text = "Plate Type",
                    style = MaterialTheme.typography.labelLarge.copy(color = TextSecondary)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PlateCategory.entries.forEach { cat ->
                        val isSelected = selectedCategory == cat
                        val (chipBg, chipFg) = when (cat) {
                            PlateCategory.PRIVATE -> PlateWhiteBg to PlateWhiteFg
                            PlateCategory.COMMERCIAL -> PlateCommercialYellowBg to PlateCommercialYellowFg
                            PlateCategory.EV -> PlateEvGreenBg to PlateEvGreenFg
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isSelected) chipBg else TacticalSurface)
                                .border(
                                    width = if (isSelected) 2.dp else 1.dp,
                                    color = if (isSelected) SignalAmber else TacticalBorder,
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .clickable { selectedCategory = cat }
                                .testTag("plate_category_${cat.name.lowercase()}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = cat.displayName,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = if (isSelected) chipFg else TextSecondary
                                )
                            )
                        }
                    }
                }

                // Mapper Class Selector
                Text(
                    text = "Vehicle Mapper Class",
                    style = MaterialTheme.typography.labelLarge.copy(color = TextSecondary)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    classes.forEach { cls ->
                        val isSelected = selectedClassCode == cls.code
                        Surface(
                            color = if (isSelected) SignalAmber else TacticalSurface,
                            shape = RoundedCornerShape(10.dp),
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                if (isSelected) SignalAmber else TacticalBorder
                            ),
                            modifier = Modifier
                                .height(48.dp)
                                .clickable { selectedClassCode = cls.code }
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = cls.code,
                                    style = TelemetryMonoStyle.copy(
                                        fontWeight = FontWeight.Bold,
                                        color = if (isSelected) CarbonBlack else TextPrimary
                                    )
                                )
                                Text(
                                    text = cls.shortLabel,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 10.sp,
                                        color = if (isSelected) CarbonBlack else TextMuted
                                    )
                                )
                            }
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { markVerified = !markVerified }
                ) {
                    Checkbox(
                        checked = markVerified,
                        onCheckedChange = { markVerified = it },
                        colors = CheckboxDefaults.colors(
                            checkedColor = SignalEmerald,
                            checkmarkColor = CarbonBlack
                        )
                    )
                    Text(
                        text = "Mark entry as Verified",
                        style = MaterialTheme.typography.bodyMedium.copy(color = TextPrimary)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Cancel", color = TextSecondary)
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { onSave(plateText, selectedClassCode, selectedCategory, markVerified) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SignalAmber,
                            contentColor = CarbonBlack
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("save_manual_entry_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Save Entry", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
fun ConfirmClearDialog(
    totalCount: Int,
    onExportFirst: () -> Unit,
    onConfirmClear: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = TacticalSlate,
        icon = {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = SignalAmber
            )
        },
        title = {
            Text(
                text = "Clear All $totalCount Logs?",
                style = MaterialTheme.typography.titleLarge.copy(color = TextPrimary)
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "This permanently deletes all locally stored vehicle logs and thumbnails and resets Sr. No. back to 1. Export your Excel report first so you do not lose shift records.",
                    style = MaterialTheme.typography.bodyMedium.copy(color = TextSecondary)
                )
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onExportFirst()
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("export_before_clear_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = null,
                        tint = SignalEmerald,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Export Excel Report First", color = SignalEmerald, fontWeight = FontWeight.Bold)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirmClear,
                colors = ButtonDefaults.buttonColors(
                    containerColor = SignalCrimson,
                    contentColor = TextPrimary
                ),
                modifier = Modifier.testTag("confirm_clear_all_button")
            ) {
                Text("Clear All", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        }
    )
}
