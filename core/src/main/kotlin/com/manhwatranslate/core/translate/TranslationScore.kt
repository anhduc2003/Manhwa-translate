package com.manhwatranslate.core.translate

/**
 * Character n-gram F-score (chrF, β = 2) between one hypothesis and one reference.
 *
 * Character n-grams are what make it usable for Vietnamese: a translation that keeps the meaning
 * and most of the wording scores well even when the word order or the pronoun pair differs, which
 * is exactly the freedom a scanlation has. Word-level BLEU would mark "Cậu nói thật đấy à?" and
 * "Cậu nói thật à?" as almost unrelated.
 */
object TranslationScore {

    fun chrF(
        hypothesis: String,
        reference: String,
        beta: Double = 2.0,
        maxN: Int = 6,
    ): Double {
        val hyp = normalize(hypothesis)
        val ref = normalize(reference)
        if (hyp.isEmpty() || ref.isEmpty()) return if (hyp == ref) 1.0 else 0.0
        var total = 0.0
        var counted = 0
        for (n in 1..maxN) {
            val hypGrams = nGrams(hyp, n)
            val refGrams = nGrams(ref, n)
            if (hypGrams.isEmpty() || refGrams.isEmpty()) continue
            var matches = 0
            for ((gram, count) in hypGrams) {
                val other = refGrams[gram] ?: continue
                matches += minOf(count, other)
            }
            if (matches == 0) {
                counted++
                continue
            }
            val precision = matches.toDouble() / hypGrams.values.sum()
            val recall = matches.toDouble() / refGrams.values.sum()
            val betaSquared = beta * beta
            total += (1 + betaSquared) * precision * recall / (betaSquared * precision + recall)
            counted++
        }
        return if (counted == 0) 0.0 else total / counted
    }

    fun averageChrF(hypotheses: List<String>, references: List<String>): Double {
        if (hypotheses.isEmpty()) return 0.0
        val pairs = hypotheses.size.coerceAtMost(references.size)
        if (pairs == 0) return 0.0
        var sum = 0.0
        for (index in 0 until pairs) {
            sum += chrF(hypotheses[index], references[index])
        }
        return sum / pairs
    }

    fun lengthRatio(hypothesis: String, reference: String): Double {
        val refLength = reference.trim().length
        if (refLength == 0) return 0.0
        return hypothesis.trim().length.toDouble() / refLength
    }

    private fun normalize(text: String): String =
        text.lowercase()
            .replace(Regex("""\s+"""), " ")
            .trim()

    private fun nGrams(text: String, n: Int): Map<String, Int> {
        if (text.length < n) return emptyMap()
        val grams = HashMap<String, Int>(text.length)
        for (start in 0..text.length - n) {
            val gram = text.substring(start, start + n)
            grams[gram] = (grams[gram] ?: 0) + 1
        }
        return grams
    }
}
