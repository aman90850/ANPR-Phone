package com.example

import com.example.anpr.AutoPlateLocator
import com.example.anpr.IndianPlateParser
import com.example.anpr.OcrLine
import com.example.anpr.PixelBox
import com.example.anpr.PlateOcrRead
import com.example.anpr.PlateVoter
import com.example.anpr.VehicleTracker
import com.example.data.VehicleLogEntity
import com.example.domain.DefaultVehicleClasses
import com.example.domain.PlateCategory
import com.example.domain.TimeFormat
import com.example.system.ExcelExporter
import com.example.system.ExportImage
import com.example.system.ImagesZipExporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

class AnprPipelineUnitTest {

    @Test
    fun parsesStandardAndOcrConfusedIndianPlates() {
        val clean = IndianPlateParser.extractBestPlate("IND HR 26 DQ 5551")
        assertNotNull(clean)
        assertEquals("HR 26 DQ 5551", clean!!.formatted)

        // Position-aware OCR fixes: O->0 in district/number, S->5, B->8, 0->O in series
        val noisy = IndianPlateParser.extractBestPlate("DL 01 CA 5B8O")
        assertNotNull(noisy)
        assertEquals("DL 01 CA 5880", noisy!!.formatted)

        // Two-line plate parsing
        val twoLine = IndianPlateParser.extractBestPlate("MH 12\nDE 1433")
        assertNotNull(twoLine)
        assertEquals("MH 12 DE 1433", twoLine!!.formatted)

        // Single-letter and three-letter series
        val singleSeries = IndianPlateParser.extractBestPlate("KA 05 M 9021")
        assertEquals("KA 05 M 9021", singleSeries?.formatted)

        val tripleSeries = IndianPlateParser.extractBestPlate("TN 09 ABC 4321")
        assertEquals("TN 09 ABC 4321", tripleSeries?.formatted)
    }

    @Test
    fun parsesBhSeriesPlates() {
        val bh = IndianPlateParser.extractBestPlate("22 BH 1234 AA")
        assertNotNull(bh)
        assertTrue(bh!!.isBhSeries)
        assertEquals("22 BH 1234 AA", bh.formatted)
    }

    @Test
    fun correctsStateCodeWithinLevenshteinOne() {
        // "MQ" -> distance 1 to "MH" or "MP" or "ML" (all valid Indian codes)
        val resolved = IndianPlateParser.resolveStateCode("MQ")
        assertNotNull(resolved)
        assertTrue(resolved!!.second)
        assertTrue(resolved.first in IndianPlateParser.INDIAN_STATE_CODES)
    }

    @Test
    fun voterAutoAcceptsWhenConfidentAndTwoReadsAgree() {
        val p1 = IndianPlateParser.extractBestPlate("HR 26 DQ 5551")!!
        val p2 = IndianPlateParser.extractBestPlate("HR 26 DQ 5551")!!
        val p3 = IndianPlateParser.extractBestPlate("HR 26 DQ 5557")!!

        val voted = PlateVoter.vote(
            reads = listOf(
                PlateOcrRead(p1, 90, 120f),
                PlateOcrRead(p2, 88, 115f),
                PlateOcrRead(p3, 72, 95f)
            ),
            confidenceThreshold = 70
        )
        assertNotNull(voted)
        assertEquals("HR 26 DQ 5551", voted!!.formattedPlate)
        assertTrue(voted.autoAccept)
        assertTrue(voted.agreeingReads >= 2)
    }

    @Test
    fun voterFlagsSingleReadAsVerify() {
        val p1 = IndianPlateParser.extractBestPlate("RJ 14 CG 7788")!!
        val voted = PlateVoter.vote(
            reads = listOf(PlateOcrRead(p1, 82, 90f)),
            confidenceThreshold = 70
        )
        assertNotNull(voted)
        assertFalse(voted!!.autoAccept)
    }

    @Test
    fun trackerDeduplicatesTrackIdAndPlateCooldown() {
        val tracker = VehicleTracker()
        val now = 100_000L
        assertTrue(tracker.canLogVehicle(trackId = 1, compactPlate = "HR26DQ5551", cooldownSeconds = 20, nowMs = now))
        // Same track ID blocked
        assertFalse(tracker.canLogVehicle(trackId = 1, compactPlate = "MH12DE1433", cooldownSeconds = 20, nowMs = now + 500))
        // Same plate within cooldown blocked even on new track ID
        assertFalse(tracker.canLogVehicle(trackId = 2, compactPlate = "HR26DQ5551", cooldownSeconds = 20, nowMs = now + 5_000))
        // Same plate allowed after cooldown expires
        assertTrue(tracker.canLogVehicle(trackId = 3, compactPlate = "HR26DQ5551", cooldownSeconds = 20, nowMs = now + 21_000))
    }

    private fun sampleLog(id: Long, plate: String, cls: String, cat: PlateCategory, thumb: String? = null) =
        VehicleLogEntity(
            id = id,
            srNo = id.toInt(),
            date = "28-11-2026",
            time24 = "14:05:10",
            timestampMillis = 1795886479986L,
            vehicleNumber = plate,
            mapperClassCode = cls,
            mapperClassName = DefaultVehicleClasses.ALL.first { it.code == cls }.fullName,
            plateCategory = cat.name,
            confidence = 92,
            needsVerify = false,
            thumbnailPath = thumb
        )

    private fun unzip(bytes: ByteArray): Map<String, String> {
        val entries = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                entries[entry.name] = zis.readBytes().toString(Charsets.UTF_8)
                entry = zis.nextEntry
            }
        }
        return entries
    }

    @Test
    fun excelExporterProducesClassAndPlateTypeSheets() {
        val logs = listOf(
            sampleLog(1, "HR 26 DQ 5551", "C4", PlateCategory.PRIVATE, thumb = "/x/p1.jpg"),
            sampleLog(2, "UP 16 T 4321", "C7", PlateCategory.COMMERCIAL),
            sampleLog(3, "DL 01 EV 0001", "C4", PlateCategory.EV)
        )
        val out = ByteArrayOutputStream()
        ExcelExporter.writeWorkbook(out, logs, DefaultVehicleClasses.ALL, TimeFormat.AMPM) { log ->
            if (log.thumbnailPath != null) ExportImage(byteArrayOf(1, 2, 3), 300, 90) else null
        }
        val entries = unzip(out.toByteArray())
        val workbook = entries["xl/workbook.xml"]!!

        assertTrue(entries["xl/worksheets/sheet1.xml"]!!.contains("HR 26 DQ 5551"))
        assertTrue(entries["xl/worksheets/sheet1.xml"]!!.contains("02:05:10 PM"))
        assertTrue(entries["xl/worksheets/sheet2.xml"]!!.contains("Grand Total"))
        assertTrue(entries["xl/worksheets/sheet2.xml"]!!.contains("SUM(C2:"))
        assertTrue(workbook.contains("C4 Class 4"))
        assertTrue(workbook.contains("C7 Class 7"))
        assertTrue(workbook.contains("name=\"Private\""))
        assertTrue(workbook.contains("name=\"Commercial\""))
        assertTrue(workbook.contains("name=\"EV\""))
        assertTrue(entries.containsKey("xl/media/image1.jpeg"))
        assertTrue(entries.containsKey("xl/drawings/drawing1.xml"))
    }

    @Test
    fun locatorFindsOneAndTwoLinePlatesWithBoxes() {
        val single = AutoPlateLocator.locate(
            listOf(
                OcrLine("TATA", PixelBox(400, 300, 520, 340), 0),
                OcrLine("UP 16 AB 1234", PixelBox(380, 620, 700, 680), 1)
            ),
            1080, 1920
        )
        assertEquals(1, single.size)
        assertEquals("UP 16 AB 1234", single[0].parsed.formatted)
        assertEquals(PixelBox(380, 620, 700, 680), single[0].plateBox)

        val twoLine = AutoPlateLocator.locate(
            listOf(
                OcrLine("HR 55", PixelBox(500, 900, 620, 950), 0),
                OcrLine("K 9087", PixelBox(490, 955, 640, 1005), 1)
            ),
            1080, 1920
        )
        assertEquals("HR 55 K 9087", twoLine.first().parsed.formatted)
    }

    @Test
    fun imagesZipUsesClassAndPlateTypeFolders() {
        val log = sampleLog(7, "UP 16 T 4321", "C7", PlateCategory.COMMERCIAL)
        assertEquals(
            "C7/Commercial/0007_UP16T4321_plate.jpg",
            ImagesZipExporter.zipImagePath(log, ImagesZipExporter.ImageKind.PLATE)
        )
    }
}
