package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.ComicTranslationStyle
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationTuning
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * A Spanish raw is lettered in all caps; the Vietnamese that reaches the bubble must not be.
 */
class ComicStyleLocalizerTest {

    private fun localize(source: String, translated: String): String = ComicStyleLocalizer.localize(
        translated = translated,
        source = source,
        target = TranslationLanguage.VIETNAMESE,
        tuning = TranslationTuning(comicStyle = ComicTranslationStyle.NATURAL_CASUAL),
        applyComicStyle = false,
    )

    @Test
    fun `a model that mirrors the all-caps source is cased back to Vietnamese`() {
        assertEquals(
            "Vẫn chưa quyết định đâu~",
            localize("AÚN NO ESTÁ DECIDIDO~", "VẪN CHƯA QUYẾT ĐỊNH ĐÂU~"),
        )
        assertEquals(
            "Cô ấy là ngôi sao đang lên. Thật sao?",
            localize(
                "ERA LA ESTRELLA EN ASCENSO. ¿DE VERDAD?",
                "CÔ ẤY LÀ NGÔI SAO ĐANG LÊN. THẬT SAO?",
            ),
        )
    }

    @Test
    fun `a normally cased translation is left alone`() {
        assertEquals(
            "Vẫn chưa quyết định đâu~",
            localize("AÚN NO ESTÁ DECIDIDO~", "Vẫn chưa quyết định đâu~"),
        )
    }

    @Test
    fun `a name that came back untouched keeps its capitals`() {
        assertEquals("HAN NA-YOUNG.", localize("HAN NA-YOUNG.", "HAN NA-YOUNG."))
    }

    @Test
    fun `short shouts and acronyms keep their capitals`() {
        assertEquals("HỪM~", localize("HMM~", "HỪM~"))
        assertEquals("OK!", localize("OK!", "OK!"))
    }

    @Test
    fun `a mixed-case source keeps the backend's casing`() {
        assertEquals(
            "ĐÂY LÀ HAN NA-YOUNG.",
            localize("Este es Han Na-young.", "ĐÂY LÀ HAN NA-YOUNG."),
        )
    }

    @Test
    fun `short all-caps lines are cased back to Vietnamese`() {
        assertEquals("Cái này", localize("THIS", "CÁI NÀY"))
        assertEquals("Con chó điên này", localize("ThIS CRAZY BITCH", "CON CHÓ ĐIÊN NÀY"))
    }

    @Test
    fun `a mixed-case OCR glitch still counts as all caps`() {
        assertEquals(
            "Đây không phải là về cuộc sống gollege hay bất cứ điều gì như vậy nữa",
            localize(
                "ThIS IS Not About GOLLEGE LIFE oR AnYTHING LIKE THAT ANYMORE",
                "ĐÂY KHÔNG PHẢI LÀ VỀ CUỘC SỐNG GOLLEGE HAY BẤT CỨ ĐIỀU GÌ NHƯ VẬY NỮA",
            ),
        )
    }

    @Test
    fun `a literal done-for is repaired`() {
        assertEquals(
            "Nếu bạn xuất hiện với chiếc áo sơ mi ca rô ngu ngốc đó, bạn tiêu đời rồi.",
            localize(
                "If you show up wearing that stupid checkered shirt, you're done for.",
                "Nếu bạn xuất hiện với chiếc áo sơ mi ca rô ngu ngốc đó, bạn đã xong việc.",
            ),
        )
    }

    @Test
    fun `a literal not-wearing-it is repaired`() {
        assertEquals(
            "Tôi không mặc đâu...",
            localize("I'm not wearing it...", "Tôi không mặc nó..."),
        )
    }

    @Test
    fun `a casual yeah becomes u instead of the formal vang`() {
        assertEquals("Ừ.", localize("Yeah.", "Vâng."))
        assertEquals(
            "Vâng.",
            ComicStyleLocalizer.localize(
                translated = "Vâng.",
                source = "Yeah.",
                target = TranslationLanguage.VIETNAMESE,
                tuning = TranslationTuning(comicStyle = ComicTranslationStyle.LITERAL),
                applyComicStyle = false,
            ),
        )
    }

    @Test
    fun `a name the translator lowercased is restored from the source`() {
        assertEquals(
            "Kim Sujin bạn có thích nó hôm qua không?",
            localize("Kim Sujin Did you like it yesterday?", "kim sujin bạn có thích nó hôm qua không?"),
        )
        assertEquals(
            "Ub, tôi là Kim Sujin, cô ấy là vậy.",
            localize("Ub I'M KIM SUJIN, SHE'S.", "Ub, tôi là kim sujin, cô ấy là vậy."),
        )
    }

    @Test
    fun `an OCR misread is not restored as a name`() {
        assertEquals(
            "Đây không phải là về cuộc sống gollege hay bất cứ điều gì như vậy nữa",
            localize(
                "ThIS IS Not About GOLLEGE LIFE oR AnYTHING LIKE THAT ANYMORE",
                "Đây không phải là về cuộc sống gollege hay bất cứ điều gì như vậy nữa",
            ),
        )
    }

    @Test
    fun `a short pronoun is cased even when the source is in caps`() {
        assertEquals("Anh ta", localize("HE", "ANH TA"))
        assertEquals("Anh ta", localize("HE", "Ngài"))
        assertEquals("Phù...", localize("Whew...", "Ồ..."))
    }

    @Test
    fun `a mixed-case OCR name is restored to title case`() {
        assertEquals("5-Sujin?!", localize("5-SUJIn?!", "5-Sujin?!"))
        assertEquals("Kim Sujin", localize("KIM SUJIN", "kim sujin"))
    }

    @Test
    fun `a friend is not turned into a second-person pronoun`() {
        assertEquals(
            "Bạn tôi",
            ComicStyleLocalizer.localize(
                translated = "bạn của tôi",
                source = "my friend",
                target = TranslationLanguage.VIETNAMESE,
                tuning = TranslationTuning(comicStyle = ComicTranslationStyle.NATURAL_CASUAL),
            ),
        )
        assertEquals(
            "Bạn ấy",
            ComicStyleLocalizer.localize(
                translated = "bạn ấy",
                source = "that friend",
                target = TranslationLanguage.VIETNAMESE,
                tuning = TranslationTuning(comicStyle = ComicTranslationStyle.NATURAL_CASUAL),
            ),
        )
    }

    @Test
    fun `a prompt model's output is not rewritten with source names`() {
        assertEquals(
            "Mai gặp lại cậu vào ngày mai nhé.",
            ComicStyleLocalizer.localize(
                translated = "Mai gặp lại cậu vào ngày mai nhé.",
                source = "See you tomorrow, Mai.",
                target = TranslationLanguage.VIETNAMESE,
                tuning = TranslationTuning(comicStyle = ComicTranslationStyle.NATURAL_CASUAL),
                applyComicStyle = false,
                restoreNames = false,
            ),
        )
    }

    @Test
    fun `comic idioms are repaired instead of left literal`() {
        assertEquals("Bình tĩnh lại đi!!", localize("Get yourself together!!", "Hãy CÙNG NHAU!!"))
        assertEquals("Bình tĩnh lại đi!!", localize("Get yourself together!!", "Hãy hòa mình vào nhau!!"))
        assertEquals(
            "Bình tĩnh lại đi; đồ khốn nạn điên rồ…!!",
            localize("KEEP IT TOGETHER; YOU CRAZY BITCH..!!", "Giữ nó lại với nhau; đồ khốn nạn điên rồ…!!"),
        )
        assertEquals(
            "Thật khó để tôi kết bạn:",
            localize("It was hard for me to make friends:", "Thật khó để tôi kết cậu:"),
        )
        assertEquals(
            "Tôi có nên cố gắng bắt chuyện không?",
            localize("Should I try to strike up a conversation too?", "Tôi có nên cố gắng tuyệt vời một cuộc trò chuyện không?"),
        )
        assertEquals(
            "Nhưng nếu tôi chen vào đột ngột",
            localize("still, if I cut in all of a sudden", "Vẫn vậy, NẾU TÔI ĐANG BẮT ĐẦU ĐÚNG ĐÚNG"),
        )
        assertEquals(
            "Làm sao mà mọi thứ lại kết thúc như thế này?",
            localize("How on earth did things end up like this?", "Làm thế nào trên trái đất mà mọi thứ lại kết thúc như thế này?"),
        )
        assertEquals(
            "Chúc mừng cậu đã thoát kiếp trinh nữ hôm qua~",
            localize(
                "Congratulations on graduating from being a virgin yesterday~",
                "Chúc mừng cậu đã tốt nghiệp từ trở lên trở thành một người tuyệt vời hôm qua~",
            ),
        )
        assertEquals(
            "Chúc mừng cậu đã thoát kiếp trinh nữ hôm qua~",
            localize(
                "Congratulations on graduating from being a virgin yesterday~",
                "Chúc mừng cậu đã tốt nghiệp từ trinh nữ hôm qua~",
            ),
        )
    }
}
