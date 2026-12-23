package com.manhwatranslate.core.web

import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest

/**
 * Reads a reading session out of the web: which chapter a URL names, which images it carries and
 * which chapter follows it.
 *
 * The reader used to treat every page load as a fresh chapter, so going back to the chapter list
 * and returning threw away the translation that had already been paid for. A chapter is named by
 * its normalised URL — tracking parameters, fragments and trailing slashes do not make a new one —
 * and that key is what the on-disk history and the prefetched pages hang off.
 */
object WebChapterIndex {

    const val MAX_TITLE_CHARS = 160

    /** A link on a chapter page that may point at the next chapter. */
    data class ChapterLink(
        val url: String,
        val text: String = "",
        val rel: String = "",
        val classes: String = "",
        val id: String = "",
    )

    private val DEFAULT_PORTS = mapOf("http" to 80, "https" to 443)
    private val TRACKING_PARAMS = setOf(
        "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content",
        "fbclid", "gclid", "yclid", "msclkid", "ref", "referrer", "_ga", "_gl",
    )
    private val CHAPTER_SEGMENT = Regex(
        """(?i)^(?:chapter|chương|chuong|chap|ch|capitulo|capítulo|capitolo|cap|episodio|episode|ep|part|parte|tap)[-_ ]?([0-9]+(?:\.[0-9]+)?)$""",
    )
    private val CHAPTER_IN_PATH = Regex(
        """(?i)/(?:chapter|chương|chuong|chap|ch|capitulo|capítulo|capitolo|cap|episodio|episode|ep|part|parte)[-_ ]?([0-9]+(?:\.[0-9]+)?)/?$""",
    )
    private val CHAPTER_IN_TEXT = Regex(
        """(?i)\b(?:chapter|chương|chuong|chap|ch\.|capitulo|capítulo|capitolo|episodio|episode|parte)\s*#?\s*([0-9]+(?:\.[0-9]+)?)\b""",
    )
    private val NEXT_TEXT = Regex(
        """(?i)(?:^|\b)(?:next|sau|tiếp|tiep|kế tiếp|ke tiep|次の|次へ|下一|下章)(?:\b|$)|»""",
    )
    private val PREVIOUS_TEXT = Regex(
        """(?i)(?:^|\b)(?:prev|previous|trước|truoc|trước đó|前の|上一)(?:\b|$)|«""",
    )
    private val IMG_TAG = Regex("""(?is)<img\b[^>]*>""")
    private val META_TAG = Regex("""(?is)<meta\b[^>]*>""")
    private val LINK_TAG = Regex("""(?is)<link\b[^>]*>""")
    private val SOURCE_TAG = Regex("""(?is)<source\b[^>]*>""")
    private val ANCHOR_TAG = Regex("""(?is)<a\b[^>]*>""")
    private val ATTRIBUTE = Regex(
        """(?i)([a-z_:][-a-z0-9_:.]*)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>`]+))""",
    )
    private val ANY_HTTP_URL = Regex("""(?i)https?://[^\s"'<>\\]+""")
    private val PAGE_IMAGE_PATH = Regex(
        """(?i)(?:/|^)(?:[0-9]{1,4}[-_.])?[0-9a-f]{0,12}[-_.]?[0-9]{2,5}\.(?:jpe?g|png|webp)(?:\?|$)""",
    )
    private val IMAGE_EXTENSION = Regex("""(?i)\.(?:jpe?g|png|webp|avif)(?:\?|$)""")
    private val REJECT_WORDS = Regex(
        """(?i)(logo|avatar|icon|favicon|sprite|placeholder|loading|spinner|blank|spacer|banner|(?:^|[^a-z])ads?[-_/]|advert|emoji|badge|cover|thumbnail|thumb)""",
    )
    private val COVER_FALLBACK_REJECT = Regex(
        """(?i)(logo|avatar|icon|favicon|sprite|placeholder|loading|spinner|blank|spacer|banner|ads?[-_/]|advert|emoji|badge)""",
    )
    private val DECORATIVE_HINT = Regex(
        """(?i)(logo|avatar|icon|badge|emoji|profile|userpic|sprite|w-\[\d{1,2}px\]|h-\[\d{1,2}px\])""",
    )

    /** The canonical form two loads of the same chapter share. */
    fun normalizeUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase() ?: return null
        val port = uri.port.takeIf { it > 0 && it != DEFAULT_PORTS[scheme] }?.let { ":$it" }.orEmpty()
        val path = uri.path.orEmpty().ifEmpty { "/" }.let { if (it.length > 1) it.trimEnd('/') else it }
        val query = uri.rawQuery.orEmpty()
            .split('&')
            .filter { it.isNotBlank() }
            .filterNot { part ->
                val name = part.substringBefore('=').lowercase()
                name in TRACKING_PARAMS || name.startsWith("utm_")
            }
            .joinToString("&")
        return buildString {
            append(scheme).append("://").append(host).append(port).append(path)
            if (query.isNotEmpty()) append('?').append(query)
        }
    }

    /** A stable, file-name-safe key for the chapter's normalised URL. */
    fun keyOf(url: String): String {
        val normalized = normalizeUrl(url) ?: url.trim()
        return sha1(normalized).take(32)
    }

    /**
     * The series the chapter belongs to: the URL up to the chapter segment, so
     * `/manga/x/chapter-3` and `/manga/x/chapter-4` share one. A URL without a chapter segment
     * keeps its whole path.
     */
    fun seriesKey(url: String): String {
        val normalized = normalizeUrl(url) ?: return url.trim()
        val uri = runCatching { URI(normalized) }.getOrNull() ?: return normalized
        val segments = uri.path.orEmpty().split('/').filter { it.isNotBlank() }
        val chapterIndex = segments.indexOfFirst { CHAPTER_SEGMENT.matches(decode(it)) }
        val kept = if (chapterIndex > 0) segments.take(chapterIndex) else segments
        return buildString {
            append(uri.scheme).append("://").append(uri.host)
            if (uri.port > 0 && uri.port != DEFAULT_PORTS[uri.scheme]) append(':').append(uri.port)
            append('/').append(kept.joinToString("/"))
        }.trimEnd('/')
    }

    fun chapterNumber(url: String): Double? {
        val path = runCatching { URI(url).path.orEmpty() }.getOrDefault("")
        val fromPath = CHAPTER_IN_PATH.find(path)?.groupValues?.getOrNull(1)
            ?: path.split('/').filter { it.isNotBlank() }
                .firstNotNullOfOrNull { CHAPTER_SEGMENT.matchEntire(decode(it))?.groupValues?.getOrNull(1) }
        return fromPath?.toDoubleOrNull()
    }

    fun looksLikeChapter(url: String): Boolean = chapterNumber(url) != null

    /**
     * The chapter that follows [currentUrl] among the links a page offers.
     *
     * The closest higher chapter number in the same series wins, which is the reader's real
     * "next" even when the site also links the newest chapter or an advertisement. A page that
     * numbers its chapters unusually still gets the link it labelled next, because a number-less
     * page falls back to `rel=next` or the next/tiep/sau wording.
     */
    fun pickNextChapter(currentUrl: String, candidates: List<ChapterLink>): ChapterLink? {
        val currentKey = normalizeUrl(currentUrl) ?: return null
        val currentNumber = chapterNumber(currentKey)
        val series = seriesKey(currentKey)
        val seen = HashSet<String>()
        val usable = candidates.mapNotNull { link ->
            val resolved = resolveUrl(currentKey, link.url) ?: return@mapNotNull null
            val normalized = normalizeUrl(resolved) ?: return@mapNotNull null
            if (normalized == currentKey || !seen.add(normalized)) return@mapNotNull null
            if (seriesKey(normalized) != series) return@mapNotNull null
            link.copy(url = normalized)
        }
        val numbered = usable.mapNotNull { link -> chapterNumber(link.url)?.let { link to it } }
        if (currentNumber != null) {
            numbered.filter { it.second > currentNumber }
                .minByOrNull { it.second - currentNumber }
                ?.let { return it.first }
            // A numbered chapter with no higher sibling is the last one. The previous chapter is
            // always on the page, and returning it as "next" made the reader offer to translate
            // a chapter it had already passed. Only an explicitly labelled next may still win.
            usable.firstOrNull(::isLabelledNext)?.let { return it }
            return null
        }
        usable.firstOrNull(::isLabelledNext)?.let { return it }
        numbered.minByOrNull { it.second }?.let { return it.first }
        // A site that uses bare numbers in the path ("/read/series/3" -> "/4") has no chapter
        // segment to recognise, so its own "next" label is the only evidence it offers. It is
        // still the same host, and the label must beat returning nothing.
        return candidates.mapNotNull { link ->
            val resolved = resolveUrl(currentKey, link.url) ?: return@mapNotNull null
            val normalized = normalizeUrl(resolved) ?: return@mapNotNull null
            if (normalized == currentKey) return@mapNotNull null
            if (runCatching { URI(normalized).host }.getOrNull() !=
                runCatching { URI(currentKey).host }.getOrNull()
            ) {
                return@mapNotNull null
            }
            link.copy(url = normalized).takeIf(::isLabelledNext)
        }.firstOrNull()
    }

    private fun isLabelledNext(link: ChapterLink): Boolean =
        link.rel.equals("next", ignoreCase = true) ||
            NEXT_TEXT.containsMatchIn(link.text) ||
            NEXT_TEXT.containsMatchIn(link.classes) ||
            NEXT_TEXT.containsMatchIn(link.id)

    /** Every anchor on a page, for a reader that would rather not run a second JS scan. */
    fun links(html: String, pageUrl: String): List<ChapterLink> = ANCHOR_TAG.findAll(html).mapNotNull { match ->
        val raw = match.value
        val attrs = attributes(raw)
        val href = attrs["href"] ?: return@mapNotNull null
        val resolved = resolveUrl(pageUrl, href) ?: return@mapNotNull null
        if (!resolved.startsWith("http")) return@mapNotNull null
        ChapterLink(
            url = resolved,
            text = raw.substringAfter('>', "").replace(Regex("(?is)<[^>]+>"), " ")
                .replace(Regex("\\s+"), " ").trim().take(80),
            rel = attrs["rel"].orEmpty(),
            classes = attrs["class"].orEmpty(),
            id = attrs["id"].orEmpty(),
        )
    }.toList()

    /**
     * The strip URLs a chapter page points at, in reading order.
     *
     * A lazy page keeps the thumbnail in `src` and the real strip in `data-src`, `srcset` or a
     * `<picture>` source, so every attribute is considered and the widest entry of a srcset is
     * taken. Decorative images are dropped by URL; a page that puts the strips in JSON still
     * yields them through the fallback scan, which only accepts chapter-ish image paths.
     */
    fun imageUrls(html: String, pageUrl: String): List<String> {
        val found = LinkedHashMap<String, Int>()
        fun add(raw: String?, width: Int = 0) {
            val resolved = resolveUrl(pageUrl, raw?.let(::unescapeHtml).orEmpty()) ?: return
            if (!IMAGE_EXTENSION.containsMatchIn(resolved)) return
            if (REJECT_WORDS.containsMatchIn(resolved)) return
            if (resolved.startsWith("data:") || resolved.startsWith("blob:")) return
            if (!resolved.startsWith("http")) return
            val current = found[resolved]
            if (current == null || width > current) found[resolved] = width
        }

        for (tag in IMG_TAG.findAll(html)) {
            val attrs = attributes(tag.value)
            val width = attrs["width"]?.toIntOrNull() ?: 0
            val height = attrs["height"]?.toIntOrNull() ?: 0
            if (width in 1..120 || height in 1..120) continue
            val hint = listOf(
                attrs["class"].orEmpty(),
                attrs["alt"].orEmpty(),
                attrs["id"].orEmpty(),
                attrs["aria-label"].orEmpty(),
            ).joinToString(" ")
            if (DECORATIVE_HINT.containsMatchIn(hint)) continue
            // One strip per <img>: a lazy page keeps a thumbnail in `src` and the real artwork in
            // a data attribute, and taking both would download (and translate) the same page
            // twice, once at thumbnail size.
            val chosen = listOf(
                attrs["data-src"],
                attrs["data-original"],
                attrs["data-lazy-src"],
                attrs["data-image"],
                attrs["data-url"],
                biggestSrcset(attrs["data-srcset"]),
                biggestSrcset(attrs["srcset"]),
                attrs["src"],
            ).firstOrNull { !it.isNullOrBlank() }
            add(chosen)
        }
        for (tag in SOURCE_TAG.findAll(html)) {
            val attrs = attributes(tag.value)
            biggestSrcset(attrs["srcset"] ?: attrs["data-srcset"])?.let { add(it) }
        }
        if (found.isEmpty()) {
            for (match in ANY_HTTP_URL.findAll(html)) {
                val url = unescapeHtml(match.value)
                if (!PAGE_IMAGE_PATH.containsMatchIn(url) || REJECT_WORDS.containsMatchIn(url)) continue
                add(url)
            }
        }
        return found.keys.toList()
    }

    /**
     * The cover artwork the page advertises for its series.
     *
     * Series pages carry a single portrait cover in `og:image`. Chapter pages on Omega Scans put a
     * landscape chapter preview first and the real cover second, so the last `og:image` wins.
     * A site without the meta tags still gets its cover-looking `<img>` picked as a fallback.
     */
    fun coverUrl(html: String, pageUrl: String): String? {
        val openGraph = ArrayList<String>()
        val twitter = ArrayList<String>()
        for (tag in META_TAG.findAll(html)) {
            val attrs = attributes(tag.value)
            val property = attrs["property"] ?: attrs["name"] ?: continue
            val content = attrs["content"].orEmpty()
            val target = when {
                property.equals("og:image", ignoreCase = true) -> openGraph
                property.equals("twitter:image", ignoreCase = true) -> twitter
                else -> continue
            }
            val resolved = resolveUrl(pageUrl, content) ?: continue
            if (resolved.startsWith("data:") || resolved.startsWith("blob:")) continue
            target += resolved
        }
        openGraph.lastOrNull()?.let { return it }
        twitter.lastOrNull()?.let { return it }
        for (tag in LINK_TAG.findAll(html)) {
            val attrs = attributes(tag.value)
            if (!attrs["rel"].orEmpty().equals("image_src", ignoreCase = true)) continue
            val resolved = resolveUrl(pageUrl, attrs["href"].orEmpty()) ?: continue
            coverFallbackAllowed(resolved)?.let { return it }
        }
        for (tag in IMG_TAG.findAll(html)) {
            val attrs = attributes(tag.value)
            val hint = listOf(
                attrs["class"].orEmpty(),
                attrs["id"].orEmpty(),
                attrs["alt"].orEmpty(),
                attrs["src"].orEmpty(),
            ).joinToString(" ").lowercase()
            if (!hint.contains("cover") && !hint.contains("poster") && !hint.contains("thumbnail")) continue
            val raw = listOf(
                attrs["data-src"],
                attrs["data-original"],
                attrs["data-lazy-src"],
                attrs["data-image"],
                biggestSrcset(attrs["data-srcset"]),
                biggestSrcset(attrs["srcset"]),
                attrs["src"],
            ).firstOrNull { !it.isNullOrBlank() } ?: continue
            val resolved = resolveUrl(pageUrl, raw) ?: continue
            coverFallbackAllowed(resolved)?.let { return it }
        }
        return null
    }

    private fun coverFallbackAllowed(url: String): String? {
        if (!IMAGE_EXTENSION.containsMatchIn(url)) return null
        if (COVER_FALLBACK_REJECT.containsMatchIn(url)) return null
        return url
    }

    /** The largest candidate in a `srcset`, or its only URL. */
    fun biggestSrcset(value: String?): String? {
        if (value.isNullOrBlank()) return null
        var best: String? = null
        var bestWidth = -1.0
        for (part in value.split(',')) {
            val pieces = part.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
            val url = pieces.firstOrNull() ?: continue
            if (url.startsWith("data:")) continue
            val width = pieces.getOrNull(1)?.let { descriptor ->
                descriptor.removeSuffix("w").toDoubleOrNull()
                    ?: descriptor.removeSuffix("x").toDoubleOrNull()?.times(1000)
            } ?: 0.0
            if (width > bestWidth) {
                best = url
                bestWidth = width
            }
        }
        return best
    }

    /** Absolute URL for a possibly-relative reference, or null when it is not http(s). */
    fun resolveUrl(base: String, raw: String): String? {
        val trimmed = unescapeHtml(raw.trim())
        if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("javascript:")) return null
        if (trimmed.startsWith("data:") || trimmed.startsWith("blob:")) return null
        val resolved = runCatching { URI(base).resolve(trimmed).toString() }.getOrNull()
            ?: return trimmed.takeIf { it.startsWith("http") }
        return resolved.takeIf { it.startsWith("http://") || it.startsWith("https://") }
    }

    /** A title that can sit in a history row: one line, no site suffix and no control characters. */
    fun cleanTitle(raw: String, fallback: String = ""): String {
        val firstLine = raw.replace(Regex("""\s+"""), " ").trim()
        if (firstLine.isEmpty()) return fallback
        val withoutSite = firstLine.split(Regex("""\s*[|•]\s*""")).firstOrNull { part ->
            part.isNotBlank() && !part.trim().lowercase().let {
                it == "manga18.me" || it == "read manga online" || it.endsWith(" - read")
            }
        }.orEmpty()
        return (withoutSite.ifBlank { firstLine }).take(MAX_TITLE_CHARS)
    }

    private fun attributes(tag: String): Map<String, String> = buildMap {
        for (match in ATTRIBUTE.findAll(tag)) {
            val name = match.groupValues[1].lowercase()
            val value = match.groupValues[2]
                .ifEmpty { match.groupValues[3] }
                .ifEmpty { match.groupValues[4] }
            putIfAbsent(name, value)
        }
    }

    private fun decode(value: String): String =
        runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)

    private fun unescapeHtml(value: String): String = value
        .replace("&amp;", "&")
        .replace("&#38;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")

    private fun sha1(text: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
    }
}
