package com.manhwatranslate.core.layout

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Which characters a lettering face can actually draw, and what the pipeline does about the ones
 * it cannot.
 *
 * A translation is written by a translator, not by the app: it can come back with an ellipsis, an
 * em dash, curly quotes or a character the display face never drew. Drawing one of those produces a
 * blank box in the middle of a bubble, which is worse than the original lettering. So the face's
 * own character map decides, and every character the face cannot draw is replaced by the closest
 * equivalent it can — the ellipsis becomes three periods, the em dash a hyphen, a curly quote a
 * straight one — before anything is measured or laid out. That keeps the measured width and the
 * drawn glyphs the same text, which a per-glyph fallback to a second face would not.
 *
 * The eight faces the pipeline chooses between are compiled in ([BundledFaceGlyphs]); a caller that
 * can also draw from the font library or a user's own file hands in a loader for those.
 */
class FaceCoverage private constructor(
    private val loader: ((String) -> ByteArray?)?,
    private val builtIn: Map<String, List<IntRange>>,
) {

    private val parsed = java.util.concurrent.ConcurrentHashMap<String, List<IntRange>>()

    /** True when the face at [assetPath] can draw [codepoint]; unknown faces are assumed able. */
    fun covers(assetPath: String, codepoint: Int): Boolean =
        rangesOf(assetPath)?.let { contains(it, codepoint) } ?: true

    /** Codepoint ranges the face can draw, or null when nothing is known about it. */
    fun rangesOf(assetPath: String): List<IntRange>? {
        builtIn[fileNameOf(assetPath)]?.let { return it }
        parsed[assetPath]?.let { return it }
        val bytes = runCatching { loader?.invoke(assetPath) }.getOrNull() ?: return null
        return runCatching { GlyphTable.parse(bytes) }.getOrNull()?.also { parsed[assetPath] = it }
    }

    /**
     * [text] with every character the face at [assetPath] cannot draw replaced by the closest one
     * it can. A face nothing is known about is left alone: guessing there would edit text for no
     * reason.
     */
    fun fit(assetPath: String?, text: String): String {
        if (assetPath == null || text.isEmpty()) return text
        val ranges = rangesOf(assetPath) ?: return text
        if (text.all { it.isWhitespace() || contains(ranges, it.code) }) return text
        val out = StringBuilder(text.length + 8)
        for (character in text) {
            if (character.isWhitespace() || contains(ranges, character.code)) {
                out.append(character)
                continue
            }
            val replacement = EQUIVALENTS[character.code]
                ?.firstOrNull { candidate -> candidate.all { contains(ranges, it.code) } }
            out.append(
                when {
                    replacement != null -> replacement
                    contains(ranges, '?'.code) -> "?"
                    else -> ""
                },
            )
        }
        return out.toString()
    }

    companion object {

        /** The faces the pipeline itself chooses, with no file access at all. */
        val Bundled: FaceCoverage = FaceCoverage(null, BundledFaceGlyphs.table)

        /** Adds faces whose bytes are not compiled in, such as the font library or a user's file. */
        fun of(loader: (String) -> ByteArray?): FaceCoverage = FaceCoverage(loader, BundledFaceGlyphs.table)

        /**
         * Equivalents for the punctuation a translator emits and a lettering face may not have,
         * in the order they are tried. Every candidate is checked against the face, so a face that
         * lacks the first still gets the second.
         */
        private val EQUIVALENTS: Map<Int, List<String>> = mapOf(
            0x2026 to listOf("..."),
            0x2014 to listOf("-", "--"),
            0x2013 to listOf("-"),
            0x2012 to listOf("-"),
            0x2015 to listOf("-", "--"),
            0x2212 to listOf("-"),
            0x2018 to listOf("'"),
            0x2019 to listOf("'"),
            0x201A to listOf("'"),
            0x201B to listOf("'"),
            0x201C to listOf("\""),
            0x201D to listOf("\""),
            0x201E to listOf("\""),
            0x00AB to listOf("\""),
            0x00BB to listOf("\""),
            0x2039 to listOf("'"),
            0x203A to listOf("'"),
            0x2022 to listOf("\u00B7", "-", "*"),
            0x00B7 to listOf("\u2022", "-"),
            0x00B0 to listOf("o"),
            0x2032 to listOf("'"),
            0x2033 to listOf("\""),
            0x00A0 to listOf(" "),
            0x2009 to listOf(" "),
            0x200A to listOf(" "),
            0x202F to listOf(" "),
            0x00AD to listOf("-", ""),
            0x00D7 to listOf("x"),
            0x00F7 to listOf("/"),
            0x00B1 to listOf("+/-"),
            0x2027 to listOf("\u00B7", "-"),
            0x25CF to listOf("\u2022", "*"),
            0x25A0 to listOf("\u2022", "*"),
            0x00A9 to listOf("(C)"),
            0x00AE to listOf("(R)"),
            0x2122 to listOf("TM"),
            0x2192 to listOf("->"),
            0x2190 to listOf("<-"),
            0x2665 to listOf("<3"),
        )

        private fun fileNameOf(assetPath: String): String = assetPath.substringAfterLast('/')

        private fun contains(ranges: List<IntRange>, codepoint: Int): Boolean {
            var low = 0
            var high = ranges.size - 1
            while (low <= high) {
                val mid = (low + high) ushr 1
                val range = ranges[mid]
                when {
                    codepoint < range.first -> high = mid - 1
                    codepoint > range.last -> low = mid + 1
                    else -> return true
                }
            }
            return false
        }
    }
}

/**
 * Reads a TrueType/OpenType character map into the codepoint ranges it can draw.
 *
 * Only the four subtable formats a lettering font actually uses are read (0, 4, 6, 12); the widest
 * one present wins, so a font with both a BMP and a full-Unicode table reports both planes.
 */
internal object GlyphTable {

    fun parse(bytes: ByteArray): List<IntRange> {
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val tableCount = buffer.getShort(4).toInt() and 0xFFFF
        var cmap = -1
        for (index in 0 until tableCount) {
            val record = 12 + index * 16
            if (record + 12 > bytes.size) break
            val tag = String(bytes, record, 4, Charsets.US_ASCII)
            if (tag == "cmap") {
                cmap = buffer.getInt(record + 8)
                break
            }
        }
        require(cmap in 0 until bytes.size) { "font has no character map" }
        val subtables = buffer.getShort(cmap + 2).toInt() and 0xFFFF
        var best = -1
        var bestRank = -1
        for (index in 0 until subtables) {
            val record = cmap + 4 + index * 8
            val platform = buffer.getShort(record).toInt() and 0xFFFF
            val encoding = buffer.getShort(record + 2).toInt() and 0xFFFF
            val offset = cmap + buffer.getInt(record + 4)
            if (offset !in 0 until bytes.size) continue
            val format = buffer.getShort(offset).toInt() and 0xFFFF
            val rank = when {
                platform == 3 && encoding == 10 && format == 12 -> 6
                platform == 0 && format == 12 -> 5
                platform == 3 && encoding == 1 && format == 4 -> 4
                platform == 0 && format == 4 -> 3
                platform == 3 && encoding == 0 && format == 4 -> 2
                format == 6 -> 1
                format == 0 -> 0
                else -> -1
            }
            if (rank > bestRank) {
                bestRank = rank
                best = offset
            }
        }
        if (best < 0) return emptyList()
        val codepoints = when (buffer.getShort(best).toInt() and 0xFFFF) {
            0 -> format0(buffer, best)
            4 -> format4(buffer, best)
            6 -> format6(buffer, best)
            12 -> format12(buffer, best)
            else -> emptyList()
        }
        return rangesOf(codepoints)
    }

    private fun format0(buffer: ByteBuffer, offset: Int): List<Int> {
        val out = ArrayList<Int>()
        for (code in 0 until 256) {
            val glyph = buffer.get(offset + 6 + code).toInt() and 0xFF
            if (glyph != 0) out += code
        }
        return out
    }

    private fun format6(buffer: ByteBuffer, offset: Int): List<Int> {
        val first = buffer.getShort(offset + 6).toInt() and 0xFFFF
        val count = buffer.getShort(offset + 8).toInt() and 0xFFFF
        val out = ArrayList<Int>(count)
        for (index in 0 until count) {
            if (buffer.getShort(offset + 10 + index * 2).toInt() and 0xFFFF != 0) out += first + index
        }
        return out
    }

    private fun format4(buffer: ByteBuffer, offset: Int): List<Int> {
        val segments = (buffer.getShort(offset + 6).toInt() and 0xFFFF) / 2
        val endBase = offset + 14
        val startBase = endBase + segments * 2 + 2
        val deltaBase = startBase + segments * 2
        val rangeBase = deltaBase + segments * 2
        val out = ArrayList<Int>()
        for (index in 0 until segments) {
            val end = buffer.getShort(endBase + index * 2).toInt() and 0xFFFF
            val start = buffer.getShort(startBase + index * 2).toInt() and 0xFFFF
            val delta = buffer.getShort(deltaBase + index * 2).toInt()
            val rangeOffset = buffer.getShort(rangeBase + index * 2).toInt() and 0xFFFF
            if (start > end) continue
            for (code in start..end) {
                if (code == 0xFFFF) continue
                val glyph = if (rangeOffset == 0) {
                    (code + delta) and 0xFFFF
                } else {
                    val address = rangeBase + index * 2 + rangeOffset + (code - start) * 2
                    if (address + 2 > buffer.limit()) continue
                    val raw = buffer.getShort(address).toInt() and 0xFFFF
                    if (raw == 0) 0 else (raw + delta) and 0xFFFF
                }
                if (glyph != 0) out += code
            }
        }
        return out
    }

    private fun format12(buffer: ByteBuffer, offset: Int): List<Int> {
        val groups = buffer.getInt(offset + 12)
        val out = ArrayList<Int>()
        for (index in 0 until groups) {
            val record = offset + 16 + index * 12
            if (record + 12 > buffer.limit()) break
            val start = buffer.getInt(record)
            val end = buffer.getInt(record + 4)
            if (start < 0 || end < start || end > 0x10FFFF) continue
            for (code in start..end) out += code
        }
        return out
    }

    private fun rangesOf(codepoints: List<Int>): List<IntRange> {
        if (codepoints.isEmpty()) return emptyList()
        val sorted = codepoints.distinct().sorted()
        val ranges = ArrayList<IntRange>()
        var start = sorted.first()
        var previous = start
        for (index in 1 until sorted.size) {
            val code = sorted[index]
            if (code == previous + 1) {
                previous = code
                continue
            }
            ranges += start..previous
            start = code
            previous = code
        }
        ranges += start..previous
        return ranges
    }
}
