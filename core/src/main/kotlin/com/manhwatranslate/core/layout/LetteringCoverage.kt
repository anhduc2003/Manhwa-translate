package com.manhwatranslate.core.layout

/**
 * The characters a translated block can contain, and what a face that cannot draw them costs.
 *
 * A translation is written by a translator, not by the app, and the lettering face is chosen by a
 * reader from a library of display faces that were drawn for English comics. Some of those have no
 * digits and no quotes; [FaceCoverage.fit] turns those characters into the closest one the face can
 * draw, which keeps the page readable but quietly changes the text.
 *
 * That is fine as a last resort and wrong as a surprise, so a face is checked against this set
 * before anyone picks it. A face that cannot draw the Vietnamese letters cannot letter a page and
 * is not offered; one that only lacks digits or punctuation is offered with the gap named.
 */
object LetteringCoverage {

    /**
     * The Vietnamese alphabet with every tone it is written with, composed the way a translation
     * carries it: `a` with five tones, then `ă` and `â` with theirs, and so on — 134 letters before
     * the consonants. Written out rather than listed by hand so a missing tone cannot slip in.
     */
    private val vietnameseLetters: String = buildString {
        val vowels = "aăâeêioôơuưy"
        val tones = arrayOf("", "\u0300", "\u0301", "\u0303", "\u0309", "\u0323")
        for (vowel in vowels) {
            for (tone in tones) {
                append(java.text.Normalizer.normalize("$vowel$tone", java.text.Normalizer.Form.NFC))
            }
        }
        for (consonant in "bcdđghklmnpqrstvx") append(consonant)
    }

    /** The letters a translated page is written with, plus the `?` the coverage guard falls back to. */
    val letters: String = vietnameseLetters + vietnameseLetters.uppercase() + "?"

    /** Digits a translation can keep: a count, a year, a sound effect's number. */
    val digits: String = "0123456789"

    /** Punctuation that survives normalisation, so the face has to draw it. */
    val punctuation: String = ".,!?'\"-:;()"

    /** What a face cannot draw, grouped by how much it matters. */
    data class Gap(
        val missingLetters: String,
        val missingDigits: String,
        val missingPunctuation: String,
    ) {
        /** A face that cannot draw Vietnamese letters is not a lettering face for this app. */
        val usable: Boolean get() = missingLetters.isEmpty()

        /** Usable, but a reader should know the app will edit their text around these. */
        val needsWarning: Boolean get() = usable && (missingDigits.isNotEmpty() || missingPunctuation.isNotEmpty())
    }

    /** Checks [canDraw] against every character the pipeline can put on a page. */
    fun check(canDraw: (Char) -> Boolean): Gap = Gap(
        missingLetters = letters.filterNot(canDraw),
        missingDigits = digits.filterNot(canDraw),
        missingPunctuation = punctuation.filterNot(canDraw),
    )

    /** Checks a font file through the character map [coverage] knows about it. */
    fun check(coverage: FaceCoverage, assetPath: String): Gap =
        check { character -> coverage.covers(assetPath, character.code) }
}
