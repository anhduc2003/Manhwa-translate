package com.manhwatranslate.core.translate

import java.text.Normalizer

/**
 * Normalizes OCR comic lettering before feeding translators:
 * - Rejoins hyphenated line-wrapped words (`"CARE-\nFUL"` / `"CARE- FUL"` -> `"CAREFUL"`) before spacing collapse.
 * - Collapses soft line breaks (`\n`, `\r`, `\t`) inside speech bubbles into spaces so tokenizers never emit `<unk>`.
 * - Normalizes Unicode (`NFKC`) to turn fullwidth punctuation / smart quotes into standard tokens.
 * - Repairs common OCR artifacts in English lettering: a lowercase `l`/`ľ` read for `I` before a
 *   contraction (`"ľ'm"` -> `"I'm"`), missing apostrophes (`"THATS"` -> `"THAT'S"`), and a trailing
 *   `J`/`1` read for `!` on a long all-caps line (`"HEREJ"` -> `"HERE!"`).
 * - Converts majority ALL-CAPS English manga/manhwa lettering (even with 1-2 OCR lowercase glitches like `"YOu'RE"`)
 *   into natural sentence case while preserving `"I"`, `"OK"`, `"HP"`, and hyphenated character names (`"Sung-Jin"`).
 * - Provides [splitClauses] so multi-sentence bubbles never lose interjections or trailing sentences in Seq2Seq models.
 */
object ComicTextNormalizer {

    private val HYPHEN_LINE_WRAP = Regex("""([A-Za-z]{2,})-\s*[\r\n]+\s*([A-Za-z]{2,})""")
    private val HYPHEN_SPACE_SPLIT = Regex("""([A-Za-z]{2,})-\s+([A-Za-z]{2,})""")
    private val WHITESPACE = Regex("""[\r\n\t]+|\s{2,}""")
    private val STRAY_EDGES = Regex("""^[|\[\]]+|\s+[|\[\]]+$""")
    private val SPACE_BEFORE_PUNCT = Regex("""\s+([!?.,:;]+)""")
    private val STANDALONE_I = Regex("""\bi(?=('m|'ve|'ll|'d|'s|\b))""", RegexOption.IGNORE_CASE)
    internal val SHORT_KEEP_UPPER = setOf("OK", "HP", "MP", "XP", "SP", "KO", "VIP", "NPC", "GM", "UI", "AI", "IQ", "GG", "VS", "TV")
    private val ABBREVIATIONS = setOf("mr", "mrs", "ms", "dr", "prof", "st", "lv", "no", "jr", "sr", "vs", "etc")

    /** A lowercase L or Slovak ľ read for the pronoun I before a contraction: `ľ'm`, `l've`. */
    private val OCR_APOSTROPHE_I = Regex("""(?iu)(?<![\p{L}\p{N}])[ľĽlL](?=['’](?:m|ve|ll|d)\b)""")

    /**
     * `ITS` is only turned into `IT'S` when the next word makes the contraction likely; the
     * possessive ("its colour") is left alone.
     */
    private val ITS_CONTRACTION = Regex(
        """(?<![\p{L}\p{N}])(?iu:its)(?=\s+(?iu:my|your|his|her|our|their|the|a|an|not|been|be|going|gonna|time|ok|okay|fine|over|just|so|too|all|only|about|because|like|what|how|why|when|where|who|that|this|true|real|me|you|him|us|them)\b)""",
    )

    private val CONTRACTIONS = listOf(
        "thats" to "that's",
        "youre" to "you're",
        "dont" to "don't",
        "cant" to "can't",
        "wont" to "won't",
        "ive" to "i've",
        "isnt" to "isn't",
        "arent" to "aren't",
        "didnt" to "didn't",
        "doesnt" to "doesn't",
        "couldnt" to "couldn't",
        "wouldnt" to "wouldn't",
        "shouldnt" to "shouldn't",
        "whats" to "what's",
        "lets" to "let's",
        "hes" to "he's",
        "shes" to "she's",
        "theyre" to "they're",
        "weve" to "we've",
        "youve" to "you've",
        "theyve" to "they've",
        "aint" to "ain't",
        "werent" to "weren't",
        "hasnt" to "hasn't",
        "havent" to "haven't",
        "hadnt" to "hadn't",
        "mustnt" to "mustn't",
        "neednt" to "needn't",
        "im" to "i'm",
        "youll" to "you'll",
        "theyll" to "they'll",
        "itll" to "it'll",
        "thatll" to "that'll",
        "wholl" to "who'll",
        "whatll" to "what'll",
        "shouldve" to "should've",
        "couldve" to "could've",
        "wouldve" to "would've",
        "mustve" to "must've",
        "mightve" to "might've",
        "wasnt" to "wasn't",
        "whos" to "who's",
        "hows" to "how's",
        "wheres" to "where's",
        "whens" to "when's",
        "whys" to "why's",
        "theres" to "there's",
        "heres" to "here's",
    )

    /** Words a recogniser commonly swaps a letter in; only whole-word, case-preserving fixes. */
    private val OCR_WORD_FIXES: List<Pair<Regex, String>> = listOf(
        Regex("""(?iu)(?<![\p{L}\p{N}])GOLLEGE(?![\p{L}\p{N}])""") to "COLLEGE",
        Regex("""(?iu)\(OLLEGE(?![\p{L}\p{N}])""") to "COLLEGE",
        Regex("""(?iu)(?<![\p{L}\p{N}])Fven(?![\p{L}\p{N}])""") to "Even",
        Regex("""(?iu)(?<![\p{L}\p{N}])Kinv(?![\p{L}\p{N}])""") to "Kind",
        Regex("""(?iu)(?<![\p{L}\p{N}])Goov(?![\p{L}\p{N}])""") to "Good",
        Regex("""(?iu)(?<![\p{L}\p{N}])Viviv(?![\p{L}\p{N}])""") to "Vivid",
        Regex("""(?iu)(?<![\p{L}\p{N}])shoulv(?![\p{L}\p{N}])""") to "should",
        Regex("""(?iu)(?<![\p{L}\p{N}])ANV(?![\p{L}\p{N}])""") to "ANY",
        Regex("""(?iu)(?<![\p{L}\p{N}])Lisł(?![\p{L}\p{N}])""") to "Listen",
        Regex("""(?iu)(?<![\p{L}\p{N}])Whe\s+hew(?![\p{L}\p{N}])""") to "Whew",
        Regex("""(?iu)(?<![\p{L}\p{N}])Sulba(?![\p{L}\p{N}])""") to "Sudden",
        Regex("""(?iu)(?<![\p{L}\p{N}])Het(?=\s+some\b)""") to "Get",
        Regex("""(?iu)(?<![\p{L}\p{N}])Div(?=\s+(?:things|you|he|she|they|we|it|i|this|that|the|a|an|your|my|his|her|our|their)\b)""") to "Did",
        Regex("""(?iu)(?<![\p{L}\p{N}])scenel(?![\p{L}\p{N}])""") to "scene!",
        Regex("""(?iu)\(5(?=\s+[A-Za-z])""") to "Is",
        Regex("""(?iu)(?<![\p{L}\p{N}])#he(?![\p{L}\p{N}])""") to "the",
        Regex("""(?iu)(?<![\p{L}\p{N}])#his(?![\p{L}\p{N}])""") to "this",
        Regex("""(?iu)(?<![\p{L}\p{N}])#is(?![\p{L}\p{N}])""") to "this",
        Regex("""(?iu)(?<![\p{L}\p{N}])#at(?![\p{L}\p{N}])""") to "that",
        Regex("""(?iu)(?<![\p{L}\p{N}])#e(?![\p{L}\p{N}])""") to "the",
        Regex("""(?iu)(?<![\p{L}\p{N}])łe(?![\p{L}\p{N}])""") to "the",
        Regex("""(?iu)(?<![\p{L}\p{N}])hezk(?![\p{L}\p{N}])""") to "heck",
        Regex("""(?iu)(?<![\p{L}\p{N}])Ke(?=\s+heck\b)""") to "the",
        Regex("""(?iu)(?<![\p{L}\p{N}])Saiv(?![\p{L}\p{N}])""") to "said",
        Regex("""(?iu)(?<![\p{L}\p{N}])Ihave(?![\p{L}\p{N}])""") to "I have",
    )

    /** A digit `1` or a bar `|` read for the pronoun I before a verb or contraction. */
    private val OCR_ONE_FOR_I = Regex(
        """(?iu)(?<![\p{L}\p{N}])1(?=\s+(?:was|am|ran|had|think|know|can|will|would|don't|did|have|want|need|love|hate|saw|told|said|feel|felt|got|made|took|came|went|looked|tried|thought|wasn't|couldn't|didn't|haven't|won't|still|just|really|never|always|only|also|guess|suppose|mean|hope|wish|like|go|going|gonna|get|give|put|keep|let|leave|call|try|use|work|show|play|run|move|live|believe|hold|bring|happen|write|sit|stand|lose|pay|meet|learn|change|lead|understand|watch|follow|stop|create|speak|read|allow|add|spend|grow|open|walk|win|offer|remember|consider|appear|buy|wait|serve|die|send|expect|build|stay|fall|cut|reach|kill|remain|suggest|raise|pass|sell|require|report|decide|pull|return|explain|develop|carry|break|receive|agree|support|hit|produce|eat|cover|catch|draw|choose|cause|point|listen|realize|place|close|involve|increase|reduce|describe|notice|turn|start|begin|end|finish|help|talk)\b)""",
    )
    private val OCR_ONE_CONTRACTION = Regex("""(?iu)(?<![\p{L}\p{N}])1(?=['’](?:m|ve|ll|d)\b)""")
    private val OCR_BAR_FOR_I = Regex("""(?<![\p{L}\p{N}])\|(?![\p{L}\p{N}])""")
    /** A stray `1` the detector read off a mark before a sentence: `1 THIS IS JUST SEX`. */
    private val LEADING_ONE_NOISE = Regex("""^\s*1\s+(?=[A-Z])""")
    private val OCR_GLUED_I = Regex(
        """(?iu)(?<![\p{L}\p{N}])I(?=(?:still|think|was|am|had|have|can|could|will|would|should|don't|did|didn't|know|want|need|love|hate|told|said|saw|feel|felt|got|made|took|came|went|looked|tried|thought|suddenly|just|really|never|always|only|also|even|guess|suppose|mean|hope|wish|like|go|going|gonna|get|give|put|keep|let|leave|call|try|use|work|show|play|run|move|live|believe|hold|bring|happen|write|sit|stand|lose|pay|meet|learn|change|lead|understand|watch|follow|stop|create|speak|read|allow|add|spend|grow|open|walk|win|offer|remember|consider|appear|buy|wait|serve|die|send|expect|build|stay|fall|cut|reach|kill|remain|suggest|raise|pass|sell|require|report|decide|pull|return|explain|develop|carry|break|receive|agree|support|hit|produce|eat|cover|catch|draw|choose|cause|point|listen|realize|place|close|involve|increase|reduce|describe|notice|turn|start|begin|end|finish|help|talk)\b)""",
    )
    private val US_PRONOUN = Regex(
        """(?iu)(?<![\p{L}\p{N}])(with|to|for|of|at|from|about|between|among|tell|ask|join|help|see|meet|like|love|hate|need|want|give|show|teach|let|make|have|get|take|bring|call|visit|excuse|pardon)\s+US(?![\p{L}\p{N}])""",
    )
    private val ZERO_WORD_FIXES = listOf(
        "g0" to "go", "g0es" to "goes", "g0ing" to "going", "g0t" to "got", "g0nna" to "gonna",
        "s0" to "so", "n0" to "no", "d0" to "do", "d0es" to "does", "d0n't" to "don't",
        "t0" to "to", "wh0" to "who", "y0u" to "you", "y0ur" to "your", "c0me" to "come",
        "c0uld" to "could", "w0uld" to "would", "sh0uld" to "should", "ab0ut" to "about",
        "kn0w" to "know", "pr0bably" to "probably", "l0ve" to "love", "l0ok" to "look",
        "m0re" to "more", "n0t" to "not", "n0w" to "now", "h0w" to "how", "s0me" to "some",
        "s0mething" to "something", "s0meone" to "someone", "n0thing" to "nothing",
        "n0body" to "nobody", "t0day" to "today", "t0m0rrow" to "tomorrow", "t0night" to "tonight",
        "t0gether" to "together", "st0p" to "stop", "st0ry" to "story", "w0rld" to "world",
        "w0rk" to "work", "w0rd" to "word", "w0rds" to "words", "h0pe" to "hope",
        "h0nestly" to "honestly", "m0ment" to "moment", "m0ther" to "mother", "f0r" to "for",
        "f0rget" to "forget", "bef0re" to "before", "bec0me" to "become", "d0ne" to "done",
        "d0ing" to "doing", "g0d" to "god", "g0ddamn" to "goddamn", "h0ly" to "holy",
        "0h" to "oh", "0ops" to "oops", "w0w" to "wow", "w0rried" to "worried", "w0rry" to "worry",
        "s0rry" to "sorry", "t0uch" to "touch", "t0ugh" to "tough", "en0ugh" to "enough",
        "thr0ugh" to "through", "th0usand" to "thousand", "y0ung" to "young", "y0uth" to "youth",
        "y0urself" to "yourself", "y0urselves" to "yourselves", "0k" to "ok", "0kay" to "okay",
        "0ther" to "other", "0nly" to "only", "0ver" to "over", "0ut" to "out", "0pen" to "open",
        "0ff" to "off", "0r" to "or", "0ur" to "our", "0f" to "of", "0n" to "on",
    )
    /**
     * EasyOCR reads a `t` as Polish `ł` on English lettering ("słart", "wiłh", "ouł"). The app
     * does not translate Polish, so the stroke is repaired unless the line carries other Polish
     * letters that prove it really is Polish.
     */
    private val POLISH_MARKS = Regex("""[ąćęńśźżĄĆĘŃŚŹŻ]""")
    private val OCR_L_STROKE_WORDS = listOf(
        Regex("""(?iu)(?<![\p{L}\p{N}])łałer(?![\p{L}\p{N}])""") to "later",
    )
    private val UNDERSCORE_BEFORE_PUNCT = Regex("""_+(?=[!?.,:;])""")
    private val DOT_QUESTION = Regex("""\.\s*\?""")
    private val QUESTION_DOT = Regex("""\?\s*\.""")

    /**
     * Cleans OCR lettering before translation. [sentenceCase] converts all-caps scan lettering
     * into sentence case for machine translators; prompt-carrying models read the original
     * casing better, so they keep names and emphasis intact.
     */
    fun normalize(text: String, sentenceCase: Boolean = true): String {
        val dehyphenated = Normalizer.normalize(text, Normalizer.Form.NFKC)
            .replace(HYPHEN_LINE_WRAP, "$1$2")
            .replace(HYPHEN_SPACE_SPLIT, "$1$2")
        val collapsed = dehyphenated
            .replace(WHITESPACE, " ")
            .replace(SPACE_BEFORE_PUNCT, "$1")
            .replace("..", "...")
            .replace("....", "...")
            .replace(STRAY_EDGES, "")
            .trim()
        if (collapsed.isEmpty()) return collapsed
        val cleaned = cleanOcrArtifacts(collapsed)
        return if (sentenceCase && isAllCapsLatin(cleaned)) toSentenceCase(cleaned) else cleaned
    }

    /**
     * Splits a multi-sentence bubble into independent clauses at strong sentence terminators (`.`, `!`, `?`,
     * `。`, `！`, `？`) so Seq2Seq models like NLLB-200 never truncate a second sentence or drop leading interjections
     * such as `"What? You were awake?"` or `"Oi, Sung-Jin! You're going to school?"`.
     */
    fun splitClauses(normalizedText: String): List<String> {
        val clean = normalizedText.trim()
        if (clean.length <= 14) return listOf(clean)

        val parts = ArrayList<String>(4)
        var start = 0
        var i = 0
        while (i < clean.length) {
            val ch = clean[i]
            val isAsciiEnd = ch == '.' || ch == '!' || ch == '?'
            val isCjkEnd = ch == '。' || ch == '！' || ch == '？'
            if (isAsciiEnd || isCjkEnd) {
                var end = i + 1
                while (end < clean.length && clean[end] in charArrayOf('.', '!', '?', '。', '！', '？', '"', '\'', '”', '’', ')')) {
                    end++
                }
                val slice = clean.substring(start, end)
                val isEllipsis = slice.endsWith("...") || slice.endsWith("…")
                val lastWord = slice.trimEnd('.', '!', '?', '"', '\'', ' ').substringAfterLast(' ').lowercase()
                val nextStart = if (end < clean.length && clean[end] == ' ') end + 1 else end
                val hasFollowingClause = nextStart < clean.length &&
                    clean.length - nextStart >= 3 &&
                    (!isAsciiEnd || end < clean.length && (clean[end] == ' ' || isCjkEnd))

                if (!isEllipsis && lastWord !in ABBREVIATIONS && hasFollowingClause) {
                    val trimmed = slice.trim()
                    if (trimmed.isNotEmpty()) parts += trimmed
                    start = nextStart
                    i = nextStart
                    continue
                }
            }
            i++
        }
        if (start < clean.length) {
            val tail = clean.substring(start).trim()
            if (tail.isNotEmpty()) parts += tail
        }
        return if (parts.size <= 1) listOf(clean) else parts
    }

    private fun cleanOcrArtifacts(text: String): String {
        var out = OCR_APOSTROPHE_I.replace(text, "I")
        out = ITS_CONTRACTION.replace(out) { match ->
            val matched = match.value
            when {
                matched.all { it.isUpperCase() } -> "IT'S"
                matched.firstOrNull()?.isUpperCase() == true -> "It's"
                else -> "it's"
            }
        }
        for ((word, replacement) in CONTRACTIONS) {
            out = replaceWord(out, word, replacement)
        }
        out = repairOcrWords(out)
        out = LEADING_ONE_NOISE.replace(out, "")
        out = Regex("""(?iu)(\bis\s+)His(?=\s*[.?!_]|$)""").replace(out) { match ->
            match.groupValues[1] + "this"
        }
        out = Regex("""(?iu)(\bwhy\s+are\s+)Hey(?=\s+laughing\b)""").replace(out) { match ->
            match.groupValues[1] + "they"
        }
        out = Regex("""(?iu)(\bthis);\s+(though)\b""").replace(out) { match ->
            match.groupValues[1] + ", " + match.groupValues[2]
        }
        out = fixTrailingOcrBang(out)
        out = out.replace(UNDERSCORE_BEFORE_PUNCT, "")
        out = out.replace(DOT_QUESTION, "?")
        out = out.replace(QUESTION_DOT, "?")
        out = out.replace(Regex("""(?iu)([A-Za-z])-\?"""), "$1...?")
        out = out.replace(SPACE_BEFORE_PUNCT, "$1")
        return out
    }

    /**
     * Repairs the recogniser's word-level misreads without changing the lettering's case, so the
     * same pass can clean the original OCR line before names are restored from it.
     */
    fun repairOcrWords(text: String): String {
        var out = text
        for ((pattern, replacement) in OCR_WORD_FIXES) {
            out = pattern.replace(out) { match -> matchCase(match.value, replacement) }
        }
        if (!POLISH_MARKS.containsMatchIn(out)) {
            for ((pattern, replacement) in OCR_L_STROKE_WORDS) {
                out = pattern.replace(out) { match -> matchCase(match.value, replacement) }
            }
            out = out.replace('ł', 't').replace('Ł', 'T')
        }
        out = OCR_ONE_FOR_I.replace(out, "I")
        out = OCR_ONE_CONTRACTION.replace(out, "I")
        out = OCR_BAR_FOR_I.replace(out, "I")
        out = OCR_GLUED_I.replace(out, "I ")
        out = US_PRONOUN.replace(out) { match -> match.groupValues[1] + " us" }
        for ((word, replacement) in ZERO_WORD_FIXES) {
            out = replaceWord(out, word, replacement)
        }
        return out
    }

    private fun matchCase(matched: String, replacement: String): String {
        val letters = matched.filter(Char::isLetter)
        if (letters.isEmpty()) return replacement
        return when {
            letters.all { it.isUpperCase() } -> replacement.uppercase()
            letters.first().isUpperCase() -> replacement.replaceFirstChar { it.uppercaseChar() }
            else -> replacement
        }
    }

    private fun replaceWord(text: String, word: String, replacement: String): String {
        val pattern = Regex("""(?<![\p{L}\p{N}])${Regex.escape(word)}(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)
        return pattern.replace(text) { match ->
            val matched = match.value
            when {
                matched.all { !it.isLetter() || it.isUpperCase() } && matched.count { it.isLetter() } >= 2 ->
                    replacement.uppercase()
                matched.firstOrNull { it.isLetter() }?.isUpperCase() == true ->
                    replacement.replaceFirstChar { it.uppercaseChar() }
                else -> replacement
            }
        }
    }

    /**
     * A long all-caps line ending in `J` or `1` is almost always a `!` the recogniser misread:
     * `"ON THE LINE HEREJ"` is `"ON THE LINE HERE!"`. Short lines and names are left alone.
     */
    private fun fixTrailingOcrBang(text: String): String {
        if (!isAllCapsLatin(text)) return text
        val trimmed = text.trim()
        val words = trimmed.split(Regex("\\s+"))
        if (words.size < 3) return text
        val last = words.last()
        if (last.length < 4) return text
        val tail = last.last()
        if ((tail == 'J' || tail == '1') && last.dropLast(1).any { it.isLetter() }) {
            return trimmed.dropLast(1) + "!"
        }
        return text
    }

    private fun isAllCapsLatin(text: String): Boolean {
        var upper = 0
        var lower = 0
        for (ch in text) {
            if (ch in 'A'..'Z') upper++
            else if (ch in 'a'..'z') lower++
        }
        return upper >= 4 && (lower == 0 || upper >= lower * 0.65f)
    }

    private fun toSentenceCase(text: String): String {
        val tokens = text.split(' ')
        val sb = StringBuilder(text.length)
        var capitalizeNext = true
        for ((index, rawToken) in tokens.withIndex()) {
            if (index > 0) sb.append(' ')
            val cleanAlpha = rawToken.trim { !it.isLetter() }
            val fixed = if (cleanAlpha.uppercase() in SHORT_KEEP_UPPER && cleanAlpha.length <= 3) {
                rawToken.uppercase()
            } else {
                formatToken(rawToken, capitalizeFirst = capitalizeNext)
            }
            sb.append(fixed)
            capitalizeNext = rawToken.endsWith('.') || rawToken.endsWith('!') || rawToken.endsWith('?')
        }
        return sb.toString()
    }

    private fun formatToken(rawToken: String, capitalizeFirst: Boolean): String {
        // Hyphenated tokens in comic bubbles (e.g. "SUNG-JIN") are commonly Romanized Korean/Japanese names;
        // capitalize each hyphen segment so NMT models preserve them as proper names instead of dropping them.
        if ('-' in rawToken && rawToken.count { it == '-' } == 1 && rawToken.any { it.isLetter() }) {
            val segments = rawToken.split('-')
            if (segments.all { seg -> seg.count { it.isLetter() } in 2..8 }) {
                return segments.joinToString("-") { seg -> capitalizeLeadingLetter(seg.lowercase()) }
            }
        }
        val lower = rawToken.lowercase()
        val replacedI = STANDALONE_I.replace(lower) { "I" }
        return if (capitalizeFirst) capitalizeLeadingLetter(replacedI) else replacedI
    }

    private fun capitalizeLeadingLetter(token: String): String {
        val chars = token.toCharArray()
        val firstLetterIdx = chars.indexOfFirst { it.isLetter() }
        if (firstLetterIdx >= 0) {
            chars[firstLetterIdx] = chars[firstLetterIdx].uppercaseChar()
        }
        return String(chars)
    }
}
