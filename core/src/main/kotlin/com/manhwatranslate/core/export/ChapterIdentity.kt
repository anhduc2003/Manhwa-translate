package com.manhwatranslate.core.export

import java.net.URI
import java.net.URLDecoder

/**
 * The user-facing name of one chapter: the series, its chapter number and an optional chapter
 * title. Web readers usually expose both in the page title, with the URL as a fallback for sites
 * that only say "Chapter 4" in a generic tab title.
 */
data class ChapterIdentity(
    val series: String,
    val chapter: String,
    val chapterTitle: String = "",
    val sourceUrl: String = "",
) {
    /** "Tên truyện - Chương 4 - Tên chương" without invalid file-name characters. */
    val displayName: String
        get() = buildString {
            append(series.ifBlank { "Truyện chưa rõ tên" })
            append(" - Chương ")
            append(chapter.ifBlank { "?" })
            val sub = chapterTitle.trim()
            if (sub.isNotEmpty()) append(" - ").append(sub)
        }

    /** Safe stem for a ZIP file; keeps Vietnamese letters but removes path/reserved characters. */
    val fileStem: String
        get() = ChapterNaming.sanitize(displayName).take(96).trimEnd(' ', '.', '-').ifBlank { "chapter" }
}

object ChapterNaming {

    private val CHAPTER_IN_TITLE = Regex(
        """(?i)\b(?:chapter|chương|chuong|chap|ch\.)\s*#?\s*([0-9]+(?:\.[0-9]+)?)\b""",
    )
    private val CHAPTER_SEGMENT = Regex(
        """(?i)^(?:chapter|chương|chuong|chap)[-_ ]?([0-9]+(?:\.[0-9]+)?)$""",
    )
    private val SITE_SEPARATOR = Regex("""\s*[|•]\s*""")
    private val GENERIC_SEGMENTS = setOf(
        "series", "truyen", "truyện", "truyen-tranh", "manga", "manhwa", "webtoon",
        "read", "doc", "chapter", "chuong", "chương", "chap",
    )

    /**
     * Builds an identity from the browser's `document.title` and the chapter URL. A title with a
     * readable series name wins; slug fallback only fills what the title did not provide.
     */
    fun from(url: String, pageTitle: String = ""): ChapterIdentity {
        // A chapter may be on either side of a site separator ("Series | Chapter 4" or
        // "Series - Chapter 4 | Site"). Pick the part that actually carries the chapter number.
        val titleParts = pageTitle.split(SITE_SEPARATOR)
            .map { it.replace(Regex("""\s+"""), " ").trim() }
            .filter { it.isNotEmpty() }
        val titlePart = titleParts.firstOrNull { CHAPTER_IN_TITLE.containsMatchIn(it) }
            ?: titleParts.firstOrNull().orEmpty()
        val titleMatch = CHAPTER_IN_TITLE.find(titlePart)
        val titleSeriesOnPart = titleMatch?.let {
            titlePart.substring(0, it.range.first)
                .trim(' ', '-', '–', '—', ':', '|', '.', ',', '_')
        }.orEmpty()
        val titleSeries = titleSeriesOnPart
        val titleChapter = titleMatch?.groupValues?.getOrNull(1).orEmpty()
        val titleSub = titleMatch?.let {
            titlePart.substring(it.range.last + 1)
                .trim(' ', '-', '–', '—', ':', '|', '.', ',')
        }.orEmpty()

        val parsedUrl = runCatching { URI(url) }.getOrNull()
        val segments = parsedUrl?.path.orEmpty()
            .split('/')
            .filter { it.isNotBlank() }
            .map { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
        val chapterIndex = segments.indexOfFirst { CHAPTER_SEGMENT.matches(it) }
        val urlChapter = chapterIndex.takeIf { it >= 0 }
            ?.let { CHAPTER_SEGMENT.matchEntire(segments[it])?.groupValues?.getOrNull(1) }
            .orEmpty()
        val urlSeriesSlug = chapterIndex.takeIf { it > 0 }
            ?.let { segments[it - 1] }
            ?.takeIf { it.lowercase() !in GENERIC_SEGMENTS }
            .orEmpty()

        val urlSeriesTitle = slugToTitle(urlSeriesSlug)
        val otherTitlePart = titleParts.firstOrNull { it != titlePart }.orEmpty()
        // "Series Name | Chapter 4" has the series on the other side of the separator, while
        // "Chapter 4 | Example Reader" has only the site name there. A word shared with the URL
        // slug is the signal that the other side is the series and not the site.
        val titleSeriesFromOther = otherTitlePart.takeIf { other ->
            urlSeriesTitle.isNotBlank() && urlSeriesTitle
                .split(' ')
                .any { word -> word.length >= 3 && other.contains(word, ignoreCase = true) }
        }.orEmpty()
        val series = titleSeries.ifBlank { titleSeriesFromOther }.ifBlank { urlSeriesTitle }
            .ifBlank { slugToTitle(segments.firstOrNull { it.lowercase() !in GENERIC_SEGMENTS }.orEmpty()) }
            .ifBlank { otherTitlePart }
        val chapter = titleChapter.ifBlank { urlChapter }.ifBlank { "?" }
        val sub = titleSub.takeIf { it.isNotBlank() && !CHAPTER_IN_TITLE.containsMatchIn(it) }.orEmpty()
        return ChapterIdentity(
            series = series.ifBlank { "Truyện chưa rõ tên" },
            chapter = chapter,
            chapterTitle = sub.take(120),
            sourceUrl = url,
        )
    }

    /** "milf-hunting-in-another-world" → "Milf Hunting In Another World". */
    fun slugToTitle(slug: String): String {
        val words = slug.replace('_', ' ').replace('-', ' ')
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (words.isEmpty()) return ""
        return words.split(' ').joinToString(" ") { word ->
            word.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }
    }

    /** Removes only characters a file system or ZIP path cannot carry reliably. */
    fun sanitize(name: String): String = name
        .replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "-")
        .replace("..", "-")
        .replace(Regex("""\s+"""), " ")
        .trim()
}
