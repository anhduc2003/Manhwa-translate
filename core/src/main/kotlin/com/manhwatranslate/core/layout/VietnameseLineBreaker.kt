package com.manhwatranslate.core.layout

/** How a piece joins the piece before it when both land on one line. */
enum class PieceJoin {
    /** Glued, no separator: CJK characters, punctuation that belongs to the word before it. */
    NONE,
    SPACE,
    /** The word already carries a dash here; it stays at the end of the line when broken. */
    HYPHEN,
    /** A hyphen is inserted only if a line breaks here. */
    SOFT,
    /** The author asked for a line break here. */
    NEWLINE,
}

/**
 * One run of glyphs the line breaker treats as a unit.
 *
 * A piece is the smallest thing that may move between lines. Vietnamese syllables are one piece
 * each: the language separates them with spaces, and a syllable that carries diacritics is never
 * cut, because half a syllable is not a word. [canEndLine] is false where a line would end with
 * something that has to stay with what follows it.
 */
data class TextPiece(
    val text: String,
    val join: PieceJoin,
    val canEndLine: Boolean,
)

/**
 * Turns translated text into pieces with the break opportunities Vietnamese lettering allows.
 *
 * Two rules drive everything here: a line only breaks at a space (or between two CJK characters),
 * and closing punctuation never starts a line while opening punctuation never ends one. Hyphen
 * breaks are only offered for words that are not syllables of Vietnamese, so an accented syllable
 * is never cut in half.
 */
object VietnameseLineBreaker {

    private const val MIN_HYPHEN_HEAD = 2
    private const val MIN_HYPHEN_TAIL = 2

    private const val CLOSING = ",.!?:;)]}»”’…。、，！？：；）」』】"
    private const val OPENING = "([{«“‘¡¿（「『【"

    /** Pieces for [text], one per break opportunity; [hyphenate] also offers breaks inside plain words. */
    fun pieces(text: String, hyphenate: Boolean = false): List<TextPiece> {
        val out = ArrayList<TextPiece>()
        text.replace("\r\n", "\n").replace('\r', '\n')
            .split('\n')
            .forEachIndexed { index, paragraph ->
                if (index > 0) {
                    val previous = out.lastOrNull()
                    if (previous != null) out[out.lastIndex] = previous.copy(canEndLine = true)
                    if (paragraph.isBlank() && out.isNotEmpty()) {
                        out += TextPiece("", PieceJoin.NEWLINE, canEndLine = false)
                        return@forEachIndexed
                    }
                }
                out += paragraphPieces(paragraph, hyphenate, first = out.isEmpty())
            }
        return out
    }

    private fun paragraphPieces(paragraph: String, hyphenate: Boolean, first: Boolean): List<TextPiece> {
        val atoms = atoms(paragraph)
        val out = ArrayList<TextPiece>(atoms.size)
        for ((index, atom) in atoms.withIndex()) {
            val join = if (index == 0 && first) PieceJoin.NONE else PieceJoin.SPACE
            out += atomPieces(atom, join, hyphenate)
        }
        if (out.isNotEmpty()) out[out.lastIndex] = out[out.lastIndex].copy(canEndLine = true)
        return out
    }

    /** Splits a paragraph at spaces, then glues punctuation to the word it belongs to. */
    private fun atoms(paragraph: String): List<String> {
        val raw = paragraph.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val glued = ArrayList<String>(raw.size)
        var pendingPrefix = ""
        for (atom in raw) {
            val word = pendingPrefix + atom
            pendingPrefix = ""
            if (isOnlyOpening(word)) {
                pendingPrefix = word
                continue
            }
            val previous = glued.lastOrNull()
            if (previous != null && isOnlyClosing(word)) {
                glued[glued.lastIndex] = previous + word
                continue
            }
            glued += word
        }
        if (pendingPrefix.isNotEmpty()) glued += pendingPrefix
        return glued
    }

    private fun atomPieces(atom: String, join: PieceJoin, hyphenate: Boolean): List<TextPiece> {
        if (atom.isEmpty()) return emptyList()
        if (atom.all { it.isCjk() }) {
            return atom.map { TextPiece(it.toString(), join = PieceJoin.NONE, canEndLine = true) }
        }
        val dashes = atom.split('-', '/')
        if (dashes.size > 1 && dashes.none { it.isEmpty() }) {
            val pieces = ArrayList<TextPiece>(dashes.size)
            for ((index, part) in dashes.withIndex()) {
                pieces += if (index == 0) {
                    TextPiece(part, join, canEndLine = false)
                } else {
                    TextPiece(part, PieceJoin.HYPHEN, canEndLine = true)
                }
            }
            return pieces
        }
        if (!hyphenate || carriesDiacritics(atom) || atom.length <= MIN_HYPHEN_HEAD + MIN_HYPHEN_TAIL) {
            return listOf(TextPiece(atom, join, canEndLine = true))
        }
        val pieces = ArrayList<TextPiece>(atom.length)
        for (index in atom.indices) {
            val part = atom[index].toString()
            val head = index + 1
            val tail = atom.length - index - 1
            pieces += when (index) {
                0 -> TextPiece(part, join, canEndLine = false)
                else -> TextPiece(
                    part,
                    PieceJoin.SOFT,
                    canEndLine = head >= MIN_HYPHEN_HEAD && tail >= MIN_HYPHEN_TAIL,
                )
            }
        }
        return pieces
    }

    private fun isOnlyOpening(atom: String): Boolean =
        atom.isNotEmpty() && atom.all { it in OPENING }

    private fun isOnlyClosing(atom: String): Boolean =
        atom.isNotEmpty() && atom.all { it in CLOSING }

    /** True when the word carries a Latin diacritic, which makes it a Vietnamese syllable. */
    fun carriesDiacritics(text: String): Boolean = text.any { it.carriesDiacritic() }

    fun Char.carriesDiacritic(): Boolean = this in '\u0300'..'\u036F' ||
        this in '\u00C0'..'\u00FF' ||
        this in '\u0100'..'\u024F' ||
        this in '\u1E00'..'\u1EFF'

    fun Char.isCjk(): Boolean {
        val code = code
        return (code in 0x3040..0x30FF) ||
            (code in 0x3400..0x4DBF) ||
            (code in 0x4E00..0x9FFF) ||
            (code in 0xAC00..0xD7AF) ||
            (code in 0xF900..0xFAFF) ||
            (code in 0x20000..0x2FA1F)
    }

    /** Splits [atom] into character runs, the last resort for a word no line can hold. */
    fun forceSplit(text: String, breakIndex: (String) -> Int): List<String> {
        val pieces = ArrayList<String>()
        var remaining = text
        var guard = 0
        while (remaining.isNotEmpty() && guard++ < 400) {
            val take = breakIndex(remaining).coerceIn(1, remaining.length)
            pieces += remaining.substring(0, take)
            remaining = remaining.substring(take)
        }
        return pieces
    }
}
