package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.VehicleLogEntity
import com.example.domain.PlateCategory
import com.example.domain.TimeFormat
import com.example.system.ExcelExporter
import com.example.ui.theme.CarbonBlack
import com.example.ui.theme.PlateCommercialYellowBg
import com.example.ui.theme.PlateCommercialYellowFg
import com.example.ui.theme.PlateEvGreenBg
import com.example.ui.theme.PlateEvGreenFg
import com.example.ui.theme.PlateIndBlue
import com.example.ui.theme.PlateWhiteBg
import com.example.ui.theme.PlateWhiteFg
import com.example.ui.theme.PlateTextStyle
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
import java.io.File

@Composable
fun LogPanel(
    logs: List<VehicleLogEntity>,
    totalCount: Int,
    verifyCount: Int,
    searchQuery: String,
    verifyOnlyFilter: Boolean,
    timeFormat: TimeFormat,
    onSearchQueryChange: (String) -> Unit,
    onToggleVerifyOnly: () -> Unit,
    onManualEntryClick: () -> Unit,
    onClearAllClick: () -> Unit,
    onEditLog: (VehicleLogEntity) -> Unit,
    onDeleteLog: (VehicleLogEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CarbonBlack)
            .navigationBarsPadding()
    ) {
        // Toolbar: Search + Verify Only + Manual Entry + Clear All
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(TacticalSlate)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = onSearchQueryChange,
                    placeholder = {
                        Text(
                            text = stringResource(R.string.search_plate_placeholder),
                            style = MaterialTheme.typography.bodyMedium.copy(color = TextMuted),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = TextMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { onSearchQueryChange("") }) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Clear Search",
                                    tint = TextMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = TextPrimary),
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SignalAmber,
                        unfocusedBorderColor = TacticalBorder,
                        focusedContainerColor = TacticalSurface,
                        unfocusedContainerColor = TacticalSurface
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("search_plate_input")
                )

                Button(
                    onClick = onManualEntryClick,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SignalAmber,
                        contentColor = CarbonBlack
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier
                        .height(52.dp)
                        .testTag("manual_entry_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Manual",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = verifyOnlyFilter,
                        onClick = onToggleVerifyOnly,
                        label = {
                            Text(
                                text = "Verify Only ($verifyCount)",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = SignalAmberContainer,
                            selectedLabelColor = SignalAmber,
                            selectedLeadingIconColor = SignalAmber,
                            containerColor = TacticalSurface,
                            labelColor = TextSecondary,
                            iconColor = TextMuted
                        ),
                        modifier = Modifier.testTag("verify_only_filter_chip")
                    )

                    Text(
                        text = "Showing ${logs.size} of $totalCount",
                        style = MaterialTheme.typography.bodySmall.copy(color = TextMuted)
                    )
                }

                if (totalCount > 0) {
                    IconButton(
                        onClick = onClearAllClick,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("clear_all_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteSweep,
                            contentDescription = "Clear All Logged Vehicles",
                            tint = SignalCrimson
                        )
                    }
                }
            }
        }

        // Log List or Empty State
        if (logs.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.DirectionsCar,
                        contentDescription = null,
                        tint = SignalAmber.copy(alpha = 0.7f),
                        modifier = Modifier.size(36.dp)
                    )
                    Text(
                        text = if (totalCount == 0) {
                            stringResource(R.string.empty_logs_title)
                        } else {
                            "No matching vehicles"
                        },
                        style = MaterialTheme.typography.titleMedium.copy(color = TextPrimary)
                    )
                    Text(
                        text = if (totalCount == 0) {
                            stringResource(R.string.empty_logs_subtitle)
                        } else {
                            "Clear the search query or Verify filter to view all $totalCount logged entries."
                        },
                        style = MaterialTheme.typography.bodyMedium.copy(color = TextMuted)
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("vehicle_logs_list"),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(items = logs, key = { it.id }) { log ->
                    LogRowCard(
                        log = log,
                        timeFormat = timeFormat,
                        onEdit = { onEditLog(log) },
                        onDelete = { onDeleteLog(log) }
                    )
                }
            }
        }
    }
}

@Composable
private fun LogRowCard(
    log: VehicleLogEntity,
    timeFormat: TimeFormat,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val category = log.plateCategoryEnum()
    val cardBg = if (log.needsVerify) SignalAmberContainer.copy(alpha = 0.42f) else TacticalSurface
    val cardBorder = if (log.needsVerify) SignalAmber.copy(alpha = 0.75f) else TacticalBorder

    Surface(
        color = cardBg,
        shape = RoundedCornerShape(12.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, cardBorder),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onEdit() }
            .testTag("log_row_${log.srNo}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Sr. No. + Optional 160px Plate Thumbnail
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "#${log.srNo}",
                    style = TelemetryMonoStyle.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (log.needsVerify) SignalAmber else SignalCyan
                    )
                )
                val thumbFile = log.thumbnailPath?.let { File(it) }?.takeIf { it.exists() }
                if (thumbFile != null) {
                    AsyncImage(
                        model = thumbFile,
                        contentDescription = "Cropped plate thumbnail for ${log.vehicleNumber}",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(width = 64.dp, height = 28.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .border(1.dp, TacticalElevated, RoundedCornerShape(4.dp))
                    )
                }
            }

            // Center Info: Authentic Colored Plate Chip + Class + Timestamp + Verify Badge
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IndianPlateBadge(
                        plateText = log.vehicleNumber,
                        category = category
                    )
                    if (log.needsVerify) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(SignalAmber)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "VERIFY",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = CarbonBlack
                                )
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(TacticalElevated)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = log.mapperClassCode,
                            style = TelemetryMonoStyle.copy(
                                fontSize = 11.sp,
                                color = SignalCyan,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                    Text(
                        text = category.displayName,
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = TextSecondary,
                            fontWeight = FontWeight.Medium
                        )
                    )
                    Text(
                        text = "${log.confidence}%",
                        style = TelemetryMonoStyle.copy(
                            fontSize = 11.sp,
                            color = if (log.needsVerify) SignalAmber else SignalEmerald
                        )
                    )
                }

                Text(
                    text = "${log.date} • ${ExcelExporter.formatLogTime(log.time24, timeFormat)}",
                    style = TelemetryMonoStyle.copy(fontSize = 11.sp, color = TextMuted)
                )
            }

            // Quick Edit & Delete Buttons (48dp touch targets)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                IconButton(
                    onClick = onEdit,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .size(40.dp)
                        .testTag("edit_log_${log.srNo}")
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "Edit entry #${log.srNo}",
                        tint = TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .size(40.dp)
                        .testTag("delete_log_${log.srNo}")
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Delete entry #${log.srNo}",
                        tint = SignalCrimson.copy(alpha = 0.85f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun IndianPlateBadge(
    plateText: String,
    category: PlateCategory,
    modifier: Modifier = Modifier
) {
    val (bg, fg) = when (category) {
        PlateCategory.PRIVATE -> PlateWhiteBg to PlateWhiteFg
        PlateCategory.COMMERCIAL -> PlateCommercialYellowBg to PlateCommercialYellowFg
        PlateCategory.EV -> PlateEvGreenBg to PlateEvGreenFg
    }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(1.5.dp, CarbonBlack.copy(alpha = 0.65f), RoundedCornerShape(6.dp)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Authentic blue IND strip on Indian HSRP plates
        Box(
            modifier = Modifier
                .width(14.dp)
                .height(26.dp)
                .background(PlateIndBlue),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "IN",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 7.sp,
                    color = PlateWhiteBg,
                    fontWeight = FontWeight.Bold
                )
            )
        }
        Text(
            text = plateText,
            style = PlateTextStyle.copy(
                fontSize = 14.sp,
                color = fg
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}
