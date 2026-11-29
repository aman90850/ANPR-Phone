package com.example.anpr

import java.util.Locale

data class ParsedPlate(
    val formatted: String,          // e.g. "HR 26 DQ 5551" or "22 BH 1234 AA"
    val compact: String,            // e.g. "HR26DQ5551"
    val isBhSeries: Boolean,
    val stateCodeValid: Boolean,
    val stateCorrected: Boolean,
    val formatScore: Int            // 0..100 confidence bonus from strict format validation
)

/**
 * Parses, normalizes, position-corrects, and validates Indian vehicle registration plates:
 * - Standard: XX 00 X 0000, XX 00 XX 0000, XX 00 XXX 0000 (and 1-4 digit tail)
 * - BH-Series: 00 BH 0000 XX
 * Includes all current Indian State/UT RTO codes with Levenshtein distance <= 1 correction.
 */
object IndianPlateParser {

    val INDIAN_STATE_CODES: Set<String> = setOf(
        "AN", "AP", "AR", "AS", "BR", "CG", "CH", "DD", "DL", "DN",
        "GA", "GJ", "HP", "HR", "JH", "JK", "KA", "KL", "LA", "LD",
        "MH", "ML", "MN", "MP", "MZ", "NL", "OD", "OR", "PB", "PY",
        "RJ", "SK", "TG", "TN", "TR", "TS", "UK", "UP", "WB"
    )

    private val DIGIT_FIX_MAP = mapOf(
        'O' to '0', 'D' to '0', 'Q' to '0',
        'I' to '1', 'L' to '1',
        'Z' to '2',
        'A' to '4',
        'S' to '5',
        'G' to '6',
        'T' to '7',
        'B' to '8'
    )

    private val LETTER_FIX_MAP = mapOf(
        '0' to 'O',
        '1' to 'I',
        '2' to 'Z',
        '4' to 'A',
        '5' to 'S',
        '6' to 'G',
        '7' to 'T',
        '8' to 'B'
    )

    /**
     * Scans raw OCR output (single or multi-line) and returns the best valid Indian plate match.
     */
    fun extractBestPlate(rawText: String): ParsedPlate? {
        if (rawText.isBlank()) return null

        // Build candidate strings from full merged text + sliding line pairs (two-line plates!)
        val lines = rawText
            .uppercase(Locale.US)
            .split('\n', '\r')
            .map { cleanNoise(it) }
            .filter { it.length >= 2 }

        val candidates = LinkedHashSet<String>()
        val mergedAll = cleanNoise(rawText)
        if (mergedAll.length >= 7) candidates.add(mergedAll)

        // Two-line Indian plates (e.g., "HR 26" on top, "DQ 5551" below)
        for (i in lines.indices) {
            if (lines[i].length >= 7) candidates.add(lines[i])
            if (i + 1 < lines.size) {
                val combined = lines[i] + lines[i + 1]
                if (combined.length in 7..14) candidates.add(combined)
            }
        }

        var best: ParsedPlate? = null
        for (cand in candidates) {
            // Slide substrings of lengths 8..11 across noisy OCR strings (e.g. bumper stickers nearby)
            val slices = if (cand.length <= 11) {
                listOf(cand)
            } else {
                buildList {
                    for (len in listOf(10, 9, 11, 8)) {
                        for (start in 0..(cand.length - len)) {
                            add(cand.substring(start, start + len))
                        }
                    }
                }
            }

            for (slice in slices) {
                val parsed = parseNormalizedToken(slice)
                if (parsed != null && (best == null || parsed.formatScore > best.formatScore)) {
                    best = parsed
                }
            }
        }
        return best
    }

    /**
     * Parses a cleaned alphanumeric candidate token (8..11 chars).
     */
    fun parseNormalizedToken(rawToken: String): ParsedPlate? {
        val token = cleanNoise(rawToken)
        if (token.length !in 7..11) return null

        // 1. Check BH-series: 00 BH 0000 XX (length 10)
        if (token.length == 10) {
            val bh = tryParseBhSeries(token)
            if (bh != null) return bh
        }

        // 2. Check standard Indian plate lengths:
        //    10 chars -> XX 00 XX 0000 (most common)
        //    9 chars  -> XX 00 X 0000
        //    11 chars -> XX 00 XXX 0000
        //    8 chars  -> XX 00 X 000 or XX 00 XX 00 (older / short numeric tails)
        return when (token.length) {
            10 -> tryParseStandard(token, seriesLen = 2, numLen = 4)
                ?: tryParseStandard(token, seriesLen = 3, numLen = 3)
            9 -> tryParseStandard(token, seriesLen = 1, numLen = 4)
                ?: tryParseStandard(token, seriesLen = 2, numLen = 3)
            11 -> tryParseStandard(token, seriesLen = 3, numLen = 4)
            8 -> tryParseStandard(token, seriesLen = 1, numLen = 3)
                ?: tryParseStandard(token, seriesLen = 2, numLen = 2)
            7 -> tryParseStandard(token, seriesLen = 1, numLen = 2)
            else -> null
        }
    }

    private fun tryParseBhSeries(token: String): ParsedPlate? {
        val yearRaw = token.substring(0, 2)
        val bhRaw = token.substring(2, 4)
        val numRaw = token.substring(4, 8)
        val tailRaw = token.substring(8, 10)

        val bhFixed = toLetters(bhRaw)
        if (bhFixed != "BH") return null

        val yearFixed = toDigits(yearRaw) ?: return null
        val numFixed = toDigits(numRaw) ?: return null
        val tailFixed = toLettersStrict(tailRaw) ?: return null

        // BH series started in 2021 (year 21..39 reasonable range)
        val yearInt = yearFixed.toIntOrNull() ?: return null
        if (yearInt !in 21..45) return null

        val corrections = countDiffs(yearRaw, yearFixed) +
            countDiffs(bhRaw, bhFixed) +
            countDiffs(numRaw, numFixed) +
            countDiffs(tailRaw, tailFixed)
        if (corrections > 3) return null

        val score = (96 - corrections * 6).coerceIn(60, 98)
        return ParsedPlate(
            formatted = "$yearFixed BH $numFixed $tailFixed",
            compact = "${yearFixed}BH${numFixed}${tailFixed}",
            isBhSeries = true,
            stateCodeValid = true,
            stateCorrected = false,
            formatScore = score
        )
    }

    private fun tryParseStandard(token: String, seriesLen: Int, numLen: Int): ParsedPlate? {
        if (token.length != 4 + seriesLen + numLen) return null

        val stateRaw = token.substring(0, 2)
        val districtRaw = token.substring(2, 4)
        val seriesRaw = token.substring(4, 4 + seriesLen)
        val numberRaw = token.substring(4 + seriesLen)

        val stateLetters = toLettersStrict(stateRaw) ?: return null
        val districtDigits = toDigits(districtRaw) ?: return null
        val seriesLetters = toLettersStrict(seriesRaw) ?: return null
        val numberDigits = toDigits(numberRaw) ?: return null

        // Validate or Levenshtein-correct Indian state/UT code (distance <= 1)
        val (validState, stateWasCorrected) = resolveStateCode(stateLetters)
            ?: return null

        val slotCorrections = countDiffs(stateRaw, stateLetters) +
            countDiffs(districtRaw, districtDigits) +
            countDiffs(seriesRaw, seriesLetters) +
            countDiffs(numberRaw, numberDigits) +
            if (stateWasCorrected) 1 else 0

        if (slotCorrections > 4) return null

        // Prefer 4-digit tail standard formats (XX 00 XX 0000)
        val baseScore = when {
            numLen == 4 && seriesLen == 2 -> 95
            numLen == 4 && seriesLen in 1..3 -> 91
            else -> 82
        }
        val penalty = slotCorrections * 6 + if (stateWasCorrected) 5 else 0
        val score = (baseScore - penalty).coerceIn(50, 98)

        return ParsedPlate(
            formatted = "$validState $districtDigits $seriesLetters $numberDigits",
            compact = "$validState$districtDigits$seriesLetters$numberDigits",
            isBhSeries = false,
            stateCodeValid = true,
            stateCorrected = stateWasCorrected,
            formatScore = score
        )
    }

    /**
     * Validates a 2-letter code against INDIAN_STATE_CODES or finds the closest match
     * within Levenshtein distance <= 1.
     */
    fun resolveStateCode(code: String): Pair<String, Boolean>? {
        if (code.length != 2) return null
        if (code in INDIAN_STATE_CODES) return code to false

        var bestMatch: String? = null
        var bestDist = Int.MAX_VALUE
        for (valid in INDIAN_STATE_CODES) {
            val d = levenshtein(code, valid)
            if (d <= 1 && d < bestDist) {
                bestDist = d
                bestMatch = valid
            }
        }
        return bestMatch?.let { it to true }
    }

    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(
                    prev[j] + 1,
                    curr[j - 1] + 1,
                    prev[j - 1] + cost
                )
            }
            System.arraycopy(curr, 0, prev, 0, prev.size)
        }
        return prev[b.length]
    }

    private fun cleanNoise(input: String): String {
        val alnum = buildString(input.length) {
            for (ch in input.uppercase(Locale.US)) {
                if (ch in 'A'..'Z' || ch in '0'..'9') append(ch)
            }
        }
        // Strip leading blue-strip "IND" / "INDIA" hologram artifact if followed by plate
        return when {
            alnum.startsWith("INDIA") && alnum.length >= 13 -> alnum.removePrefix("INDIA")
            alnum.startsWith("IND") && alnum.length >= 11 -> alnum.removePrefix("IND")
            else -> alnum
        }
    }

    private fun toDigits(s: String): String? {
        val sb = StringBuilder(s.length)
        for (ch in s) {
            when {
                ch in '0'..'9' -> sb.append(ch)
                ch in DIGIT_FIX_MAP -> sb.append(DIGIT_FIX_MAP.getValue(ch))
                else -> return null
            }
        }
        return sb.toString()
    }

    private fun toLetters(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) {
            when {
                ch in 'A'..'Z' -> sb.append(ch)
                ch in LETTER_FIX_MAP -> sb.append(LETTER_FIX_MAP.getValue(ch))
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun toLettersStrict(s: String): String? {
        val sb = StringBuilder(s.length)
        for (ch in s) {
            when {
                ch in 'A'..'Z' -> sb.append(ch)
                ch in LETTER_FIX_MAP -> sb.append(LETTER_FIX_MAP.getValue(ch))
                else -> return null
            }
        }
        return sb.toString()
    }

    private fun countDiffs(a: String, b: String): Int {
        var count = 0
        for (i in 0 until minOf(a.length, b.length)) {
            if (a[i] != b[i]) count++
        }
        return count
    }
}
