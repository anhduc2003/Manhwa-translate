package com.manhwatranslate.core.layout

/**
 * The manhwa lettering set that ships inside the app.
 *
 * The renderer decides a family, a weight and a slant from the original artwork, and this maps
 * that decision onto a real lettering file. Without it the app drew Vietnamese translations in
 * the phone's system font, which is why the handwriting of the page disappeared after a
 * translation even though the style was estimated correctly.
 *
 * The files are the Vietnamese comic fonts from the "Font Truyện Tranh Teddy" pack, renamed to
 * the role they play here; see assets/fonts/CREDITS.md.
 */
object ManhwaFonts {

    const val ASSET_DIR = "fonts"

    private const val SANS_REGULAR = "manhwa_sans_regular.ttf"
    private const val SANS_BOLD = "manhwa_sans_bold.ttf"
    private const val SANS_ITALIC = "manhwa_sans_italic.ttf"
    private const val SANS_BOLD_ITALIC = "manhwa_sans_bold_italic.ttf"
    private const val SANS_BLACK = "manhwa_sans_black.ttf"
    private const val SERIF_REGULAR = "manhwa_serif_regular.ttf"
    private const val SERIF_ITALIC = "manhwa_serif_italic.ttf"
    private const val DISPLAY = "manhwa_display.ttf"

    /**
     * A dialogue face whose lowercase letters are drawn as lowercase.
     *
     * The bundled dialogue and narration faces are small-capital designs: their `a` is the same
     * height as their `A`, so a sentence-cased Vietnamese line is drawn as if it were shouted,
     * reads slower and takes more of the bubble than the words need. This face from the same pack
     * keeps the hand-lettered look and draws real lowercase, so it is used for a line that is
     * written in sentence case.
     */
    const val DIALOGUE_LOWERCASE = "$ASSET_DIR/library/Zoinks-Regular.ttf"

    /** Bundled faces that draw lowercase letters as small capitals. */
    private val SMALL_CAPITAL_FACES = setOf(
        "$ASSET_DIR/$SANS_REGULAR",
        "$ASSET_DIR/$SANS_BOLD",
        "$ASSET_DIR/$SANS_ITALIC",
        "$ASSET_DIR/$SANS_BOLD_ITALIC",
        "$ASSET_DIR/$SANS_BLACK",
    )

    /** Families that draw with the bundled set; the rest fall back to the system font. */
    val families: List<FontFamilyKind> = listOf(
        FontFamilyKind.SANS,
        FontFamilyKind.SERIF,
        FontFamilyKind.CONDENSED,
    )

    /** Asset path of the face for [family], or null when that family is not ours. */
    fun assetFor(
        family: FontFamilyKind,
        weight: FontWeightLevel,
        italic: Boolean,
    ): String? = when {
        family == FontFamilyKind.SANS && weight == FontWeightLevel.BLACK && !italic -> "$ASSET_DIR/$SANS_BLACK"
        else -> assetFor(family, weight.androidWeight >= FontWeightLevel.BOLD.androidWeight, italic)
    }

    /** Asset path of the face for [family], or null when that family is not ours. */
    fun assetFor(family: FontFamilyKind, heavy: Boolean, italic: Boolean): String? {
        val file = when (family) {
            FontFamilyKind.SANS -> when {
                heavy && italic -> SANS_BOLD_ITALIC
                heavy -> SANS_BOLD
                italic -> SANS_ITALIC
                else -> SANS_REGULAR
            }
            FontFamilyKind.SERIF -> if (italic) SERIF_ITALIC else SERIF_REGULAR
            FontFamilyKind.CONDENSED -> DISPLAY
            else -> return null
        }
        return "$ASSET_DIR/$file"
    }

    /** What the family looks like on a translated page, for the settings screen. */
    fun label(family: FontFamilyKind): String = when (family) {
        FontFamilyKind.SANS -> "Thoại"
        FontFamilyKind.SERIF -> "Kể chuyện"
        FontFamilyKind.CONDENSED -> "Hét / tiêu đề"
        else -> ""
    }

    /**
     * The face a block written in [text] should actually be drawn in.
     *
     * The bundled dialogue faces draw lowercase as small capitals, which is right for the
     * all-caps lettering of an English comic and wrong for a Vietnamese sentence: the reader sees
     * every line as shouting, and the wider capitals fill a bubble the words would otherwise fit.
     * A sentence-cased line is therefore drawn in [DIALOGUE_LOWERCASE]. A line the source really
     * does shout (all caps) keeps the face the page was matched to, and a face the reader pinned
     * is never replaced because it is not one of the bundled small-capital files.
     */
    fun sentenceCaseFace(asset: String?, text: String): String? {
        if (asset == null || asset !in SMALL_CAPITAL_FACES) return asset
        if (text.none { it.isLowerCase() }) return asset
        return DIALOGUE_LOWERCASE
    }

    /**
     * A short name for a face asset path, for saying what a page was set in.
     *
     * The bundled set is named by the role it plays, because that is what a reader sees on the
     * page; a face from the library or a file the reader imported is named as it is called, so a
     * page set in one of those is recognisable as a pinned face rather than an automatic choice.
     */
    fun faceName(assetPath: String?): String {
        val file = assetPath?.substringAfterLast('/') ?: return "không rõ"
        return when (file) {
            SANS_REGULAR, SANS_ITALIC, SANS_BOLD, SANS_BOLD_ITALIC, SANS_BLACK -> "thoại"
            SERIF_REGULAR, SERIF_ITALIC -> "kể chuyện"
            DISPLAY -> "tiêu đề"
            else -> file.substringBeforeLast('.')
        }
    }

    /**
     * How a page's blocks are set, grouped by face and counted: `thoại ×14, tiêu đề ×3, BlahBlah ×1`.
     *
     * A header has one line and a page can have eighteen regions, so the blocks are grouped by the
     * face they came out in, most common first. Grouping is what answers the question a report
     * asks — did the app choose, or is something pinned on this page — without listing every block.
     */
    fun faceTally(faces: Collection<String?>): String =
        faces
            .groupingBy { faceName(it) }
            .eachCount()
            .entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .joinToString(", ") { entry -> "${entry.key} ×${entry.value}" }

    /** The face the settings screen shows as a sample of [family]. */
    fun sampleAsset(family: FontFamilyKind): String? = assetFor(family, heavy = false, italic = false)
}
