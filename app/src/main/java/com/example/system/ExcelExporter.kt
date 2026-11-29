package com.example.system

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.data.VehicleLogEntity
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

/**
 * Pure-Kotlin OOXML (.xlsx) workbook generator producing Excel / Google Sheets compatible reports:
 * - Filename: Vehicle_Mapper_Report_YYYY-MM-DD.xlsx
 * - Sheet 1 `Vehicle_Logs`: Sr. No., Date, Time, Vehicle Number, Mapper Class, Plate Type, Confidence, Status
 * - Sheet 2 `Class_Summary`: Count per Mapper Class + Grand Total (with real SUM formula)
 * - Bold styled header row, explicit column widths, frozen top row, XML-escaped & formula-injection safe.
 */
object ExcelExporter {

    const val MIME_XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    fun defaultFileName(nowMillis: Long = System.currentTimeMillis()): String {
        val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMillis))
        return "Vehicle_Mapper_Report_$dateStr.xlsx"
    }

    fun exportToCacheAndBuildShareIntent(
        context: Context,
        logs: List<VehicleLogEntity>,
        classes: List<VehicleMapperClass>,
        timeFormat: TimeFormat
    ): Pair<File, Intent> {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(exportDir, defaultFileName())
        FileOutputStream(file).use { out ->
            writeWorkbook(out, logs, classes, timeFormat)
        }
        val uri: Uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = MIME_XLSX
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            putExtra(Intent.EXTRA_TEXT, "Vehicle Mapper ANPR Report (${logs.size} vehicles logged)")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return file to Intent.createChooser(shareIntent, "Share Vehicle Mapper Report")
    }

    fun writeWorkbook(
        outputStream: OutputStream,
        logs: List<VehicleLogEntity>,
        classes: List<VehicleMapperClass>,
        timeFormat: TimeFormat
    ) {
        val sheet1Xml = buildVehicleLogsSheetXml(logs, timeFormat)
        val sheet2Xml = buildClassSummarySheetXml(logs, classes)

        ZipOutputStream(outputStream).use { zip ->
            writeZipText(zip, "[Content_Types].xml", CONTENT_TYPES_XML)
            writeZipText(zip, "_rels/.rels", ROOT_RELS_XML)
            writeZipText(zip, "xl/workbook.xml", WORKBOOK_XML)
            writeZipText(zip, "xl/_rels/workbook.xml.rels", WORKBOOK_RELS_XML)
            writeZipText(zip, "xl/styles.xml", STYLES_XML)
            writeZipText(zip, "xl/worksheets/sheet1.xml", sheet1Xml)
            writeZipText(zip, "xl/worksheets/sheet2.xml", sheet2Xml)
        }
    }

    private fun writeZipText(zip: ZipOutputStream, entryName: String, content: String) {
        zip.putNextEntry(ZipEntry(entryName))
        zip.write(content.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun buildVehicleLogsSheetXml(
        logs: List<VehicleLogEntity>,
        timeFormat: TimeFormat
    ): String {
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
    <col min="1" max="1" width="10" customWidth="1"/>
    <col min="2" max="2" width="14" customWidth="1"/>
    <col min="3" max="3" width="14" customWidth="1"/>
    <col min="4" max="4" width="20" customWidth="1"/>
    <col min="5" max="5" width="38" customWidth="1"/>
    <col min="6" max="6" width="15" customWidth="1"/>
    <col min="7" max="7" width="14" customWidth="1"/>
    <col min="8" max="8" width="14" customWidth="1"/>
  </cols>
  <sheetData>
"""
        )

        // Row 1: Bold Styled Header
        val headers = listOf(
            "Sr. No.", "Date", "Time", "Vehicle Number",
            "Mapper Class", "Plate Type", "Confidence %", "Status"
        )
        sb.append("""    <row r="1" ht="24" customHeight="1">""")
        headers.forEachIndexed { colIdx, title ->
            val ref = "${colLetter(colIdx)}1"
            sb.append(inlineStringCell(ref, title, styleId = 1))
        }
        sb.append("</row>\n")

        // Data Rows
        logs.forEachIndexed { idx, log ->
            val rowNum = idx + 2
            val formattedTime = formatLogTime(log.time24, timeFormat)
            val status = if (log.needsVerify) "Verify" else "Verified"
            val rowStyle = if (log.needsVerify) 3 else 0
            sb.append("""    <row r="$rowNum">""")
            sb.append(numericCell("A$rowNum", log.srNo, styleId = rowStyle))
            sb.append(inlineStringCell("B$rowNum", log.date, styleId = rowStyle))
            sb.append(inlineStringCell("C$rowNum", formattedTime, styleId = rowStyle))
            sb.append(inlineStringCell("D$rowNum", log.vehicleNumber, styleId = rowStyle))
            sb.append(inlineStringCell("E$rowNum", log.mapperClassName, styleId = rowStyle))
            sb.append(inlineStringCell("F$rowNum", log.plateCategoryEnum().displayName, styleId = rowStyle))
            sb.append(numericCell("G$rowNum", log.confidence, styleId = rowStyle))
            sb.append(inlineStringCell("H$rowNum", status, styleId = rowStyle))
            sb.append("</row>\n")
        }

        sb.append("  </sheetData>\n</worksheet>")
        return sb.toString()
    }

    private fun buildClassSummarySheetXml(
        logs: List<VehicleLogEntity>,
        classes: List<VehicleMapperClass>
    ): String {
        val countsByCode = logs.groupingBy { it.mapperClassCode }.eachCount()

        // Include all configured classes + any historic class codes present in logs
        val rows = LinkedHashMap<String, Pair<String, Int>>()
        for (cls in classes) {
            rows[cls.code] = cls.fullName to (countsByCode[cls.code] ?: 0)
        }
        for (log in logs) {
            if (log.mapperClassCode !in rows) {
                rows[log.mapperClassCode] = log.mapperClassName to (countsByCode[log.mapperClassCode] ?: 0)
            }
        }

        val sb = StringBuilder(2048)
        sb.append(
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetViews>
    <sheetView workbookViewId="0">
      <pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/>
    </sheetView>
  </sheetViews>
  <cols>
    <col min="1" max="1" width="14" customWidth="1"/>
    <col min="2" max="2" width="42" customWidth="1"/>
    <col min="3" max="3" width="16" customWidth="1"/>
  </cols>
  <sheetData>
    <row r="1" ht="24" customHeight="1">${inlineStringCell("A1", "Class Code", 1)}${inlineStringCell("B1", "Mapper Class", 1)}${inlineStringCell("C1", "Count", 1)}</row>
"""
        )

        var rowNum = 2
        for ((code, pair) in rows) {
            val (name, count) = pair
            sb.append("""    <row r="$rowNum">""")
            sb.append(inlineStringCell("A$rowNum", code, 0))
            sb.append(inlineStringCell("B$rowNum", name, 0))
            sb.append(numericCell("C$rowNum", count, 0))
            sb.append("</row>\n")
            rowNum++
        }

        val lastDataRow = (rowNum - 1).coerceAtLeast(2)
        val total = logs.size
        sb.append("""    <row r="$rowNum" ht="22" customHeight="1">""")
        sb.append(inlineStringCell("A$rowNum", "TOTAL", 2))
        sb.append(inlineStringCell("B$rowNum", "Grand Total", 2))
        sb.append("""<c r="C$rowNum" s="2"><f>SUM(C2:C$lastDataRow)</f><v>$total</v></c>""")
        sb.append("</row>\n")

        sb.append("  </sheetData>\n</worksheet>")
        return sb.toString()
    }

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

    private fun colLetter(index: Int): String = ('A' + index).toString()

    private fun inlineStringCell(ref: String, raw: String, styleId: Int): String {
        val safe = escapeXml(neutralizeSpreadsheetFormula(raw))
        return """<c r="$ref" t="inlineStr" s="$styleId"><is><t>$safe</t></is></c>"""
    }

    private fun numericCell(ref: String, value: Int, styleId: Int): String =
        """<c r="$ref" s="$styleId"><v>$value</v></c>"""

    /**
     * Prevents spreadsheet formula injection when exporting user-edited plate/class strings.
     */
    private fun neutralizeSpreadsheetFormula(value: String): String {
        if (value.isEmpty()) return value
        return when (value[0]) {
            '=', '+', '-', '@', '\t', '\r' -> "'$value"
            else -> value
        }
    }

    private fun escapeXml(input: String): String = buildString(input.length) {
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

    private const val CONTENT_TYPES_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
  <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
  <Override PartName="/xl/worksheets/sheet2.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
  <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
</Types>"""

    private const val ROOT_RELS_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>"""

    private const val WORKBOOK_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
          xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets>
    <sheet name="Vehicle_Logs" sheetId="1" r:id="rId1"/>
    <sheet name="Class_Summary" sheetId="2" r:id="rId2"/>
  </sheets>
</workbook>"""

    private const val WORKBOOK_RELS_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet2.xml"/>
  <Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>"""

    // Style 0 = Normal, Style 1 = Bold White Header on Navy, Style 2 = Bold Total Row, Style 3 = Amber Verify Row
    private const val STYLES_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <fonts count="3">
    <font><sz val="11"/><name val="Calibri"/></font>
    <font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font>
    <font><b/><sz val="11"/><color rgb="FF0F172A"/><name val="Calibri"/></font>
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
  <cellXfs count="4">
    <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
    <xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1"/>
    <xf numFmtId="0" fontId="2" fillId="3" borderId="0" xfId="0" applyFont="1" applyFill="1"/>
    <xf numFmtId="0" fontId="0" fillId="4" borderId="0" xfId="0" applyFill="1"/>
  </cellXfs>
</styleSheet>"""
}
