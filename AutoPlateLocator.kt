package com.example.anpr

import kotlin.math.max
import kotlin.math.min

/** Integer pixel box that works in plain JVM unit tests (android.graphics.Rect is stubbed there). */
data class PixelBox(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
    val area: Long get() = width.toLong().coerceAtLeast(0) * height.toLong().coerceAtLeast(0)

    fun union(other: PixelBox) = PixelBox(
        min(left, other.left), min(top, other.top), max(right, other.right), max(bottom, other.bottom)
    )

    fun scaled(factor: Float) = PixelBox(
        (left * factor).toInt(), (top * factor).toInt(), (right * factor).toInt(), (bottom * factor).toInt()
    )

    fun clampTo(frameW: Int, frameH: Int): PixelBox {
        val l = left.coerceIn(0, (frameW - 2).coerceAtLeast(0))
        val t = top.coerceIn(0, (frameH - 2).coerceAtLeast(0))
        val r = right.coerceIn(l + 1, frameW.coerceAtLeast(l + 1))
        val b = bottom.coerceIn(t + 1, frameH.coerceAtLeast(t + 1))
        return PixelBox(l, t, r, b)
    }

    fun contains(x: Int, y: Int): Boolean = x in left until right && y in top until bottom
}

/** One recognised OCR text line with its bounding box, as returned by ML Kit Text Recognition. */
data class OcrLine(val text: String, val box: PixelBox, val blockIndex: Int)

/** A valid Indian plate found somewhere in the frame, with the box of the text that produced it. */
data class LocatedPlate(
    val parsed: ParsedPlate,
    val rawText: String,
    val plateBox: PixelBox
)

/**
 * Auto Capture plate locator.
 *
 * Instead of guessing where the plate sits inside a (non vehicle-trained) object box, this reads
 * every text line in the frame, rebuilds one- and two-line plate candidates from neighbouring lines,
 * validates them with [IndianPlateParser], and returns the exact pixel box of each plate so it can be
 * cropped tightly for the log, the Excel report and the images ZIP.
 */
object AutoPlateLocator {

    fun locate(lines: List<OcrLine>, frameW: Int, frameH: Int): List<LocatedPlate> {
        if (lines.isEmpty() || frameW <= 0 || frameH <= 0) return emptyList()

        data class Candidate(val text: String, val box: PixelBox)

        val candidates = ArrayList<Candidate>()
        // 1. Every single line (most HSRP plates are one line: "UP 16 AB 1234")
        lines.forEach { candidates.add(Candidate(it.text, it.box)) }

        // 2. Two-line plates: line B sits directly under line A and overlaps it horizontally
        for (a in lines) {
            for (b in lines) {
                if (a === b) continue
                val gap = b.box.top - a.box.bottom
                val maxGap = (a.box.height * 1.3f).toInt().coerceAtLeast(6)
                if (b.box.centerY <= a.box.centerY || gap > maxGap || gap < -a.box.height / 2) continue
                val overlap = min(a.box.right, b.box.right) - max(a.box.left, b.box.left)
                val minWidth = min(a.box.width, b.box.width).coerceAtLeast(1)
                if (overlap < minWidth * 0.35f) continue
                candidates.add(Candidate(a.text + "\n" + b.text, a.box.union(b.box)))
            }
        }

        // 3. Whole ML Kit block (handles plates split into several short lines)
        lines.groupBy { it.blockIndex }.values
            .filter { it.size in 2..4 }
            .forEach { group ->
                val sorted = group.sortedBy { it.box.top }
                val box = sorted.drop(1).fold(sorted.first().box) { acc, l -> acc.union(l.box) }
                candidates.add(Candidate(sorted.joinToString("\n") { it.text }, box))
            }

        val maxPlateHeight = (frameH * 0.40f).toInt()
        val bestByPlate = LinkedHashMap<String, LocatedPlate>()
        for (cand in candidates) {
            if (cand.box.width < 24 || cand.box.height < 8) continue
            if (cand.box.height > maxPlateHeight) continue // big signboards / screens, not plates
            val parsed = IndianPlateParser.extractBestPlate(cand.text) ?: continue
            val located = LocatedPlate(parsed, cand.text, cand.box.clampTo(frameW, frameH))
            val existing = bestByPlate[parsed.compact]
            if (existing == null ||
                parsed.formatScore > existing.parsed.formatScore ||
                (parsed.formatScore == existing.parsed.formatScore && located.plateBox.area < existing.plateBox.area)
            ) {
                bestByPlate[parsed.compact] = located
            }
        }

        // Drop weaker reads that are just near-duplicates of a stronger plate in the same frame
        val result = ArrayList<LocatedPlate>()
        for (plate in bestByPlate.values.sortedByDescending { it.parsed.formatScore }) {
            val dup = result.any { IndianPlateParser.levenshtein(it.parsed.compact, plate.parsed.compact) <= 1 }
            if (!dup) result.add(plate)
        }
        return result
    }

    /** Tight plate crop with a small margin so characters are never clipped. */
    fun plateCropBox(plateBox: PixelBox, frameW: Int, frameH: Int): PixelBox {
        val padX = (plateBox.width * 0.10f).toInt() + 6
        val padY = (plateBox.height * 0.28f).toInt() + 6
        return PixelBox(
            plateBox.left - padX,
            plateBox.top - padY,
            plateBox.right + padX,
            plateBox.bottom + padY
        ).clampTo(frameW, frameH)
    }

    /**
     * Vehicle crop around the plate. Uses the detected vehicle box when one contains the plate;
     * otherwise estimates the vehicle body from the plate size (plates sit low and centred on the vehicle).
     */
    fun vehicleCropBox(
        plateBox: PixelBox,
        detectedVehicleBox: PixelBox?,
        frameW: Int,
        frameH: Int
    ): PixelBox {
        if (detectedVehicleBox != null && detectedVehicleBox.contains(plateBox.centerX, plateBox.centerY)) {
            val padX = (detectedVehicleBox.width * 0.04f).toInt()
            val padY = (detectedVehicleBox.height * 0.04f).toInt()
            return PixelBox(
                detectedVehicleBox.left - padX,
                detectedVehicleBox.top - padY,
                detectedVehicleBox.right + padX,
                detectedVehicleBox.bottom + padY
            ).union(plateBox).clampTo(frameW, frameH)
        }
        val halfW = (plateBox.width * 2.3f).toInt()
        val up = (plateBox.height * 7.0f).toInt()
        val down = (plateBox.height * 1.8f).toInt()
        return PixelBox(
            plateBox.centerX - halfW,
            plateBox.top - up,
            plateBox.centerX + halfW,
            plateBox.bottom + down
        ).clampTo(frameW, frameH)
    }
}
