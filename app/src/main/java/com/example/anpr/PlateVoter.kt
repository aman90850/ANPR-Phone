package com.example.anpr

data class PlateOcrRead(
    val parsedPlate: ParsedPlate,
    val rawConfidence: Int,         // 0..100
    val sharpnessScore: Float
)

data class VotedPlateResult(
    val formattedPlate: String,
    val compactPlate: String,
    val confidence: Int,            // 0..100
    val agreeingReads: Int,
    val totalReads: Int,
    val autoAccept: Boolean         // true if confidence >= threshold && agreeingReads >= 2
)

/**
 * Performs per-character weighted majority voting across top OCR reads of a single tracked vehicle.
 * Auto-accepts only if composite confidence >= tier threshold AND >= 2 reads agree.
 * Otherwise emits autoAccept = false so the entry is flagged "Verify" (amber row).
 */
object PlateVoter {

    fun vote(reads: List<PlateOcrRead>, confidenceThreshold: Int): VotedPlateResult? {
        if (reads.isEmpty()) return null

        // Group by compact plate length and select the dominant length (preferring higher total weight)
        val lengthGroups = reads.groupBy { it.parsedPlate.compact.length }
        val dominantGroup = lengthGroups.maxByOrNull { (_, list) ->
            list.sumOf { it.rawConfidence + it.parsedPlate.formatScore }
        }?.value ?: return null

        val targetLength = dominantGroup.first().parsedPlate.compact.length
        val votedCompactBuilder = StringBuilder(targetLength)
        var slotConsensusSum = 0f

        for (pos in 0 until targetLength) {
            val charWeights = HashMap<Char, Float>()
            var totalWeight = 0f
            for (read in dominantGroup) {
                val ch = read.parsedPlate.compact[pos]
                val w = (read.rawConfidence * 0.6f + read.parsedPlate.formatScore * 0.4f).coerceAtLeast(10f)
                charWeights[ch] = (charWeights[ch] ?: 0f) + w
                totalWeight += w
            }
            val winner = charWeights.maxByOrNull { it.value } ?: continue
            votedCompactBuilder.append(winner.key)
            slotConsensusSum += if (totalWeight > 0f) winner.value / totalWeight else 0f
        }

        val votedCompact = votedCompactBuilder.toString()
        val revalidated = IndianPlateParser.parseNormalizedToken(votedCompact)
            ?: dominantGroup.maxByOrNull { it.rawConfidence }?.parsedPlate
            ?: return null

        val agreeingReads = dominantGroup.count {
            it.parsedPlate.compact == revalidated.compact ||
                IndianPlateParser.levenshtein(it.parsedPlate.compact, revalidated.compact) <= 1
        }

        val avgOcrConf = dominantGroup.map { it.rawConfidence }.average().toFloat()
        val consensusRatio = (slotConsensusSum / targetLength.coerceAtLeast(1)).coerceIn(0f, 1f)
        val agreementBonus = when {
            agreeingReads >= 3 -> 10f
            agreeingReads == 2 -> 5f
            else -> -8f
        }
        val compositeConfidence = (
            avgOcrConf * 0.45f +
                revalidated.formatScore * 0.35f +
                consensusRatio * 20f +
                agreementBonus
            ).toInt().coerceIn(25, 99)

        val autoAccept = compositeConfidence >= confidenceThreshold && agreeingReads >= 2

        return VotedPlateResult(
            formattedPlate = revalidated.formatted,
            compactPlate = revalidated.compact,
            confidence = compositeConfidence,
            agreeingReads = agreeingReads,
            totalReads = reads.size,
            autoAccept = autoAccept
        )
    }
}
