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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.ImageNotSupported
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.data.VehicleLogEntity
import com.example.domain.PlateCategory
import com.example.domain.TimeFormat
import com.example.domain.VehicleMapperClass
import com.example.system.ExcelExporter
import com.example.ui.ExportKind
import com.example.ui.PortalFilter
import com.example.ui.filterPortalLogs
import com.example.ui.theme.CarbonBlack
import com.example.ui.theme.PlateCommercialYellowBg
import com.example.ui.theme.PlateEvGreenBg
import com.example.ui.theme.PlateWhiteBg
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
import java.io.File

/**
 * Reports portal: search vehicles, see the class x Private/Commercial/EV summary,
 * browse the cropped plate + vehicle images, and download the Excel report or the images ZIP.
 * Downloads always contain exactly the vehicles currently shown (search + filters applied).
 */
@Composable
fun ReportsPortal(
    allLogs: List<VehicleLogEntity>,
    results: List<VehicleLogEntity>,
    classes: List<VehicleMapperClass>,
    filter: PortalFilter,
    timeFormat: TimeFormat,
    exportInProgress: ExportKind?,
    detailLog: VehicleLogEntity?,
    onFilterChange: ((PortalFilter) -> PortalFilter) -> Unit,
    onClearFilters: () -> Unit,
    onOpenDetail: (VehicleLogEntity?) -> Unit,
    onEditLog: (VehicleLogEntity) -> Unit,
    onDeleteLog: (VehicleLogEntity) -> Unit,
    onDownload: (ExportKind) -> Unit,
    onShare: (ExportKind) -> Unit,
    onDismiss: () -> Unit
) {
    val focusManager = LocalFocusManager.current
    var searchText by remember(filter.query) { mutableStateOf(filter.query) }
    val runSearch = {
        focusManager.clearFocus()
        onFilterChange { it.copy(query = searchText.trim()) }
    }

    // Summary numbers ignore the class / type filters so the cards can be used to pick them
    val summaryBase = remember(allLogs, filter.query, filter.date, filter.verifyOnly) {
        filterPortalLogs(allLogs, filter.copy(classCode = null, category = null))
    }
    val dates = remember(allLogs) { allLogs.map { it.date }.distinct().take(10) }
    val classRows = remember(classes, summaryBase) {
        val known = classes.map { it.code to it.shortLabel }
        val extra = summaryBase.map { it.mapperClassCode }.distinct()
            .filter { code -> known.none { it.first == code } }
            .map { it to it }
        known + extra
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = CarbonBlack,
            modifier = Modifier
                .fillMaxSize()
                .testTag("reports_portal")
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // ---------------- Top bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(TacticalSlate)
                        .statusBarsPadding()
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss, modifier = Modifier.testTag("portal_back_button")) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back to scanner", tint = TextPrimary)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Reports & Downloads",
                            style = MaterialTheme.typography.titleLarge.copy(color = TextPrimary, fontWeight = FontWeight.Bold)
                        )
                        Text(
                            "${allLogs.size} vehicles logged • ${allLogs.count { it.needsVerify }} to verify",
                            style = MaterialTheme.typography.bodySmall.copy(color = TextMuted)
                        )
                    }
                }

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // ---------------- Search
                    item(key = "search") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = searchText,
                                onValueChange = { searchText = it.take(24) },
                                singleLine = true,
                                placeholder = { Text("Vehicle no. or class (e.g. UP16, C7)", color = TextMuted) },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = TextMuted) },
                                trailingIcon = {
                                    if (searchText.isNotEmpty()) {
                                        IconButton(onClick = {
                                            searchText = ""
                                            onFilterChange { it.copy(query = "") }
                                        }) {
                                            Icon(Icons.Default.Clear, contentDescription = "Clear search", tint = TextMuted)
                                        }
                                    }
                                },
                                keyboardOptions = KeyboardOptions(
                                    capitalization = KeyboardCapitalization.Characters,
                                    imeAction = ImeAction.Search
                                ),
                                keyboardActions = KeyboardActions(onSearch = { runSearch() }),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary,
                                    focusedBorderColor = SignalCyan,
                                    unfocusedBorderColor = TacticalBorder,
                                    cursorColor = SignalCyan,
                                    focusedContainerColor = TacticalSurface,
                                    unfocusedContainerColor = TacticalSurface
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("portal_search_field")
                            )
                            Button(
                                onClick = runSearch,
                                colors = ButtonDefaults.buttonColors(containerColor = SignalCyan, contentColor = CarbonBlack),
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp),
                                modifier = Modifier
                                    .height(56.dp)
                                    .testTag("portal_search_button")
                            ) {
                                Text("Search", fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    // ---------------- Plate type summary cards (tap to filter)
                    item(key = "type_cards") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SummaryCard(
                                label = "All",
                                count = summaryBase.size,
                                swatch = SignalCyan,
                                selected = filter.category == null,
                                onClick = { onFilterChange { it.copy(category = null) } },
                                modifier = Modifier.weight(1f)
                            )
                            PlateCategory.entries.forEach { cat ->
                                SummaryCard(
                                    label = cat.displayName,
                                    count = summaryBase.count { it.plateCategoryEnum() == cat },
                                    swatch = categorySwatch(cat),
                                    selected = filter.category == cat,
                                    onClick = {
                                        onFilterChange { f -> f.copy(category = if (f.category == cat) null else cat) }
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    // ---------------- Class x plate type matrix (tap a row to filter)
                    item(key = "matrix") {
                        SectionCard(title = "Vehicle summary by Mapper Class") {
                            MatrixHeaderRow()
                            classRows.forEach { (code, short) ->
                                val rows = summaryBase.filter { it.mapperClassCode == code }
                                MatrixRow(
                                    code = code,
                                    label = short,
                                    pvt = rows.count { it.plateCategoryEnum() == PlateCategory.PRIVATE },
                                    com = rows.count { it.plateCategoryEnum() == PlateCategory.COMMERCIAL },
                                    ev = rows.count { it.plateCategoryEnum() == PlateCategory.EV },
                                    selected = filter.classCode == code,
                                    onClick = {
                                        onFilterChange { f -> f.copy(classCode = if (f.classCode == code) null else code) }
                                    }
                                )
                            }
                            MatrixRow(
                                code = "ALL",
                                label = "Total",
                                pvt = summaryBase.count { it.plateCategoryEnum() == PlateCategory.PRIVATE },
                                com = summaryBase.count { it.plateCategoryEnum() == PlateCategory.COMMERCIAL },
                                ev = summaryBase.count { it.plateCategoryEnum() == PlateCategory.EV },
                                selected = false,
                                isTotal = true,
                                onClick = { onFilterChange { it.copy(classCode = null) } }
                            )
                        }
                    }

                    // ---------------- Filter chips
                    item(key = "filters") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ChipRowLabel("Date")
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                item {
                                    PortalChip("All dates", filter.date == null) { onFilterChange { it.copy(date = null) } }
                                }
                                items(dates) { d ->
                                    PortalChip(d, filter.date == d) {
                                        onFilterChange { f -> f.copy(date = if (f.date == d) null else d) }
                                    }
                                }
                            }
                            ChipRowLabel("Mapper Class")
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                item {
                                    PortalChip("All classes", filter.classCode == null) { onFilterChange { it.copy(classCode = null) } }
                                }
                                items(classRows) { (code, _) ->
                                    PortalChip(code, filter.classCode == code) {
                                        onFilterChange { f -> f.copy(classCode = if (f.classCode == code) null else code) }
                                    }
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                PortalChip("Verify only", filter.verifyOnly, activeColor = SignalAmber) {
                                    onFilterChange { it.copy(verifyOnly = !it.verifyOnly) }
                                }
                                Spacer(Modifier.weight(1f))
                                if (filter.isActive) {
                                    Text(
                                        "Clear filters",
                                        style = MaterialTheme.typography.labelLarge.copy(color = SignalCrimson, fontWeight = FontWeight.Bold),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                searchText = ""
                                                onClearFilters()
                                            }
                                            .padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }

                    // ---------------- Results
                    item(key = "results_header") {
                        Text(
                            text = if (filter.isActive) "Results (${results.size})" else "All vehicles (${results.size})",
                            style = MaterialTheme.typography.titleMedium.copy(color = TextPrimary, fontWeight = FontWeight.Bold)
                        )
                    }
                    if (results.isEmpty()) {
                        item(key = "empty") {
                            Text(
                                text = if (allLogs.isEmpty()) {
                                    "No vehicles yet. Turn on AUTO in the scanner and point the camera at a number plate."
                                } else {
                                    "No vehicles match this search."
                                },
                                style = MaterialTheme.typography.bodyMedium.copy(color = TextMuted),
                                modifier = Modifier.padding(vertical = 20.dp)
                            )
                        }
                    }
                    items(results, key = { it.id }) { log ->
                        PortalResultCard(log = log, timeFormat = timeFormat, onClick = { onOpenDetail(log) })
                    }
                }

                // ---------------- Download bar
                DownloadBar(
                    count = results.size,
                    exportInProgress = exportInProgress,
                    onDownload = onDownload,
                    onShare = onShare
                )
            }
        }
    }

    if (detailLog != null) {
        VehicleDetailDialog(
            log = detailLog,
            timeFormat = timeFormat,
            onDismiss = { onOpenDetail(null) },
            onEdit = { onEditLog(detailLog) },
            onDelete = {
                onOpenDetail(null)
                onDeleteLog(detailLog)
            }
        )
    }
}

private fun categorySwatch(cat: PlateCategory): Color = when (cat) {
    PlateCategory.PRIVATE -> PlateWhiteBg
    PlateCategory.COMMERCIAL -> PlateCommercialYellowBg
    PlateCategory.EV -> PlateEvGreenBg
}

@Composable
private fun SummaryCard(
    label: String,
    count: Int,
    swatch: Color,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        color = if (selected) TacticalElevated else TacticalSurface,
        shape = RoundedCornerShape(12.dp),
        border = androidx.compose.foundation.BorderStroke(if (selected) 2.dp else 1.dp, if (selected) swatch else TacticalBorder),
        modifier = modifier.testTag("portal_type_card_$label")
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp)) {
            Box(
                modifier = Modifier
                    .width(22.dp)
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(swatch)
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "$count",
                style = TelemetryMonoStyle.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            )
            Text(
                label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelMedium.copy(color = TextSecondary)
            )
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Surface(
        color = TacticalSurface,
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, TacticalBorder)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall.copy(color = TextPrimary, fontWeight = FontWeight.Bold)
            )
            Spacer(Modifier.height(6.dp))
            content()
        }
    }
}

@Composable
private fun MatrixHeaderRow() {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp, horizontal = 6.dp)) {
        Text("Class", modifier = Modifier.weight(2.2f), style = matrixHeaderStyle())
        Text("PVT", modifier = Modifier.weight(1f), style = matrixHeaderStyle(PlateWhiteBg))
        Text("COM", modifier = Modifier.weight(1f), style = matrixHeaderStyle(PlateCommercialYellowBg))
        Text("EV", modifier = Modifier.weight(1f), style = matrixHeaderStyle(PlateEvGreenBg))
        Text("Total", modifier = Modifier.weight(1.1f), style = matrixHeaderStyle(SignalCyan))
    }
}

@Composable
private fun matrixHeaderStyle(color: Color = TextMuted) =
    TelemetryMonoStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold, color = color)

@Composable
private fun MatrixRow(
    code: String,
    label: String,
    pvt: Int,
    com: Int,
    ev: Int,
    selected: Boolean,
    isTotal: Boolean = false,
    onClick: () -> Unit
) {
    val total = pvt + com + ev
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    selected -> SignalCyan.copy(alpha = 0.16f)
                    isTotal -> TacticalElevated
                    else -> Color.Transparent
                }
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(modifier = Modifier.weight(2.2f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                code,
                style = TelemetryMonoStyle.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isTotal) TextPrimary else SignalCyan
                )
            )
            if (!isTotal && label != code) {
                Spacer(Modifier.width(6.dp))
                Text(
                    label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall.copy(color = TextMuted)
                )
            }
        }
        listOf(pvt to 1f, com to 1f, ev to 1f, total to 1.1f).forEach { (n, w) ->
            Text(
                "$n",
                modifier = Modifier.weight(w),
                style = TelemetryMonoStyle.copy(
                    fontSize = 13.sp,
                    fontWeight = if (isTotal || n > 0) FontWeight.Bold else FontWeight.Normal,
                    color = if (n > 0 || isTotal) TextPrimary else TextMuted.copy(alpha = 0.6f)
                )
            )
        }
    }
}

@Composable
private fun ChipRowLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium.copy(color = TextMuted, fontWeight = FontWeight.Bold))
}

@Composable
private fun PortalChip(
    text: String,
    selected: Boolean,
    activeColor: Color = SignalCyan,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        color = if (selected) activeColor.copy(alpha = 0.2f) else TacticalSurface,
        shape = RoundedCornerShape(20.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) activeColor else TacticalBorder)
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge.copy(
                color = if (selected) activeColor else TextSecondary,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            ),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
        )
    }
}

@Composable
private fun PortalResultCard(log: VehicleLogEntity, timeFormat: TimeFormat, onClick: () -> Unit) {
    val category = log.plateCategoryEnum()
    Surface(
        onClick = onClick,
        color = TacticalSurface,
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, if (log.needsVerify) SignalAmber.copy(alpha = 0.7f) else TacticalBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("portal_result_${log.srNo}")
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ImageOrPlaceholder(
                    path = log.thumbnailPath,
                    description = "Plate image ${log.vehicleNumber}",
                    modifier = Modifier.size(width = 120.dp, height = 40.dp)
                )
                ImageOrPlaceholder(
                    path = log.vehicleImagePath,
                    description = "Vehicle image ${log.vehicleNumber}",
                    modifier = Modifier.size(width = 120.dp, height = 68.dp)
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                IndianPlateBadge(plateText = log.vehicleNumber, category = category)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Tag(log.mapperClassCode, SignalCyan)
                    Tag(category.displayName, categorySwatch(category).let { if (category == PlateCategory.PRIVATE) TextSecondary else it })
                    if (log.needsVerify) Tag("VERIFY", SignalAmber)
                }
                Text(
                    log.mapperClassName,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary)
                )
                Text(
                    "#${log.srNo} • ${log.date} • ${ExcelExporter.formatLogTime(log.time24, timeFormat)} • ${log.confidence}%",
                    style = TelemetryMonoStyle.copy(fontSize = 11.sp, color = TextMuted)
                )
            }
        }
    }
}

@Composable
private fun Tag(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.16f))
            .border(1.dp, color.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(text, style = TelemetryMonoStyle.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold, color = color))
    }
}

@Composable
private fun ImageOrPlaceholder(path: String?, description: String, modifier: Modifier) {
    val file = path?.let { File(it) }?.takeIf { it.exists() }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(CarbonBlack)
            .border(1.dp, TacticalElevated, RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center
    ) {
        if (file != null) {
            AsyncImage(
                model = file,
                contentDescription = description,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(Icons.Default.ImageNotSupported, contentDescription = "No image", tint = TextMuted.copy(alpha = 0.5f), modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun DownloadBar(
    count: Int,
    exportInProgress: ExportKind?,
    onDownload: (ExportKind) -> Unit,
    onShare: (ExportKind) -> Unit
) {
    Surface(color = TacticalSlate, border = androidx.compose.foundation.BorderStroke(1.dp, TacticalBorder)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                "Download $count vehicle${if (count == 1) "" else "s"} (search + filters applied) → Downloads/VehicleMapper",
                style = MaterialTheme.typography.labelSmall.copy(color = TextMuted)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                DownloadButton(
                    label = "Excel",
                    icon = Icons.Default.TableChart,
                    color = SignalEmerald,
                    busy = exportInProgress == ExportKind.EXCEL,
                    enabled = exportInProgress == null && count > 0,
                    onClick = { onDownload(ExportKind.EXCEL) },
                    modifier = Modifier.weight(1f).testTag("portal_download_excel")
                )
                ShareIconButton(enabled = exportInProgress == null && count > 0) { onShare(ExportKind.EXCEL) }
                DownloadButton(
                    label = "Images ZIP",
                    icon = Icons.Default.FolderZip,
                    color = SignalCyan,
                    busy = exportInProgress == ExportKind.IMAGES_ZIP,
                    enabled = exportInProgress == null && count > 0,
                    onClick = { onDownload(ExportKind.IMAGES_ZIP) },
                    modifier = Modifier.weight(1f).testTag("portal_download_zip")
                )
                ShareIconButton(enabled = exportInProgress == null && count > 0) { onShare(ExportKind.IMAGES_ZIP) }
            }
        }
    }
}

@Composable
private fun DownloadButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    color: Color,
    busy: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = color,
            contentColor = CarbonBlack,
            disabledContainerColor = TacticalElevated,
            disabledContentColor = TextMuted
        ),
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 10.dp),
        modifier = modifier.height(50.dp)
    ) {
        if (busy) {
            CircularProgressIndicator(color = CarbonBlack, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
        } else {
            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(6.dp))
        Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun ShareIconButton(enabled: Boolean, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(CircleShape)
            .background(TacticalSurface)
    ) {
        Icon(Icons.Default.Share, contentDescription = "Share", tint = if (enabled) TextPrimary else TextMuted)
    }
}

@Composable
private fun VehicleDetailDialog(
    log: VehicleLogEntity,
    timeFormat: TimeFormat,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val category = log.plateCategoryEnum()
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            color = TacticalSlate,
            shape = RoundedCornerShape(20.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, TacticalBorder),
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 720.dp)
                .testTag("portal_detail_dialog")
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Vehicle #${log.srNo}",
                        style = MaterialTheme.typography.titleLarge.copy(color = TextPrimary, fontWeight = FontWeight.Bold),
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = TextPrimary)
                    }
                }
                IndianPlateBadge(plateText = log.vehicleNumber, category = category)
                Text("Number plate", style = MaterialTheme.typography.labelMedium.copy(color = TextMuted))
                ImageOrPlaceholder(
                    path = log.thumbnailPath,
                    description = "Plate image",
                    modifier = Modifier.fillMaxWidth().aspectRatio(3.2f)
                )
                Text("Vehicle", style = MaterialTheme.typography.labelMedium.copy(color = TextMuted))
                ImageOrPlaceholder(
                    path = log.vehicleImagePath,
                    description = "Vehicle image",
                    modifier = Modifier.fillMaxWidth().aspectRatio(1.4f)
                )
                DetailRow("Mapper Class", log.mapperClassName)
                DetailRow("Plate Type", category.displayName)
                DetailRow("Date / Time", "${log.date}  ${ExcelExporter.formatLogTime(log.time24, timeFormat)}")
                DetailRow("Confidence", "${log.confidence}%")
                DetailRow("Status", if (log.needsVerify) "Verify (check the image)" else "Verified")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onEdit,
                        colors = ButtonDefaults.buttonColors(containerColor = SignalAmber, contentColor = CarbonBlack),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).height(48.dp)
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Edit / Fix", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onDelete,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).height(48.dp)
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, tint = SignalCrimson, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Delete", color = SignalCrimson, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodySmall.copy(color = TextMuted), modifier = Modifier.width(110.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium.copy(color = TextPrimary), modifier = Modifier.weight(1f))
    }
}
