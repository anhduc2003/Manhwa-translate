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

    private fun hangul(term: String, meaning: String, suggestion: String): Rule =
        Rule(term, SourceScript.KOREAN, meaning, suggestion, Regex(Regex.escape(term)))

    private fun japanese(term: String, meaning: String, suggestion: String): Rule =
        Rule(
            term = term,
            script = SourceScript.JAPANESE,
            meaning = meaning,
            suggestion = suggestion,
            pattern = Regex(Regex.escape(term)),
        )

    private fun chinese(term: String, meaning: String, suggestion: String): Rule =
        Rule(term, SourceScript.CHINESE, meaning, suggestion, Regex(Regex.escape(term)))

    private fun latin(term: String, meaning: String, suggestion: String): Rule =
        Rule(
            term = term,
            script = SourceScript.LATIN,
            meaning = meaning,
            suggestion = suggestion,
            pattern = Regex("""(?i)\b${Regex.escape(term)}\b"""),
        )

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
        // 씨 is also the first syllable of 씨발; the honorific never continues into a swear.
        Rule(
            term = "씨",
            script = SourceScript.KOREAN,
            meaning = "hậu tố lịch sự ngang hàng",
            suggestion = "tôi–cậu/anh/chị",
            pattern = Regex("""씨(?![발빠팔빨])"""),
        ),
        hangul("님", "hậu tố kính trọng", "tôi–ngài/anh/chị"),

        // Japanese address terms.
        japanese("さん", "hậu tố lịch sự ngang hàng", "tôi–cậu/anh/chị"),
        japanese("くん", "hậu tố gọi nam trẻ hơn hoặc ngang", "tôi–cậu/em"),
        japanese("ちゃん", "hậu tố thân mật, thường nữ hoặc trẻ", "tôi–em/cậu"),
        japanese("さま", "hậu tố kính trọng", "tôi–ngài/tiểu thư"),
        japanese("先輩", "tiền bối", "tôi–anh/chị (tiền bối)"),
        japanese("先生", "thầy/cô giáo, bác sĩ", "em–thầy/cô"),
        japanese("お前", "gọi người khác trịch thượng, thô", "tao–mày"),
        japanese("君", "gọi người ngang hoặc dưới, hơi trên cơ", "tôi–cậu/em"),
        japanese("あんた", "thân nhưng suồng sã", "tôi–cậu (hoặc tao–mày)"),
        japanese("貴様", "xúc phạm nặng", "tao–mày"),
        japanese("俺", "đại từ nam, tự nhiên", "tôi/tao"),
        japanese("僕", "đại từ nam, mềm", "tôi/mình"),
        japanese("私", "đại từ trung tính, lịch sự", "tôi/em"),
        japanese("あたし", "đại từ nữ, thân", "tôi/mình"),
        japanese("わし", "đại từ người già", "ta/lão"),
        japanese("あなた", "gọi vợ/chồng hoặc trung tính", "em–anh (vợ chồng) hoặc tôi–anh/chị"),

        // Chinese address terms.
        chinese("您", "kính ngữ, người bề trên hoặc xa lạ", "tôi–ngài/ông/anh"),
        chinese("你", "trung tính", "tôi–cậu (hoặc tao–mày khi thô lỗ)"),
        chinese("老夫", "tự xưng của người già, cổ trang", "lão phu–ngươi"),
        chinese("在下", "tự xưng khiêm nhường, cổ trang", "tại hạ–các hạ"),
        chinese("本座", "tự xưng bề trên, cổ trang", "bổn tọa–ngươi"),
        chinese("师兄", "sư huynh", "sư muội/đệ–sư huynh"),
        chinese("师姐", "sư tỷ", "sư đệ/muội–sư tỷ"),
        chinese("师父", "sư phụ", "đồ nhi–sư phụ"),
        chinese("大人", "quan lớn, bề trên", "tiểu nhân–đại nhân"),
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
