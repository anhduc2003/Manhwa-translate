package com.manhwatranslate.core.scan

/**
 * Combines two OCR readings of the same lettering without losing the words one of them missed.
 *
 * A recogniser often returns a line twice: once as the full line and once as a fragment that
 * starts or ends inside it ("Did" beside "id you like it yesterday?", "Tell us your thoug" beside
 * "thoughts"). Concatenating the two duplicates the overlap; keeping only the longer one drops
 * the letters the longer reading missed. The overlap between the end of one text and the start
 * of the other is the part both readings agree on, so it is kept once.
 */
object OcrTextMerge {

    fun merge(first: String, second: String): String {
        val a = first.trim()
        val b = second.trim()
        if (a.isEmpty()) return b
        if (b.isEmpty()) return a
        if (a.equals(b, ignoreCase = true)) return if (a.length >= b.length) a else b
        val aNorm = normalize(a)
        val bNorm = normalize(b)
        if (aNorm.isNotEmpty() && bNorm.isNotEmpty()) {
            if (aNorm.contains(bNorm)) return preferContained(a, b, aNorm, bNorm)
            if (bNorm.contains(aNorm)) return preferContained(b, a, bNorm, aNorm)
        }
        val overlapAB = suffixPrefixOverlap(a, b)
        if (overlapAB >= 2) return a + b.substring(overlapAB)
        val overlapBA = suffixPrefixOverlap(b, a)
        if (overlapBA >= 2) return b + a.substring(overlapBA)
        return "$a $b"
    }

    /**
     * [longer] contains [shorter] once punctuation and case are ignored. A short extra word at the
     * end is usually a second reading's noise ("THIS CRAZY BITCH ZY"), while extra letters attached
     * to the last word are the part the shorter reading missed ("Kim Suji" + "n").
     */
    private fun preferContained(longer: String, shorter: String, longerNorm: String, shorterNorm: String): String {
        val extraChars = longerNorm.length - shorterNorm.length
        val longerWords = longer.trim().split(Regex("\\s+")).size
        val shorterWords = shorter.trim().split(Regex("\\s+")).size
        if (longerWords > shorterWords && extraChars <= 2) return shorter
        return longer
    }

    /** True when two readings describe the same words, one as a fragment or a fuller copy. */
    fun compatible(first: String, second: String): Boolean {
        val a = first.trim()
        val b = second.trim()
        if (a.isEmpty() || b.isEmpty()) return false
        val aNorm = normalize(a)
        val bNorm = normalize(b)
        if (aNorm.isEmpty() || bNorm.isEmpty()) return false
        if (aNorm.contains(bNorm) || bNorm.contains(aNorm)) return true
        return suffixPrefixOverlap(a, b) >= 2 || suffixPrefixOverlap(b, a) >= 2
    }

    private fun normalize(text: String): String =
        text.lowercase().filter { it.isLetterOrDigit() }

    private fun suffixPrefixOverlap(a: String, b: String): Int {
        val max = minOf(a.length, b.length)
        for (size in max downTo 2) {
            if (!a.regionMatches(a.length - size, b, 0, size, ignoreCase = true)) continue
            // Two letters shared across a word boundary ("KHONG" + "NGHI") are a coincidence, not
            // a fragment; accept a short overlap only when it is a whole word on one side ("Did"
            // + "id you like it yesterday?").
            if (size >= 3 || wholeWordOverlap(a, b, size)) return size
        }
        return 0
    }

    private fun wholeWordOverlap(a: String, b: String, size: Int): Boolean {
        val aWord = a.takeLast(size).trim { !it.isLetterOrDigit() }
        val bWord = b.take(size).trim { !it.isLetterOrDigit() }
        val aLastWord = a.trim().split(Regex("\\s+")).last().trim { !it.isLetterOrDigit() }
        val bFirstWord = b.trim().split(Regex("\\s+")).first().trim { !it.isLetterOrDigit() }
        return aWord.equals(aLastWord, ignoreCase = true) || bWord.equals(bFirstWord, ignoreCase = true)
    }
}
