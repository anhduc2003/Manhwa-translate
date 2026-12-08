package com.manhwatranslate.core.scan

/**
 * Whether a block of lettering reads as the next line of the sentence above it.
 *
 * Webtoon captions run over the artwork as often as inside a bubble, and both the grouper and the
 * splitter used to treat every drawn edge between two lines as the end of one block. A sentence
 * then reached the translator as three fragments ("AND HE WANTED TO" / "TEST HIS NEW TECHNIQUE"),
 * which came back as three unrelated Vietnamese sentences. The end of the upper line is the
 * signal that survives both cases: a line that stops without closing punctuation is continued.
 */
internal object LineContinuation {

    /** Ends that finish a sentence: a block after one of these starts a new one. */
    private val SENTENCE_END = charArrayOf('.', '!', '?', '…', ':', ';', '"', '”', '’', ')', '*')

    fun continues(upper: String, lower: String): Boolean {
        val end = upper.trimEnd()
        val start = lower.trimStart()
        if (end.isEmpty() || start.isEmpty()) return false
        if (end.last() in SENTENCE_END) return false
        if (end.endsWith("--")) return false
        return start.first().isLetterOrDigit()
    }
}
