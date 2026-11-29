package com.example.system

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.data.VehicleLogEntity
import com.example.domain.PlateCategory
import com.example.domain.TimeFormat
import com.example.domain.VehicleMapperClass
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** JPEG bytes + pixel size of an image to embed in the workbook. */
class ExportImage(val bytes: ByteArray, val widthPx: Int, val heightPx: Int)

/**
 * Pure-Kotlin OOXML (.xlsx) workbook generator (Excel / Google Sheets / LibreOffice compatible).
 *
 * Sheets:
 *  1. `All_Vehicles`   every log with the cropped plate image embedded in the row
 *  2. `Class_Summary`  Mapper Class x Private / Commercial / EV counts with live SUM formulas
 *  3. One sheet per Mapper Class that has vehicles (e.g. `C4 Class 4`)
 *  4. One sheet per plate type that has vehicles (`Private`, `Commercial`, `EV`)
 *
 * Every vehicle sheet has a bold frozen header, filter buttons, an amber "Verify" row style and an
 * `Image File` column that matches the folder layout of the images ZIP ([ImagesZipExporter]).
 */
object ExcelExporter {

    const val MIME_XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    private const val IMAGE_COL_INDEX = 9          // column J (0-based) holds the embedded plate image
    private const val IMAGE_MAX_W_PX = 150
    private const val IMAGE_MAX_H_PX = 40
    private const val IMAGE_ROW_HEIGHT_PT = 34
    private const val EMU_PER_PX = 9525L

    private val VEHICLE_HEADERS = listOf(
        "Sr. No.", "Date", "Time", "Vehicle Number", "Class Code", "Mapper Class",
        "Plate Type", "Confidence %", "Status", "Plate Image", "Image File"
    )
    private val VEHICLE_COL_WIDTHS = listOf(9, 12, 13, 18, 11, 38, 13, 13, 11, 23, 40)

    fun defaultFileName(nowMillis: Long = System.currentTimeMillis()): String {
        val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMillis))
        return "Vehicle_Mapper_Report_$dateStr.xlsx"
    }

    fun exportToCacheAndBuildShareIntent(
        context: Context,
        logs: List<VehicleLogEntity>,
        classes: List<VehicleMapperClass>,
        timeFormat: TimeFormat,
        imageLoader: ((VehicleLogEntity) -> ExportImage?)? = null
    ): Pair<File, Intent> {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(exportDir, defaultFileName())
        FileOutputStream(file).use { out ->
            writeWorkbook(out, logs, classes, timeFormat, imageLoader)
        }
        return file to buildShareIntent(context, file, MIME_XLSX, "Vehicle Mapper ANPR Report (${logs.size} vehicles)")
    }

    fun buildShareIntent(context: Context, file: File, mime: String, text: String): Intent {
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            putExtra(Intent.EXTRA_TEXT, text)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(shareIntent, "Share ${file.name}")
    }

    // ------------------------------------------------------------------ workbook

    private class SheetSpec(val name: String, val xml: String, val drawingXml: String?, val drawingRels: String?)

    private class EmbeddedImage(val mediaIndex: Int, val widthPx: Int, val heightPx: Int)

    fun writeWorkbook(
        outputStream: OutputStream,
        logs: List<VehicleLogEntity>,
        classes: List<VehicleMapperClass>,
        timeFormat: TimeFormat,
        imageLoader: ((VehicleLogEntity) -> ExportImage?)? = null
    ) {
        ZipOutputStream(outputStream).use { zip ->
            // 1. Stream plate images into xl/media first (one copy per log, shared by all sheets)
            val images = HashMap<Long, EmbeddedImage>()
            if (imageLoader != null) {
                var mediaIndex = 1
                for (log in logs) {
                    val img = runCatching { imageLoader(log) }.getOrNull() ?: continue
                    if (img.widthPx <= 0 || img.heightPx <= 0 || img.bytes.isEmpty()) continue
                    zip.putNextEntry(ZipEntry("xl/media/image$mediaIndex.jpeg"))
                    zip.write(img.bytes)
                    zip.closeEntry()
                    images[log.id] = EmbeddedImage(mediaIndex, img.widthPx, img.heightPx)
                    mediaIndex++
                }
            }

            // 2. Build sheets
            val sheets = ArrayList<SheetSpec>()
            val usedNames = HashSet<String>()
            fun uniqueName(raw: String): String {
                val base = sanitizeSheetName(raw)
                var name = base
                var n = 2
                while (name.lowercase(Locale.US) in usedNames) {
                    val suffix = " ($n)"
                    name = base.take(31 - suffix.length) + suffix
                    n++
                }
                usedNames.add(name.lowercase(Locale.US))
                return name
            }

            fun addVehicleSheet(rawName: String, rows: List<VehicleLogEntity>) {
                val name = uniqueName(rawName)
                val (xml, drawing, rels) = buildVehicleSheet(rows, timeFormat, images)
                sheets.add(SheetSpec(name, xml, drawing, rels))
            }

            addVehicleSheet("All_Vehicles", logs)
            sheets.add(SheetSpec(uniqueName("Class_Summary"), buildClassSummarySheetXml(logs, classes), null, null))

            // Class-wise sheets (configured order first, then any historic class codes)
            val classOrder = LinkedHashMap<String, String>()
            classes.forEach { classOrder[it.code] = it.shortLabel }
            logs.forEach { if (it.mapperClassCode !in classOrder) classOrder[it.mapperClassCode] = it.mapperClassCode }
            for ((code, short) in classOrder) {
                val rows = logs.filter { it.mapperClassCode == code }
                if (rows.isEmpty()) continue
                val label = if (short.equals(code, ignoreCase = true)) code else "$code $short"
                addVehicleSheet(label, rows)
            }

            // Plate-type sheets: Private / Commercial / EV
            for (cat in PlateCategory.entries) {
                val rows = logs.filter { it.plateCategoryEnum() == cat }
                if (rows.isNotEmpty()) addVehicleSheet(cat.displayName, rows)
            }

            // 3. Package parts
            writeZipText(zip, "[Content_Types].xml", contentTypesXml(sheets))
            writeZipText(zip, "_rels/.rels", ROOT_RELS_XML)
            writeZipText(zip, "xl/workbook.xml", workbookXml(sheets))
            writeZipText(zip, "xl/_rels/workbook.xml.rels", workbookRelsXml(sheets.size))
            writeZipText(zip, "xl/styles.xml", STYLES_XML)
            sheets.forEachIndexed { i, sheet ->
                val n = i + 1
                writeZipText(zip, "xl/worksheets/sheet$n.xml", sheet.xml)
                if (sheet.drawingXml != null && sheet.drawingRels != null) {
                    writeZipText(
                        zip,
                        "xl/worksheets/_rels/sheet$n.xml.rels",
                        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/drawing" Target="../drawings/drawing$n.xml"/></Relationships>"""
                    )
                    writeZipText(zip, "xl/drawings/drawing$n.xml", sheet.drawingXml)
                    writeZipText(zip, "xl/drawings/_rels/drawing$n.xml.rels", sheet.drawingRels)
                }
            }
        }
    }

    private fun writeZipText(zip: ZipOutputStream, entryName: String, content: String) {
        zip.putNextEntry(ZipEntry(entryName))
        zip.write(content.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    /** Returns (sheet xml, drawing xml or null, drawing rels xml or null). */
    private fun buildVehicleSheet(
        logs: List<VehicleLogEntity>,
        timeFormat: TimeFormat,
        images: Map<Long, EmbeddedImage>
    ): Triple<String, String?, String?> {
        val lastCol = colLetter(VEHICLE_HEADERS.size - 1)
        val lastRow = (logs.size + 1).coerceAtLeast(1)
        val sb = StringBuilder(4096 + logs.size * 700)
        sb.append(
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheetPr><pageSetUpPr fitToPage="1"/></sheetPr>
  <dimension ref="A1:$lastCol$lastRow"/>
  <sheetViews>
    <sheetView workbookViewId="0">
      <pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/>
    </sheetView>
  </sheetViews>
  <cols>
"""
        )
        VEHICLE_COL_WIDTHS.forEachIndexed { i, w ->
            sb.append("""    <col min="${i + 1}" max="${i + 1}" width="$w" customWidth="1"/>""").append('\n')
        }
        sb.append("  </cols>\n  <sheetData>\n")

        sb.append("""    <row r="1" ht="24" customHeight="1">""")
        VEHICLE_HEADERS.forEachIndexed { colIdx, title ->
            sb.append(inlineStringCell("${colLetter(colIdx)}1", title, styleId = 1))
        }
        sb.append("</row>\n")

        val drawing = StringBuilder()
        val drawingRels = StringBuilder()
        var picCount = 0

        logs.forEachIndexed { idx, log ->
            val rowNum = idx + 2
            val status = if (log.needsVerify) "Verify" else "Verified"
            val st = if (log.needsVerify) 3 else 0
            val img = images[log.id]
            val rowAttrs = if (img != null) """ ht="$IMAGE_ROW_HEIGHT_PT" customHeight="1"""" else ""
            sb.append("""    <row r="$rowNum"$rowAttrs>""")
            sb.append(numericCell("A$rowNum", log.srNo, st))
            sb.append(inlineStringCell("B$rowNum", log.date, st))
            sb.append(inlineStringCell("C$rowNum", formatLogTime(log.time24, timeFormat), st))
            sb.append(inlineStringCell("D$rowNum", log.vehicleNumber, if (log.needsVerify) 3 else 4))
            sb.append(inlineStringCell("E$rowNum", log.mapperClassCode, st))
            sb.append(inlineStringCell("F$rowNum", log.mapperClassName, st))
            sb.append(inlineStringCell("G$rowNum", log.plateCategoryEnum().displayName, st))
            sb.append(numericCell("H$rowNum", log.confidence, st))
            sb.append(inlineStringCell("I$rowNum", status, st))
            sb.append(inlineStringCell("J$rowNum", if (img != null) "" else "No image", st))
            sb.append(
                inlineStringCell(
                    "K$rowNum",
                    if (log.thumbnailPath != null) ImagesZipExporter.zipImagePath(log, ImagesZipExporter.ImageKind.PLATE) else "",
                    st
                )
            )
            sb.append("</row>\n")

            if (img != null) {
                picCount++
                val scale = minOf(IMAGE_MAX_W_PX.toFloat() / img.widthPx, IMAGE_MAX_H_PX.toFloat() / img.heightPx, 1f)
                val cx = (img.widthPx * scale).toLong().coerceAtLeast(1) * EMU_PER_PX
                val cy = (img.heightPx * scale).toLong().coerceAtLeast(1) * EMU_PER_PX
                drawingRels.append(
                    """<Relationship Id="rId$picCount" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="../media/image${img.mediaIndex}.jpeg"/>"""
                )
                drawing.append(
                    """<xdr:oneCellAnchor><xdr:from><xdr:col>$IMAGE_COL_INDEX</xdr:col><xdr:colOff>38100</xdr:colOff><xdr:row>${rowNum - 1}</xdr:row><xdr:rowOff>28575</xdr:rowOff></xdr:from><xdr:ext cx="$cx" cy="$cy"/><xdr:pic><xdr:nvPicPr><xdr:cNvPr id="${picCount + 1}" name="Plate ${log.srNo}"/><xdr:cNvPicPr><a:picLocks noChangeAspect="1"/></xdr:cNvPicPr></xdr:nvPicPr><xdr:blipFill><a:blip r:embed="rId$picCount"/><a:stretch><a:fillRect/></a:stretch></xdr:blipFill><xdr:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="$cx" cy="$cy"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></xdr:spPr></xdr:pic><xdr:clientData/></xdr:oneCellAnchor>"""
                )
            }
        }

        sb.append("  </sheetData>\n")
        sb.append("""  <autoFilter ref="A1:$lastCol$lastRow"/>""").append('\n')
        sb.append("""  <pageMargins left="0.4" right="0.4" top="0.5" bottom="0.5" header="0.3" footer="0.3"/>""").append('\n')
        sb.append("""  <pageSetup paperSize="9" orientation="landscape" fitToWidth="1" fitToHeight="0"/>""").append('\n')
        if (picCount > 0) sb.append("""  <drawing r:id="rId1"/>""").append('\n')
        sb.append("</worksheet>")

        if (picCount == 0) return Triple(sb.toString(), null, null)
        val drawingXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<xdr:wsDr xmlns:xdr="http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">$drawing</xdr:wsDr>"""
        val relsXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">$drawingRels</Relationships>"""
        return Triple(sb.toString(), drawingXml, relsXml)
    }

    /** Class x plate-type matrix with live SUM formulas, followed by a plate-type totals table. */
    private fun buildClassSummarySheetXml(
        logs: List<VehicleLogEntity>,
        classes: List<VehicleMapperClass>
    ): String {
        val rows = LinkedHashMap<String, String>()
        classes.forEach { rows[it.code] = it.fullName }
        logs.forEach { if (it.mapperClassCode !in rows) rows[it.mapperClassCode] = it.mapperClassName }
        val counts = logs.groupingBy { it.mapperClassCode to it.plateCategoryEnum() }.eachCount()
        val cats = PlateCategory.entries // PRIVATE, COMMERCIAL, EV -> columns C, D, E

        val sb = StringBuilder(4096)
        sb.append(
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetViews>
    <sheetView workbookViewId="0">
      <pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/>
    </sheetView>
  </sheetViews>
  <cols>
    <col min="1" max="1" width="13" customWidth="1"/>
    <col min="2" max="2" width="44" customWidth="1"/>
    <col min="3" max="6" width="13" customWidth="1"/>
  </cols>
  <sheetData>
"""
        )
        sb.append("""    <row r="1" ht="24" customHeight="1">""")
        listOf("Class Code", "Mapper Class", "Private", "Commercial", "EV", "Total").forEachIndexed { i, h ->
            sb.append(inlineStringCell("${colLetter(i)}1", h, 1))
        }
        sb.append("</row>\n")

        var rowNum = 2
        for ((code, name) in rows) {
            sb.append("""    <row r="$rowNum">""")
            sb.append(inlineStringCell("A$rowNum", code, 0))
            sb.append(inlineStringCell("B$rowNum", name, 0))
            var rowTotal = 0
            cats.forEachIndexed { i, cat ->
                val c = counts[code to cat] ?: 0
                rowTotal += c
                sb.append(numericCell("${colLetter(2 + i)}$rowNum", c, 0))
            }
            sb.append(formulaCell("F$rowNum", "SUM(C$rowNum:E$rowNum)", rowTotal, 2))
            sb.append("</row>\n")
            rowNum++
        }
        val lastDataRow = (rowNum - 1).coerceAtLeast(2)
        sb.append("""    <row r="$rowNum" ht="22" customHeight="1">""")
        sb.append(inlineStringCell("A$rowNum", "TOTAL", 2))
        sb.append(inlineStringCell("B$rowNum", "Grand Total", 2))
        cats.forEachIndexed { i, cat ->
            val col = colLetter(2 + i)
            sb.append(formulaCell("$col$rowNum", "SUM(${col}2:$col$lastDataRow)", logs.count { it.plateCategoryEnum() == cat }, 2))
        }
        sb.append(formulaCell("F$rowNum", "SUM(F2:F$lastDataRow)", logs.size, 2))
        sb.append("</row>\n")

        // Plate type totals table
        rowNum += 2
        sb.append("""    <row r="$rowNum" ht="24" customHeight="1">""")
        sb.append(inlineStringCell("A$rowNum", "Plate Type", 1))
        sb.append(inlineStringCell("B$rowNum", "Meaning", 1))
        sb.append(inlineStringCell("C$rowNum", "Count", 1))
        sb.append("</row>\n")
        val meaning = mapOf(
            PlateCategory.PRIVATE to "White plate - private / non-transport",
            PlateCategory.COMMERCIAL to "Yellow plate - commercial / transport",
            PlateCategory.EV to "Green plate - electric vehicle"
        )
        val typeStart = rowNum + 1
        for (cat in cats) {
            rowNum++
            sb.append("""    <row r="$rowNum">""")
            sb.append(inlineStringCell("A$rowNum", cat.displayName, 0))
            sb.append(inlineStringCell("B$rowNum", meaning[cat] ?: "", 0))
            sb.append(numericCell("C$rowNum", logs.count { it.plateCategoryEnum() == cat }, 0))
            sb.append("</row>\n")
        }
        rowNum++
        sb.append("""    <row r="$rowNum">""")
        sb.append(inlineStringCell("A$rowNum", "TOTAL", 2))
        sb.append(inlineStringCell("B$rowNum", "All plate types", 2))
        sb.append(formulaCell("C$rowNum", "SUM(C$typeStart:C${rowNum - 1})", logs.size, 2))
        sb.append("</row>\n")
        rowNum += 2
        sb.append("""    <row r="$rowNum">""")
        sb.append(inlineStringCell("A$rowNum", "Needs verify", 3))
        sb.append(inlineStringCell("B$rowNum", "Rows marked Verify (check the plate image)", 3))
        sb.append(numericCell("C$rowNum", logs.count { it.needsVerify }, 3))
        sb.append("</row>\n")

        sb.append("  </sheetData>\n</worksheet>")
        return sb.toString()
    }

    // ------------------------------------------------------------------ helpers

    fun formatLogTime(time24: String, timeFormat: TimeFormat): String {
        if (timeFormat == TimeFormat.H24) return time24
        val parts = time24.split(":")
        if (parts.size < 2) return time24
        val hour24 = parts[0].toIntOrNull() ?: return time24
        val min = parts[1]
        val sec = parts.getOrNull(2) ?: "00"
        val amPm = if (hour24 >= 12) "PM" else "AM"
        val hour12 = when {
            hour24 == 0 -> 12
            hour24 > 12 -> hour24 - 12
            else -> hour24
        }
        return String.format(Locale.US, "%02d:%s:%s %s", hour12, min, sec, amPm)
    }

    fun sanitizeSheetName(raw: String): String {
        val cleaned = raw.replace(Regex("[\\[\\]:*?/\\\\]"), " ").trim().trim('\'')
        return cleaned.ifEmpty { "Sheet" }.take(31)
    }

    private fun colLetter(index: Int): String {
        var n = index
        val sb = StringBuilder()
        do {
            sb.insert(0, ('A' + (n % 26)))
            n = n / 26 - 1
        } while (n >= 0)
        return sb.toString()
    }

    private fun inlineStringCell(ref: String, raw: String, styleId: Int): String {
        val safe = escapeXml(neutralizeSpreadsheetFormula(raw))
        return """<c r="$ref" t="inlineStr" s="$styleId"><is><t xml:space="preserve">$safe</t></is></c>"""
    }

    private fun numericCell(ref: String, value: Int, styleId: Int): String =
        """<c r="$ref" s="$styleId"><v>$value</v></c>"""

    private fun formulaCell(ref: String, formula: String, cached: Int, styleId: Int): String =
        """<c r="$ref" s="$styleId"><f>$formula</f><v>$cached</v></c>"""

    /** Prevents spreadsheet formula injection when exporting user-edited plate/class strings. */
    private fun neutralizeSpreadsheetFormula(value: String): String {
        if (value.isEmpty()) return value
        return when (value[0]) {
            '=', '+', '-', '@', '\t', '\r' -> "'$value"
            else -> value
        }
    }

    fun escapeXml(input: String): String = buildString(input.length) {
        for (ch in input) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> if (ch.code >= 0x20 || ch == '\n') append(ch)
            }
        }
    }

    private fun contentTypesXml(sheets: List<SheetSpec>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Default Extension="jpeg" ContentType="image/jpeg"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
  <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
""")
        sheets.forEachIndexed { i, s ->
            val n = i + 1
            append("""  <Override PartName="/xl/worksheets/sheet$n.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""").append('\n')
            if (s.drawingXml != null) {
                append("""  <Override PartName="/xl/drawings/drawing$n.xml" ContentType="application/vnd.openxmlformats-officedocument.drawing+xml"/>""").append('\n')
            }
        }
        append("</Types>")
    }

    private fun workbookXml(sheets: List<SheetSpec>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets>
""")
        sheets.forEachIndexed { i, s ->
            append("""    <sheet name="${escapeXml(s.name)}" sheetId="${i + 1}" r:id="rId${i + 1}"/>""").append('\n')
        }
        append("  </sheets>\n  <definedNames>\n")
        sheets.forEachIndexed { i, s ->
            val ref = Regex("""<autoFilter ref="([A-Z]+[0-9]+):([A-Z]+)([0-9]+)"/>""").find(s.xml) ?: return@forEachIndexed
            val (start, endCol, endRow) = ref.destructured
            val startCol = start.takeWhile { it.isLetter() }
            val startRow = start.dropWhile { it.isLetter() }
            val quoted = "'" + s.name.replace("'", "''") + "'"
            append(
                """    <definedName name="_xlnm._FilterDatabase" localSheetId="$i" hidden="1">${escapeXml("$quoted!\$$startCol\$$startRow:\$$endCol\$$endRow")}</definedName>"""
            ).append('\n')
        }
        append("  </definedNames>\n</workbook>")
    }

    private fun workbookRelsXml(sheetCount: Int): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
""")
        for (n in 1..sheetCount) {
            append("""  <Relationship Id="rId$n" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet$n.xml"/>""").append('\n')
        }
        append("""  <Relationship Id="rId${sheetCount + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>""").append('\n')
        append("</Relationships>")
    }

    private const val ROOT_RELS_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>"""

    // Style 0 = Normal, 1 = Bold White Header on Navy, 2 = Bold Total Row, 3 = Amber Verify Row,
    // 4 = Bold plate number. All styles are vertically centred so text lines up with the plate images.
    private const val STYLES_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <fonts count="4">
    <font><sz val="11"/><name val="Calibri"/></font>
    <font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font>
    <font><b/><sz val="11"/><color rgb="FF0F172A"/><name val="Calibri"/></font>
    <font><b/><sz val="12"/><color rgb="FF0F172A"/><name val="Calibri"/></font>
  </fonts>
  <fills count="5">
    <fill><patternFill patternType="none"/></fill>
    <fill><patternFill patternType="gray125"/></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FF0F172A"/><bgColor indexed="64"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFE2E8F0"/><bgColor indexed="64"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFFEF3C7"/><bgColor indexed="64"/></patternFill></fill>
  </fills>
  <borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>
  <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
  <cellXfs count="5">
    <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0" applyAlignment="1"><alignment vertical="center"/></xf>
    <xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1" applyAlignment="1"><alignment vertical="center"/></xf>
    <xf numFmtId="0" fontId="2" fillId="3" borderId="0" xfId="0" applyFont="1" applyFill="1" applyAlignment="1"><alignment vertical="center"/></xf>
    <xf numFmtId="0" fontId="0" fillId="4" borderId="0" xfId="0" applyFill="1" applyAlignment="1"><alignment vertical="center"/></xf>
    <xf numFmtId="0" fontId="3" fillId="0" borderId="0" xfId="0" applyFont="1" applyAlignment="1"><alignment vertical="center"/></xf>
  </cellXfs>
  <cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>
</styleSheet>"""
}
