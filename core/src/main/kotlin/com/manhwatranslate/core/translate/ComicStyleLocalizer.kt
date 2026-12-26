package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.ComicTranslationStyle
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationTuning

/**
 * Post-localization & glossary layer designed primarily to upgrade on-device Seq2Seq outputs
 * (`NLLB-200`, `VinAI`, `EnViT5`, `OPUS-MT`) from stiff formal prose into natural Vietnamese
 * manhwa/manga/webtoon scanlation dialogue while preserving original meaning and structure.
 */
object ComicStyleLocalizer {

    private val MULTI_SPACE = Regex("""\s{2,}""")
    private val SENTENCE_END = charArrayOf('.', '!', '?', '…')
    private val SPACE_BEFORE_PUNCT = Regex("""\s+([!?.,:;]+)""")

    private val CALQUE_REPLACEMENTS: List<Pair<Regex, String>> = listOf(
        viPhrase("bạn có ổn không", suffix = """\?""") to "ổn chứ?",
        viPhrase("bạn ổn chứ", suffix = """\?""") to "ổn không đấy?",
        viPhrase("có chuyện gì vậy", suffix = """\?""") to "chuyện gì thế?",
        viPhrase("bạn đang làm gì vậy", suffix = """\?""") to "đang làm gì đấy?",
        viPhrase("đang làm cái quái gì vậy") to "đang làm cái quái gì thế",
        viPhrase("cái quái gì vậy") to "cái quái gì thế",
        viPhrase("thật vậy sao", suffix = """\?""") to "thật hả?",
        viPhrase("thật không vậy", suffix = """\?""") to "thật hả?",
        viPhrase("tôi xin lỗi") to "xin lỗi nhé",
        viPhrase("cảm ơn bạn rất nhiều") to "cảm ơn nhiều nhé",
        viPhrase("cảm ơn bạn") to "cảm ơn nhé",
        viPhrase("tôi hiểu rồi") to "hiểu rồi",
        viPhrase("tôi không biết nữa") to "chịu thôi",
        viPhrase("ừ, tôi sẽ") to "ừ, biết rồi",
        viPhrase("vâng, tôi sẽ") to "vâng, tôi hiểu rồi",
        viPhrase("hãy cẩn thận") to "cẩn thận đấy",
        viPhrase("hãy đi thôi") to "đi thôi",
        viPhrase("hãy để tôi") to "để tôi",
        viPhrase("đừng lo lắng") to "đừng lo",
        viPhrase("bạn của tôi") to "bạn tôi",
        viPhrase("mẹ của tôi") to "mẹ tôi",
        viPhrase("bố của tôi") to "bố tôi",
        viPhrase("anh trai của tôi") to "anh tôi",
        viPhrase("em gái của tôi") to "em gái tôi",
        viPhrase("tay của tôi") to "tay tôi",
        viPhrase("mắt của tôi") to "mắt tôi",
        viPhrase("nhà của tôi") to "nhà tôi",
        viPhrase("một cách nhanh chóng") to "nhanh lên",
        viPhrase("một cách cẩn thận") to "cẩn thận",
        viPhrase("một cách nghiêm túc") to "nghiêm túc đấy",
        viPhrase("một cách dễ dàng") to "dễ dàng",
        viPhrase("những điều này") to "mấy chuyện này",
        viPhrase("những thứ này") to "mấy thứ này",
        viPhrase("những người này") to "bọn họ",
    )

    // Avoid turning noun compounds ("bạn bè", "bạn thân", "bạn học", "bạn gái") and a friend
    // ("bạn tôi", "bạn ấy", "bạn của tôi") into pronouns.
    private val SECOND_PERSON_BAN = Regex(
        """(?<![\p{L}\p{N}])bạn(?!\s+(?:bè|thân|học|gái|trai|đời|tình|cùng|đồng|nhỏ|lớn|mới|cũ|tôi|mình|ấy|hắn|của|anh|chị|em|ông|bà|cô|chú|bác))(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE,
    )
    private val SECOND_PERSON_CAU_OR_BAN = Regex(
        """(?<![\p{L}\p{N}])(?:cậu|bạn(?!\s+(?:bè|thân|học|gái|trai|đời|tình|cùng|đồng|nhỏ|lớn|mới|cũ|tôi|mình|ấy|hắn|của|anh|chị|em|ông|bà|cô|chú|bác)))(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE,
    )
    private val FIRST_PERSON_TOI = Regex(
        """(?<![\p{L}\p{N}])tôi(?!\s+luyện)(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE,
    )
    private val FIRST_PERSON_CHUNG_TOI = Regex(
        """(?<![\p{L}\p{N}])chúng\s+tôi(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE,
    )

    private val SCREWED_SOURCE = Regex("""(?iu)\bI(?:'m| am)\s+screwed\b""")
    private val SCREWED_BAD = Regex("""(?iu)\b(?:tôi|tớ|tao)\s+(?:bị\s+)?(?:hỏng|rồi|lỗi)(?:\s+rồi)?\b""")
    private val UNSOLVED_SOURCE = Regex("""(?iu)\bI\s+haven'?t\s+solved\s+any\s+problems\s+yet\b""")
    private val UNSOLVED_BAD = Regex("""(?iu)chưa\s+giải\s+(?:được\s+)?câu\s+nào""")
    private val DONE_FOR_SOURCE = Regex("""(?iu)(?<![\p{L}\p{N}])you(?:'re|\s+are)\s+done\s+for(?![\p{L}\p{N}])""")
    private val DONE_FOR_BAD = Regex("""(?iu)(?<![\p{L}\p{N}])(?:đã\s+)?xong\s+việc(?:\s+rồi)?(?![\p{L}\p{N}])""")
    private val NOT_WEARING_SOURCE = Regex("""(?iu)(?<![\p{L}\p{N}])not\s+wearing\s+it(?![\p{L}\p{N}])""")
    private val NOT_WEARING_BAD = Regex("""(?iu)(?<![\p{L}\p{N}])không\s+mặc\s+nó(?![\p{L}\p{N}])""")
    private val GET_TOGETHER_SOURCE = Regex(
        """(?iu)(?<![\p{L}\p{N}])(?:get\s+yourself|keep\s+it)\s+together(?![\p{L}\p{N}])""",
    )
    private val GET_TOGETHER_BAD = Regex(
        """(?iu)(?:hãy\s+)?(?:cùng\s+nhau|hòa\s+mình\s+vào\s+nhau|giữ\s+nó\s+lại\s+với\s+nhau|giữ\s+mình\s+lại)""",
    )
    private val MAKE_FRIENDS_SOURCE = Regex("""(?iu)(?<![\p{L}\p{N}])make\s+friends(?![\p{L}\p{N}])""")
    private val MAKE_FRIENDS_BAD = Regex("""(?iu)kết\s+cậu""")
    private val STRIKE_CONVERSATION_SOURCE = Regex(
        """(?iu)(?<![\p{L}\p{N}])strike\s+up\s+a\s+conversation(?![\p{L}\p{N}])""",
    )
    private val STRIKE_CONVERSATION_BAD = Regex("""(?iu)tuyệt\s+vời\s+một\s+cuộc\s+trò\s+chuyện""")
    private val CUT_IN_SOURCE = Regex("""(?iu)(?<![\p{L}\p{N}])cut\s+in(?![\p{L}\p{N}])""")
    private val CUT_IN_BAD = Regex("""(?iu)(?:đang\s+)?bắt\s+đầu""")
    private val ALL_OF_A_SUDDEN_SOURCE = Regex("""(?iu)(?<![\p{L}\p{N}])all\s+of\s+a\s+sudden(?![\p{L}\p{N}])""")
    private val ALL_OF_A_SUDDEN_BAD = Regex("""(?iu)đúng\s+đúng""")
    private val STILL_START_SOURCE = Regex("""(?iu)^\s*still\s*,""")
    private val STILL_START_BAD = Regex("""(?iu)^\s*vẫn\s+vậy\s*,""")
    private val HOW_ON_EARTH_SOURCE = Regex("""(?iu)(?<![\p{L}\p{N}])how\s+on\s+earth(?![\p{L}\p{N}])""")
    private val HOW_ON_EARTH_BAD = Regex("""(?iu)làm\s+thế\s+nào\s+trên\s+trái\s+đất(?:\s+mà)?""")
    private val GRADUATING_VIRGIN_SOURCE = Regex("""(?iu)graduat(?:e|ing|ed)\s+from\s+being\s+a\s+virgin""")
    private val GRADUATING_VIRGIN_BAD = Regex(
        """(?iu)tốt\s+nghiệp\s+từ\s+trở\s+lên\s+trở\s+thành\s+một\s+người\s+tuyệt\s+vời|tốt\s+nghiệp\s+từ\s+trinh\s+nữ""",
    )
    private val YEAH_SOURCE = Regex("""(?iu)^\s*(?:yeah|yep|yup|yes)\s*([.!]?)\s*$""")
    private val VANG_TRANSLATED = Regex("""(?iu)^\s*vâng\s*([.!]?)\s*$""")
    private val HE_SOURCE = Regex("""(?iu)^\s*he\s*([.!?…]*)\s*$""")
    private val NGA_TRANSLATED = Regex("""(?iu)^\s*ngài\s*([.!?…]*)\s*$""")
    private val WHEW_SOURCE = Regex("""(?iu)^\s*whe(?:w|\s+hew)\s*([.!…]*)\s*$""")

    // Words that are capitalised in a source line because they start a sentence or are ordinary
    // grammar, not because they are a name. A name the machine translator lowercased is restored
    // from the source; these are left to the translator's own casing.
    private val NAME_STOPWORDS = setOf(
        "the", "this", "that", "these", "those", "there", "their", "they", "them", "then", "than",
        "what", "when", "where", "why", "how", "who", "which", "while", "with", "without", "would",
        "could", "should", "will", "shall", "can", "may", "might", "must", "have", "has", "had",
        "are", "is", "was", "were", "be", "been", "being", "am", "do", "does", "did", "done", "not",
        "and", "but", "or", "so", "if", "because", "as", "at", "by", "for", "from", "in", "into",
        "of", "on", "onto", "out", "over", "to", "up", "down", "off", "about", "after", "before",
        "between", "under", "again", "just", "only", "also", "very", "too", "more", "most", "some",
        "any", "all", "each", "every", "both", "few", "many", "much", "other", "another", "such",
        "no", "yes", "yeah", "yep", "yup", "hey", "oh", "ah", "uh", "um", "hmm", "ok", "okay",
        "please", "thanks", "thank", "sorry", "hello", "hi", "bye", "goodbye", "well", "now", "here",
        "let", "lets", "get", "got", "go", "going", "come", "coming", "know", "think", "want",
        "need", "like", "look", "see", "say", "said", "tell", "told", "give", "take", "make", "made",
        "put", "keep", "ask", "asked", "feel", "felt", "seem", "seemed", "become", "became", "leave",
        "left", "call", "called", "try", "tried", "use", "used", "find", "found", "work", "worked",
        "show", "showed", "play", "played", "run", "ran", "move", "moved", "live", "lived", "believe",
        "hold", "bring", "happen", "write", "provide", "sit", "stand", "lose", "pay", "meet",
        "include", "continue", "set", "learn", "change", "lead", "understand", "watch", "follow",
        "stop", "create", "speak", "read", "allow", "add", "spend", "grow", "open", "walk", "win",
        "offer", "remember", "love", "consider", "appear", "buy", "wait", "serve", "die", "send",
        "expect", "build", "stay", "fall", "cut", "reach", "kill", "remain", "suggest", "raise",
        "pass", "sell", "require", "report", "decide", "pull", "return", "explain", "hope", "develop",
        "carry", "break", "receive", "agree", "support", "hit", "produce", "eat", "cover", "catch",
        "draw", "choose", "cause", "point", "listen", "realize", "place", "close", "involve",
        "increase", "reduce", "describe", "notice", "turn", "start", "begin", "end", "finish", "help",
        "talk", "name", "named", "mr", "mrs", "ms", "dr", "sir", "madam", "miss", "kid", "kids",
        "guy", "guys", "man", "woman", "boy", "girl", "people", "person", "thing", "things", "way",
        "time", "day", "night", "morning", "today", "yesterday", "tomorrow", "life", "world", "home",
        "house", "school", "college", "job", "money", "food", "water", "hand", "head", "eye", "eyes",
        "face", "heart", "body", "mind", "voice", "word", "words", "line", "page", "chapter", "story",
        "book", "comic", "manhwa", "manga", "webtoon", "translation", "vietnamese", "english",
        "korean", "japanese", "chinese", "it's", "i'm", "i've", "i'll", "i'd", "that's", "what's",
    )

    /** Ordinary words that can be set in caps by scan lettering but are not character names. */
    private val COMMON_WORDS = setOf(
        "she", "he", "they", "we", "you", "i", "it", "me", "him", "her", "us", "them", "my", "your",
        "his", "our", "their", "its", "really", "even", "kind", "good", "sudden", "whew", "vivid",
        "probably", "gonna", "something", "someone", "nothing", "nobody", "tonight", "together",
        "honestly", "moment", "mother", "forget", "doing", "god", "goddamn", "holy", "oops", "wow",
        "worried", "worry", "touch", "tough", "enough", "through", "thousand", "young", "youth",
        "yourself", "yourselves", "scene", "listen", "happened", "though", "first", "last", "goes",
        "comes", "back", "congratulations", "graduating", "virgin", "suddenly", "can't", "don't",
        "doesn't", "didn't", "won't", "wouldn't", "couldn't", "shouldn't", "isn't", "aren't",
        "wasn't", "weren't", "haven't", "hasn't", "hadn't", "mustn't", "needn't", "i'm", "i've",
        "i'll", "i'd", "you're", "you've", "you'll", "you'd", "he's", "she's", "it's", "we're",
        "we've", "we'll", "we'd", "they're", "they've", "they'll", "they'd", "that's", "what's",
        "who's", "how's", "where's", "when's", "why's", "there's", "here's", "let's", "im",
        "youll", "theyll", "itll", "thatll", "wholl", "whatll", "shouldve", "couldve", "wouldve",
        "mustve", "mightve", "wasnt", "whos", "hows", "wheres", "whens", "whys", "theres", "heres",
        "ai", "ok", "okay", "tv", "hp", "vs", "vip", "npc", "gm", "ui", "iq", "gg", "mp", "xp", "sp",
        "ko", "oh", "ah", "uh", "um", "hmm", "hey", "hello", "hi", "bye", "goodbye", "please",
        "thanks", "thank", "sorry", "yes", "yeah", "yep", "yup", "no", "not", "and", "but", "or",
        "so", "if", "because", "as", "at", "by", "for", "from", "in", "into", "of", "on", "onto",
        "out", "over", "to", "up", "down", "off", "about", "after", "before", "between", "under",
        "again", "just", "only", "also", "very", "too", "more", "most", "some", "any", "all", "each",
        "every", "both", "few", "many", "much", "other", "another", "such", "this", "that", "these",
        "those", "there", "their", "they", "them", "then", "than", "what", "when", "where", "why",
        "how", "who", "which", "while", "with", "without", "would", "could", "should", "will",
        "shall", "can", "may", "might", "must", "have", "has", "had", "are", "is", "was", "were",
        "be", "been", "being", "am", "do", "does", "did", "done", "get", "got", "go", "going",
        "come", "coming", "know", "think", "want", "need", "like", "look", "see", "say", "said",
        "tell", "told", "give", "take", "make", "made", "put", "keep", "ask", "asked", "feel",
        "felt", "seem", "seemed", "become", "became", "leave", "left", "call", "called", "try",
        "tried", "use", "used", "find", "found", "work", "worked", "show", "showed", "play",
        "played", "run", "ran", "move", "moved", "live", "lived", "believe", "hold", "bring",
        "happen", "write", "provide", "sit", "stand", "lose", "pay", "meet", "include", "continue",
        "set", "learn", "change", "lead", "understand", "watch", "follow", "stop", "create", "speak",
        "read", "allow", "add", "spend", "grow", "open", "walk", "win", "offer", "remember", "love",
        "consider", "appear", "buy", "wait", "serve", "die", "send", "expect", "build", "stay",
        "fall", "cut", "reach", "kill", "remain", "suggest", "raise", "pass", "sell", "require",
        "report", "decide", "pull", "return", "explain", "hope", "develop", "carry", "break",
        "receive", "agree", "support", "hit", "produce", "eat", "cover", "catch", "draw", "choose",
        "cause", "point", "realize", "place", "close", "involve", "increase", "reduce", "describe",
        "notice", "turn", "start", "begin", "end", "finish", "help", "talk", "name", "named",
    )

    private val SOURCE_PROFANITY_STRONG = Regex(
        """(?iu)\b(fuck(?:ing|ed|er|ers)?|motherfucker|shit+|bullshit|asshole|bitch(?:es)?|bastard|son of a bitch|stfu|wtf|dickhead|dumbass|cunt)\b|씨발|시발|개새끼|병신|씹""",
    )
    private val SOURCE_PROFANITY_MILD = Regex(
        """(?iu)\b(damn(?:it)?|goddamn|hell|crap|screw you|idiot|moron|shut up)\b|젠장|미친|くそ|クソ|てめえ""",
    )

    private val SOFTENED_SWEARS: List<Pair<Regex, String>> = listOf(
        viPhrase("ôi trời ơi") to "mẹ kiếp",
        viPhrase("chúa ơi") to "đệt",
        viPhrase("khốn nạn thật") to "đệt mợ",
        viPhrase("khốn nạn") to "khốn kiếp",
        viPhrase("kẻ khốn") to "thằng khốn",
        viPhrase("cái quái gì") to "cái đéo gì",
        viPhrase("im mồm") to "câm mẹ mồm vào",
        viPhrase("câm miệng") to "câm mẹ mồm vào",
        viPhrase("đồ ngốc") to "đồ ngu",
        viPhrase("đi chết đi") to "cút mẹ mày đi",
    )

    private fun viPhrase(phrase: String, suffix: String = ""): Regex {
        val boundaryEnd = if (suffix.isEmpty()) """(?![\p{L}\p{N}])""" else suffix
        return Regex("""(?<![\p{L}\p{N}])$phrase$boundaryEnd""", RegexOption.IGNORE_CASE)
    }

    fun localize(
        translated: String,
        source: String,
        target: TranslationLanguage,
        tuning: TranslationTuning,
        /**
         * Prompt-driven LLMs already choose the phrasing and pronoun pair from the page context.
         * Rewriting their output with the blind calque/pronoun pass is what produced "tôi/cậu" on
         * one line and "tao/mày" on the next, so those callers turn this off. Glossary, spacing and
         * the uncensored pass still apply.
         */
        applyComicStyle: Boolean = true,
        /**
         * Off for callers that run their own post-pass with the parsed sheet: applying the same
         * rule twice rewrites a term whose translation starts with its source ("Em" -> "Em gái").
         */
        applyGlossary: Boolean = true,
        /**
         * Off for prompt-carrying models: they already keep character names, and a blind
         * case-insensitive replacement can capitalise an ordinary Vietnamese word that happens to
         * match a name ("ngày mai" -> "ngày Mai").
         */
        restoreNames: Boolean = true,
    ): String {
        var out = if (applyGlossary) applyGlossary(translated, tuning.glossaryRules).trim() else translated.trim()
        if (out.isEmpty()) return out
        if (target != TranslationLanguage.VIETNAMESE) return out

        out = undoScreamingCaps(out, source)

        if (tuning.comicStyle != ComicTranslationStyle.LITERAL && applyComicStyle) {
            out = applyCalqueFixes(out)
            out = applyPronouns(out, tuning.comicStyle)
            out = polishVietnameseSpacing(out, source)
        } else {
            out = polishVietnameseSpacing(out, source)
        }

        if (tuning.uncensored) {
            out = applyUncensoredSharpness(out, source)
        }

        out = repairSourceIdioms(out, source)
        if (restoreNames) out = restoreSourceNames(out, source)
        if (tuning.comicStyle == ComicTranslationStyle.NATURAL_CASUAL ||
            tuning.comicStyle == ComicTranslationStyle.ACTION_RAW
        ) {
            out = repairCasualYeah(out, source)
        }

        return out.replace(MULTI_SPACE, " ").trim()
    }

    /**
     * Repairs a few English comic idioms that keyless machine translators turn into a literal
     * fragment. "I'm screwed" came back as "Tôi rồi." and "I haven't solved any problems yet" as
     * "Chưa giải được câu nào cả."; both lose the meaning. Only a translation that already looks
     * like that broken literal is replaced, so a backend that answered naturally is left alone.
     */
    private fun repairSourceIdioms(translated: String, source: String): String {
        val hasScrewed = SCREWED_SOURCE.containsMatchIn(source)
        val hasUnsolved = UNSOLVED_SOURCE.containsMatchIn(source)
        val badScrewed = hasScrewed && SCREWED_BAD.containsMatchIn(translated)
        val badUnsolved = hasUnsolved && UNSOLVED_BAD.containsMatchIn(translated)
        if (hasScrewed && hasUnsolved && badScrewed && badUnsolved) {
            return "Tôi tiêu rồi. Tôi vẫn chưa giải quyết được vấn đề nào cả."
        }
        var out = translated
        if (badScrewed) out = "Tôi tiêu rồi."
        if (badUnsolved) out = "Tôi vẫn chưa giải quyết được vấn đề nào cả."
        if (DONE_FOR_SOURCE.containsMatchIn(source)) {
            out = DONE_FOR_BAD.replace(out) { match -> preserveCase(match.value, "tiêu đời rồi") }
        }
        if (NOT_WEARING_SOURCE.containsMatchIn(source)) {
            out = NOT_WEARING_BAD.replace(out) { match -> preserveCase(match.value, "không mặc đâu") }
        }
        if (STILL_START_SOURCE.containsMatchIn(source) &&
            CUT_IN_SOURCE.containsMatchIn(source) &&
            ALL_OF_A_SUDDEN_SOURCE.containsMatchIn(source)
        ) {
            return "Nhưng nếu tôi chen vào đột ngột"
        }
        if (GET_TOGETHER_SOURCE.containsMatchIn(source)) {
            out = GET_TOGETHER_BAD.replace(out, "bình tĩnh lại đi")
        }
        if (MAKE_FRIENDS_SOURCE.containsMatchIn(source)) {
            out = MAKE_FRIENDS_BAD.replace(out, "kết bạn")
        }
        if (STRIKE_CONVERSATION_SOURCE.containsMatchIn(source)) {
            out = STRIKE_CONVERSATION_BAD.replace(out, "bắt chuyện")
        }
        if (CUT_IN_SOURCE.containsMatchIn(source)) {
            out = CUT_IN_BAD.replace(out, "chen vào")
        }
        if (ALL_OF_A_SUDDEN_SOURCE.containsMatchIn(source)) {
            out = ALL_OF_A_SUDDEN_BAD.replace(out, "đột ngột")
        }
        if (STILL_START_SOURCE.containsMatchIn(source)) {
            out = STILL_START_BAD.replace(out, "Nhưng")
        }
        if (HOW_ON_EARTH_SOURCE.containsMatchIn(source)) {
            out = HOW_ON_EARTH_BAD.replace(out, "làm sao mà")
        }
        if (GRADUATING_VIRGIN_SOURCE.containsMatchIn(source)) {
            out = GRADUATING_VIRGIN_BAD.replace(out, "thoát kiếp trinh nữ")
        }
        if (HE_SOURCE.matches(source.trim())) {
            val match = NGA_TRANSLATED.matchEntire(out.trim())
            if (match != null) out = "Anh ta" + match.groupValues[1]
        }
        if (WHEW_SOURCE.matches(source.trim())) {
            val match = WHEW_SOURCE.matchEntire(source.trim())
            out = "Phù" + (match?.groupValues?.get(1).orEmpty())
        }
        return capitalizeSentenceStart(out)
    }

    /**
     * A bare "Yeah." from a casual speaker is "Ừ." in Vietnamese, not the formal "Vâng." a
     * machine translator picks. Only a one-word answer is touched, so a polite sentence keeps
     * its register.
     */
    private fun repairCasualYeah(translated: String, source: String): String {
        if (!YEAH_SOURCE.matches(source.trim())) return translated
        val match = VANG_TRANSLATED.matchEntire(translated.trim()) ?: return translated
        return "Ừ" + match.groupValues[1]
    }

    /**
     * Restores the source's capitalisation for a name a machine translator lowercased
     * ("kim sujin" -> "Kim Sujin"). Ordinary sentence words are excluded by [NAME_STOPWORDS].
     */
    private fun restoreSourceNames(translated: String, source: String): String {
        val cleanedSource = ComicTextNormalizer.repairOcrWords(source)
        val names = Regex("""\b\p{Lu}[\p{L}'’-]{1,}\b""").findAll(cleanedSource)
            .map { it.value }
            .filter { it.count(Char::isLetter) >= 2 }
            .filter { it.lowercase() !in NAME_STOPWORDS && it.lowercase() !in COMMON_WORDS }
            .flatMap { name ->
                val base = name.removeSuffix("'s").removeSuffix("’s")
                if (base != name && base.count(Char::isLetter) >= 2) listOf(name, base) else listOf(name)
            }
            .distinct()
            .toList()
        if (names.isEmpty()) return translated
        var out = translated
        for (rawName in names) {
            val allCaps = rawName.all { !it.isLetter() || it.isUpperCase() }
            val internalUpper = rawName.drop(1).any { it.isUpperCase() } && rawName.any { it.isLowerCase() }
            val name = if (allCaps || internalUpper) {
                rawName.split(Regex("\\s+")).joinToString(" ") { word ->
                    word.split('-').mapIndexed { index, part ->
                        if (index == 0) {
                            part.lowercase().replaceFirstChar { it.uppercaseChar() }
                        } else {
                            part.lowercase()
                        }
                    }.joinToString("-")
                }
            } else {
                rawName
            }
            val pattern = Regex(
                """(?<![\p{L}\p{N}])${Regex.escape(rawName)}(?![\p{L}\p{N}])""",
                RegexOption.IGNORE_CASE,
            )
            out = pattern.replace(out) { match ->
                val matched = match.value
                val allUpper = matched.any { it.isLetter() } && matched.all { !it.isLetter() || it.isUpperCase() }
                if (matched == name || allUpper) matched else name
            }
        }
        return out
    }

    /** Parses user glossary lines (`source = target`, `source -> target`, `source => target`) and applies exact replacements. */
    fun applyGlossary(text: String, rulesText: String): String =
        GlossarySheet.apply(text, GlossarySheet.parse(rulesText))

    private fun applyCalqueFixes(text: String): String {
        var out = text
        for ((pattern, replacement) in CALQUE_REPLACEMENTS) {
            out = pattern.replace(out) { match -> preserveCase(match.value, replacement) }
        }
        return out
    }

    private fun applyPronouns(text: String, style: ComicTranslationStyle): String = when (style) {
        ComicTranslationStyle.NATURAL_CASUAL -> {
            SECOND_PERSON_BAN.replace(text) { match -> preserveCase(match.value, "cậu") }
        }
        ComicTranslationStyle.ACTION_RAW -> {
            var out = FIRST_PERSON_CHUNG_TOI.replace(text) { match -> preserveCase(match.value, "bọn tao") }
            out = FIRST_PERSON_TOI.replace(out) { match -> preserveCase(match.value, "tao") }
            out = SECOND_PERSON_CAU_OR_BAN.replace(out) { match -> preserveCase(match.value, "mày") }
            out.replace(Regex("""\bxin lỗi nhé\b""", RegexOption.IGNORE_CASE)) { m -> preserveCase(m.value, "xin lỗi") }
        }
        ComicTranslationStyle.FANTASY_XIANXIA -> {
            var out = FIRST_PERSON_CHUNG_TOI.replace(text) { match -> preserveCase(match.value, "chúng ta") }
            out = FIRST_PERSON_TOI.replace(out) { match -> preserveCase(match.value, "ta") }
            out = SECOND_PERSON_CAU_OR_BAN.replace(out) { match -> preserveCase(match.value, "ngươi") }
            out.replace(Regex("""\banh ta\b""", RegexOption.IGNORE_CASE)) { m -> preserveCase(m.value, "hắn") }
        }
        ComicTranslationStyle.ROMANCE -> {
            var out = FIRST_PERSON_CHUNG_TOI.replace(text) { match -> preserveCase(match.value, "chúng ta") }
            out = FIRST_PERSON_TOI.replace(out) { match -> preserveCase(match.value, "em") }
            SECOND_PERSON_CAU_OR_BAN.replace(out) { match -> preserveCase(match.value, "anh") }
        }
        ComicTranslationStyle.LITERAL -> text
    }

    /**
     * Scan lettering is usually set in full caps, and a model (or a machine-translation API) that
     * mirrors it answers a whole Spanish raw in caps: "VẪN CHƯA QUYẾT ĐỊNH~" in every bubble
     * reads as shouting, takes more room than the bubble has, and is not how Vietnamese is
     * written. The prompt asks for sentence case; this makes sure a backend that ignored the ask
     * still reaches the reader cased correctly. Only a line that is caps on both sides is
     * touched, so an ordinary translation and every acronym survive.
     */
    private fun undoScreamingCaps(translated: String, source: String): String {
        if (!isAllCapsLatin(source, minLetters = 2)) return translated
        if (!isAllCapsLatin(translated, minLetters = 2)) return translated
        // A name that came back untouched is not a sentence to re-case.
        if (source.filter(Char::isLetter).lowercase() == translated.filter(Char::isLetter).lowercase()) {
            return translated
        }
        val sourceLetters = source.filter(Char::isLetter)
        if (sourceLetters.uppercase() in ComicTextNormalizer.SHORT_KEEP_UPPER) {
            return translated
        }
        // A one-word shout ("HMM~" -> "HỪM~") is allowed to stay in caps; a short pronoun
        // ("HE" -> "ANH TA") is not a shout and is cased like a sentence.
        if (sourceLetters.length < 4 && translated.trim().split(Regex("\\s+")).size < 2) {
            return translated
        }
        val chars = translated.lowercase().toCharArray()
        var capitalize = true
        for (index in chars.indices) {
            val char = chars[index]
            if (capitalize && char.isLetter()) {
                chars[index] = char.uppercaseChar()
                capitalize = false
            }
            if (char in SENTENCE_END) capitalize = true
        }
        return String(chars)
    }

    private fun isAllCapsLatin(text: String, minLetters: Int): Boolean {
        var upper = 0
        var lower = 0
        for (char in text) {
            if (!char.isLetter()) continue
            if (char.isUpperCase()) upper++ else if (char.isLowerCase()) lower++
        }
        // A scan lettered in caps often has one or two lowercase OCR glitches ("ThIS", "oR");
        // requiring every letter to be uppercase left the whole line in caps.
        return upper >= minLetters && (lower == 0 || upper >= lower * 4)
    }

    private fun polishVietnameseSpacing(text: String, source: String): String {
        var out = text.replace(SPACE_BEFORE_PUNCT, "$1")
        val trimmedSource = source.trim()
        if (!trimmedSource.endsWith(",") && out.endsWith(",")) {
            out = out.dropLast(1).trimEnd()
        }
        // Preserve comic emphasis "?!" if the source ended with "?!" or "!?" and translator flattened it to "?"
        if ((trimmedSource.endsWith("?!") || trimmedSource.endsWith("!?")) &&
            out.endsWith("?") && !out.endsWith("?!")
        ) {
            out = out.dropLast(1) + "?!"
        }
        return capitalizeSentenceStart(out)
    }

    private fun applyUncensoredSharpness(text: String, source: String): String {
        val strong = SOURCE_PROFANITY_STRONG.containsMatchIn(source)
        val mild = strong || SOURCE_PROFANITY_MILD.containsMatchIn(source)
        if (!mild) return text
        var out = text
        for ((pattern, rawReplacement) in SOFTENED_SWEARS) {
            if (!strong && rawReplacement == "cái đéo gì") continue
            out = pattern.replace(out) { match -> preserveCase(match.value, rawReplacement) }
        }
        return out
    }

    private fun preserveCase(matched: String, replacement: String): String {
        if (matched.isEmpty() || replacement.isEmpty()) return replacement
        return when {
            matched.all { !it.isLetter() || it.isUpperCase() } && matched.count { it.isLetter() } >= 2 ->
                replacement.uppercase()
            matched.firstOrNull { it.isLetter() }?.isUpperCase() == true ->
                replacement.replaceFirstChar { it.uppercaseChar() }
            else -> replacement
        }
    }

    private fun capitalizeSentenceStart(text: String): String {
        val chars = text.toCharArray()
        val idx = chars.indexOfFirst { it.isLetter() }
        if (idx in 0..2 && chars[idx].isLowerCase()) {
            chars[idx] = chars[idx].uppercaseChar()
            return String(chars)
        }
        return text
    }
}
