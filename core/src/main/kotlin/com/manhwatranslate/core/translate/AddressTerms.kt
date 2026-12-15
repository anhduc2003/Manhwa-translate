package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.SourceScript

/**
 * A way of addressing someone that the source language marks explicitly.
 *
 * Korean, Japanese and Chinese encode the relationship in the address term itself — 오빠 is a
 * woman's older brother or boyfriend, 先輩 is a senior, 您 is formal — and English/Vietnamese
 * machine translation throws that away, which is how a couple ends up as "tôi/cậu" in one bubble
 * and "tao/mày" in the next. The analyzer hands the model the term it can actually see, the
 * relationship it implies, and the Vietnamese pair that matches, so the pronoun is chosen from
 * evidence instead of a default.
 */
data class AddressSignal(
    /** The term as it appears in the source, e.g. `오빠`, `さん`, `师兄`. */
    val term: String,
    /** What the term says about the two speakers. */
    val meaning: String,
    /** The Vietnamese pair that fits: `em–anh`, `tôi–cậu`, `ta–ngươi`. */
    val suggestion: String,
    val script: SourceScript,
    /** How many times the term appears in the text that produced this signal. */
    val hits: Int = 1,
) {
    /** One line as the prompt shows it. */
    fun note(): String = "\"$term\": $meaning → gợi ý $suggestion"
}

/**
 * Detects the address terms (호칭 / 敬称 / 称呼) in a page of dialogue and maps them to the
 * Vietnamese pronoun pair they imply.
 *
 * The signals are hints, not rules: the prompt still asks the model to weigh the scene. What they
 * fix is the blank-slate guess — a page whose only evidence is "오빠" no longer gets a random
 * "tôi–cậu".
 */
object AddressTerms {

    private class Rule(
        val term: String,
        val script: SourceScript,
        val meaning: String,
        val suggestion: String,
        val pattern: Regex,
    )

    /**
     * A Korean noun or title, followed by a particle or a boundary. Without the trailing check
     * "형편없어" would read as an older brother and "왕따" as a king: both are ordinary words whose
     * first syllable happens to be a title.
     */
    private fun hangul(term: String, meaning: String, suggestion: String): Rule =
        Rule(
            term = term,
            script = SourceScript.KOREAN,
            meaning = meaning,
            suggestion = suggestion,
            pattern = Regex("(?<![가-힣])${Regex.escape(term)}(?=$|[$KOREAN_BOUNDARY_AFTER]|$KOREAN_PARTICLE)"),
        )

    /** A Korean honorific suffix: it follows a name, never a one-syllable ordinary noun (날씨). */
    private fun hangulSuffix(term: String, meaning: String, suggestion: String): Rule =
        Rule(
            term = term,
            script = SourceScript.KOREAN,
            meaning = meaning,
            suggestion = suggestion,
            pattern = Regex("(?:(?<=[가-힣]{2})|(?<![\\p{L}]))${Regex.escape(term)}(?=$|[$KOREAN_BOUNDARY_AFTER]|$KOREAN_PARTICLE)"),
        )

    /**
     * A Japanese suffix honorific. It follows a name written in kanji or katakana, so "たくさん"
     * (a lot) and "ちゃんと" (properly) are not read as さん and ちゃん.
     */
    private fun japanese(term: String, meaning: String, suggestion: String): Rule =
        Rule(
            term = term,
            script = SourceScript.JAPANESE,
            meaning = meaning,
            suggestion = suggestion,
            pattern = Regex("(?<=[\\p{IsHan}\\p{IsKatakana}A-Za-zー])${Regex.escape(term)}(?=$|[$JAPANESE_BOUNDARY_AFTER]|$JAPANESE_PARTICLE)"),
        )

    /** A Japanese word or pronoun on its own, with a particle or a boundary after it (私立 is not 私). */
    private fun japaneseWord(term: String, meaning: String, suggestion: String): Rule =
        Rule(
            term = term,
            script = SourceScript.JAPANESE,
            meaning = meaning,
            suggestion = suggestion,
            pattern = Regex("(?<![\\p{IsHiragana}])${Regex.escape(term)}(?=$|[$JAPANESE_BOUNDARY_AFTER]|$JAPANESE_PARTICLE)"),
        )

    /** A Chinese address term. Chinese marks it with its own character, so no particle guard. */
    private fun chinese(term: String, meaning: String, suggestion: String, guard: String = ""): Rule =
        Rule(
            term = term,
            script = SourceScript.CHINESE,
            meaning = meaning,
            suggestion = suggestion,
            pattern = Regex("$guard${Regex.escape(term)}"),
        )

    private fun latin(term: String, meaning: String, suggestion: String): Rule =
        Rule(
            term = term,
            script = SourceScript.LATIN,
            meaning = meaning,
            suggestion = suggestion,
            pattern = Regex("""(?i)\b${Regex.escape(term)}\b"""),
        )

    /** What may follow a Korean title without making it part of another word. */
    private const val KOREAN_BOUNDARY_AFTER = "\\s,.!?~…\"'”’)\\]、。"
    private const val KOREAN_PARTICLE =
        "(?:이|가|는|은|를|을|의|에|도|만|아|야|랑|와|과|께|한테|부터|까지|처럼|보다|로|서|들|네|한|할)"

    /** Japanese sentence boundaries and the particles a name or pronoun can take. */
    private const val JAPANESE_BOUNDARY_AFTER = "\\s,.!?、。…「」『』:;~"
    private const val JAPANESE_PARTICLE =
        "(?:は|が|を|に|の|へ|で|と|も|や|か|ね|よ|ぞ|ぜ|さ|だ|です|ます|から|まで|より|って|たち|達|ら|だち)"

    private val RULES: List<Rule> = listOf(
        // Korean address terms.
        hangul("오빠", "nữ gọi nam lớn tuổi hơn, thân hoặc người yêu", "em–anh"),
        hangul("형", "nam gọi nam lớn tuổi hơn, thân", "em–anh (hoặc tôi–anh)"),
        hangul("누나", "nam gọi nữ lớn tuổi hơn, thân", "em–chị"),
        hangul("언니", "nữ gọi nữ lớn tuổi hơn, thân", "em–chị"),
        hangul("동생", "gọi người nhỏ tuổi hơn", "anh/chị–em"),
        hangul("선배", "tiền bối, ngang hoặc trên một bậc", "tôi–anh/chị (tiền bối)"),
        hangul("후배", "hậu bối, dưới một bậc", "tôi–cậu/em (hậu bối)"),
        hangul("아저씨", "người đàn ông trung niên, xa lạ hoặc quen", "cháu/tôi–chú"),
        hangul("아주머니", "người phụ nữ trung niên", "cháu/tôi–cô"),
        hangul("할아버지", "ông", "cháu–ông"),
        hangul("할머니", "bà", "cháu–bà"),
        hangul("어머니", "mẹ", "con–mẹ"),
        hangul("아버지", "bố", "con–bố"),
        hangul("왕", "vua, quân vương", "thần–bệ hạ"),
        hangul("전하", "điện hạ", "thần–điện hạ"),
        hangul("당신", "trang trọng hoặc gay gắt", "tôi–ông/anh (hoặc mày khi cãi vã)"),
        hangul("우리", "chúng ta, tập thể", "chúng ta/chúng tôi"),
        hangulSuffix("씨", "hậu tố lịch sự ngang hàng", "tôi–cậu/anh/chị"),
        hangulSuffix("님", "hậu tố kính trọng", "tôi–ngài/anh/chị"),

        // Japanese address terms.
        japanese("さん", "hậu tố lịch sự ngang hàng", "tôi–cậu/anh/chị"),
        japanese("くん", "hậu tố gọi nam trẻ hơn hoặc ngang", "tôi–cậu/em"),
        japanese("ちゃん", "hậu tố thân mật, thường nữ hoặc trẻ", "tôi–em/cậu"),
        japanese("さま", "hậu tố kính trọng", "tôi–ngài/tiểu thư"),
        japaneseWord("先輩", "tiền bối", "tôi–anh/chị (tiền bối)"),
        japaneseWord("先生", "thầy/cô giáo, bác sĩ", "em–thầy/cô"),
        japaneseWord("お前", "gọi người khác trịch thượng, thô", "tao–mày"),
        japaneseWord("君", "gọi người ngang hoặc dưới, hơi trên cơ", "tôi–cậu/em"),
        japaneseWord("あんた", "thân nhưng suồng sã", "tôi–cậu (hoặc tao–mày)"),
        japaneseWord("貴様", "xúc phạm nặng", "tao–mày"),
        japaneseWord("俺", "đại từ nam, tự nhiên", "tôi/tao"),
        japaneseWord("僕", "đại từ nam, mềm", "tôi/mình"),
        japaneseWord("私", "đại từ trung tính, lịch sự", "tôi/em"),
        japaneseWord("あたし", "đại từ nữ, thân", "tôi/mình"),
        japaneseWord("わし", "đại từ người già", "ta/lão"),
        japaneseWord("あなた", "gọi vợ/chồng hoặc trung tính", "em–anh (vợ chồng) hoặc tôi–anh/chị"),

        // Chinese address terms.
        chinese("您", "kính ngữ, người bề trên hoặc xa lạ", "tôi–ngài/ông/anh"),
        chinese("你", "trung tính", "tôi–cậu (hoặc tao–mày khi thô lỗ)"),
        chinese("老夫", "tự xưng của người già, cổ trang", "lão phu–ngươi"),
        chinese("在下", "tự xưng khiêm nhường, cổ trang", "tại hạ–các hạ"),
        chinese("本座", "tự xưng bề trên, cổ trang", "bổn tọa–ngươi"),
        chinese("师兄", "sư huynh", "sư muội/đệ–sư huynh"),
        chinese("师姐", "sư tỷ", "sư đệ/muội–sư tỷ"),
        chinese("师父", "sư phụ", "đồ nhi–sư phụ"),
        chinese("大人", "quan lớn, bề trên", "tiểu nhân–đại nhân", guard = "(?<![成年])"),
        chinese("陛下", "bệ hạ", "thần–bệ hạ"),
        chinese("公子", "công tử", "tại hạ–công tử"),
        chinese("姑娘", "cô nương", "tại hạ–cô nương"),
        chinese("哥哥", "anh trai, hoặc gọi thân", "em–anh"),
        chinese("姐姐", "chị gái, hoặc gọi thân", "em–chị"),

        // Latin scripts: honorifics and register words an LLM still benefits from seeing named.
        latin("sir", "lịch sự với nam", "tôi–ngài/ông"),
        latin("madam", "lịch sự với nữ", "tôi–bà/cô"),
        latin("mr", "lịch sự với nam", "tôi–ông"),
        latin("mrs", "lịch sự với nữ đã kết hôn", "tôi–bà"),
        latin("boss", "cấp trên, hoặc xã hội đen", "tôi–sếp/đại ca"),
        latin("bro", "anh em thân", "tôi–cậu (hoặc tao–mày)"),
        latin("dude", "bạn thân, suồng sã", "tao–mày"),
    )

    /**
     * The address terms present in [lines], strongest first. [script] narrows the search when the
     * page's language is already known; [SourceScript.AUTO] scans every script.
     */
    fun signals(lines: List<String>, script: SourceScript = SourceScript.AUTO, limit: Int = 6): List<AddressSignal> {
        if (lines.isEmpty() || limit <= 0) return emptyList()
        val text = lines.joinToString("\n")
        if (text.isBlank()) return emptyList()
        val found = ArrayList<AddressSignal>(limit)
        for (rule in RULES) {
            if (!script.isAuto && rule.script != script) continue
            val hits = rule.pattern.findAll(text).count()
            if (hits == 0) continue
            found += AddressSignal(
                term = rule.term,
                meaning = rule.meaning,
                suggestion = rule.suggestion,
                script = rule.script,
                hits = hits,
            )
        }
        return found.sortedByDescending { it.hits }.take(limit)
    }
}
