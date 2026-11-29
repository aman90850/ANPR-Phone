package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.DeviceReportData
import com.example.domain.DeviceTier
import com.example.domain.TierOverride
import com.example.domain.VehicleMapperClass
import com.example.ui.theme.CarbonBlack
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.SignalAmberContainer
import com.example.ui.theme.SignalCyan
import com.example.ui.theme.SignalCyanContainer
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.SignalEmeraldContainer
import com.example.ui.theme.TacticalBorder
import com.example.ui.theme.TacticalSlate
import com.example.ui.theme.TacticalSurface
import com.example.ui.theme.TelemetryMonoStyle
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary

@Composable
fun SummaryHeader(
    totalCount: Int,
    verifyCount: Int,
    classes: List<VehicleMapperClass>,
    classCounts: Map<String, Int>,
    deviceReport: DeviceReportData,
    tierOverride: TierOverride,
    onExportClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onReportsClick: () -> Unit = onExportClick,
    modifier: Modifier = Modifier
) {
    val tierColor = when (deviceReport.activeTier) {
        DeviceTier.HIGH -> SignalEmerald
        DeviceTier.MID -> SignalCyan
        DeviceTier.LOW -> SignalAmber
    }
    val tierBg = when (deviceReport.activeTier) {
        DeviceTier.HIGH -> SignalEmeraldContainer
        DeviceTier.MID -> SignalCyanContainer
        DeviceTier.LOW -> SignalAmberContainer
    }
    val tierPrefix = if (tierOverride == TierOverride.AUTO) "AUTO" else "LOCK"

    Surface(
        color = TacticalSlate,
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Total Count + App Title Telemetry
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(SignalAmber)
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                            .testTag("total_vehicle_count_badge"),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                text = "$totalCount",
                                style = TelemetryMonoStyle.copy(
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = CarbonBlack
                                )
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "VEH",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = CarbonBlack
                                )
                            )
                        }
                    }

                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            // Tier Badge: AUTO: HIGH/MID/LOW
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(tierBg)
                                    .border(1.dp, tierColor.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                    .testTag("device_tier_badge")
                            ) {
                                Text(
                                    text = "$tierPrefix: ${deviceReport.activeTier.displayName}",
                                    style = TelemetryMonoStyle.copy(
                                        fontSize = 11.sp,
                                        color = tierColor,
                                        fontWeight = FontWeight.Bold
                                    )
                                )
                            }

                            if (deviceReport.isWarm) {
                                Icon(
                                    imageVector = Icons.Default.Whatshot,
                                    contentDescription = "Device warm indicator",
                                    tint = SignalAmber,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }

                        Text(
                            text = if (verifyCount > 0) {
                                "$verifyCount to verify • ${deviceReport.realFps.toInt()} FPS"
                            } else {
                                "Offline ANPR • ${deviceReport.realFps.toInt()} FPS"
                            },
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = if (verifyCount > 0) SignalAmber else TextMuted
                            )
                        )
                    }
                }

                // Primary Actions: Reports portal (search / summary / downloads) & Settings
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        onClick = onReportsClick,
                        color = SignalEmeraldContainer,
                        shape = RoundedCornerShape(10.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, SignalEmerald.copy(alpha = 0.7f)),
                        modifier = Modifier.testTag("export_excel_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null,
                                tint = SignalEmerald,
                                modifier = Modifier.size(16.dp)
                            )
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = null,
                                tint = SignalEmerald,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "REPORTS",
                                style = TelemetryMonoStyle.copy(
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = SignalEmerald
                                )
                            )
                        }
                    }
                    IconButton(
                        onClick = onSettingsClick,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Open Settings and Device Report",
                            tint = TextPrimary
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            // Horizontal Class Badges Strip (C4: 18 | C5: 6 | C7: 4 ...)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                classes.forEach { cls ->
                    val count = classCounts[cls.code] ?: 0
                    val hasCount = count > 0
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (hasCount) TacticalSurface else CarbonBlack.copy(alpha = 0.5f))
                            .border(
                                width = 1.dp,
                                color = if (hasCount) SignalCyan.copy(alpha = 0.45f) else TacticalBorder,
                                shape = RoundedCornerShape(8.dp)
                            )
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (hasCount) SignalCyan else TextMuted.copy(alpha = 0.4f))
                        )
                        Text(
                            text = "${cls.code}:",
                            style = TelemetryMonoStyle.copy(
                                fontSize = 12.sp,
                                color = TextMuted
                            )
                        )
                        Text(
                            text = "$count",
                            style = TelemetryMonoStyle.copy(
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (hasCount) TextPrimary else TextMuted
                            )
                        )
                    }
                }
            }
        }
    }
}
