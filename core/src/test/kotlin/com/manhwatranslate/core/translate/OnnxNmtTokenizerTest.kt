package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.ComicTranslationStyle
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationTuning
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class OnnxNmtTokenizerTest {

    @Test
    fun `bpe tokenizer encodes source language prefix and decodes metaspace cleanly`() {
        val tokJson = """
            {
              "added_tokens": [
                {"id": 0, "content": "<s>", "special": true},
                {"id": 1, "content": "<pad>", "special": true},
                {"id": 2, "content": "</s>", "special": true},
                {"id": 3, "content": "<unk>", "special": true},
                {"id": 256047, "content": "eng_Latn", "special": true},
                {"id": 256193, "content": "vie_Latn", "special": true}
              ],
              "model": {
                "type": "BPE",
                "vocab": {
                  "<s>": 0, "<pad>": 1, "</s>": 2, "<unk>": 3,
                  "▁": 4, "h": 5, "i": 6, "▁h": 7, "▁hi": 8,
                  "▁c": 9, "h": 10, "a": 11, "o": 12, "ch": 13, "ao": 14, "▁ch": 15, "▁chao": 16
                },
                "merges": ["▁ h", "▁h i", "▁ c", "a o", "▁c h", "▁ch ao"]
              }
            }
        """.trimIndent()
        val cfgJson = """{"eos_token_id": 2, "pad_token_id": 1, "decoder_start_token_id": 2}"""

        val tokenizer = OnnxNmtTokenizer.parse(tokJson, cfgJson)
        val encoded = tokenizer.encode("hi", srcLangToken = "eng_Latn")
        assertArrayEquals(intArrayOf(256047, 8, 2), encoded)
        assertEquals("chao", tokenizer.decode(intArrayOf(2, 256193, 16, 2)))
    }

    @Test
    fun `unigram tokenizer picks highest-score sentencepiece segmentation`() {
        val tokJson = """
            {
              "added_tokens": [
                {"id": 0, "content": "</s>", "special": true},
                {"id": 1, "content": "<unk>", "special": true},
                {"id": 6, "content": "<pad>", "special": true}
              ],
              "model": {
                "type": "Unigram",
                "unk_id": 1,
                "vocab": [
                  ["</s>", 0.0],
                  ["<unk>", 0.0],
                  ["▁", -5.0],
                  ["h", -4.0],
                  ["i", -4.0],
                  ["▁hi", -1.0],
                  ["<pad>", 0.0]
                ]
              }
            }
        """.trimIndent()
        val cfgJson = """{"eos_token_id": 0, "pad_token_id": 6, "decoder_start_token_id": 6}"""

        val tokenizer = OnnxNmtTokenizer.parse(tokJson, cfgJson)
        assertArrayEquals(intArrayOf(5, 0), tokenizer.encode("hi"))
        assertEquals("hi", tokenizer.decode(intArrayOf(6, 5, 0)))
    }

    @Test
    fun `auto language detector selects korean, japanese, chinese, and english NLLB codes`() {
        assertEquals("kor_Hang", OnnxNmtTokenizer.detectNllbSourceLang("안녕?", SourceScript.AUTO))
        assertEquals("jpn_Jpan", OnnxNmtTokenizer.detectNllbSourceLang("おはよう", SourceScript.AUTO))
        assertEquals("zho_Hans", OnnxNmtTokenizer.detectNllbSourceLang("你好世界", SourceScript.AUTO))
        assertEquals("eng_Latn", OnnxNmtTokenizer.detectNllbSourceLang("Quiet, Sir Veldora!", SourceScript.AUTO))
    }

    @Test
    fun `comic text normalizer converts ALL CAPS bubbles and strips newlines`() {
        assertEquals(
            "I can revive hinata for you.",
            ComicTextNormalizer.normalize("I CAN\nREVIVE\nHINATA\nFOR YOU."),
        )
        assertEquals(
            "Quiet, Sir Veldora!",
            ComicTextNormalizer.normalize("Quiet, Sir\nVeldora!"),
        )
    }

    @Test
    fun `mbart and t5 architectures pack prefix and suffix tokens cleanly`() {
        val mbartJson = """
            {
              "added_tokens": [
                {"id": 0, "content": "<s>", "special": true},
                {"id": 1, "content": "<pad>", "special": true},
                {"id": 2, "content": "</s>", "special": true},
                {"id": 3, "content": "<unk>", "special": true},
                {"id": 66750, "content": "en_XX", "special": true},
                {"id": 66770, "content": "vi_VN", "special": true}
              ],
              "model": {
                "type": "Unigram",
                "vocab": [["<s>", 0], ["<pad>", 0], ["</s>", 0], ["<unk>", 0], ["▁hi", -1.0]]
              }
            }
        """.trimIndent()
        val mbart = OnnxNmtTokenizer.parse(mbartJson, """{"model_type":"mbart","eos_token_id":2,"pad_token_id":1}""")
        assertArrayEquals(intArrayOf(4, 2, 66750), mbart.encode("hi", srcLangToken = "en_XX"))
        assertArrayEquals(intArrayOf(66770), mbart.decoderPrefix())

        val t5Json = """
            {
              "added_tokens": [
                {"id": 0, "content": "<pad>", "special": true},
                {"id": 1, "content": "</s>", "special": true},
                {"id": 2, "content": "<unk>", "special": true},
                {"id": 6, "content": "<extra_id_0>", "special": true}
              ],
              "model": {
                "type": "Unigram",
                "vocab": [["<pad>", 0], ["</s>", 0], ["<unk>", 0], ["▁en:", -1.0], ["▁hi", -1.0], ["▁vi:chao", -1.0]]
              }
            }
        """.trimIndent()
        val t5 = OnnxNmtTokenizer.parse(t5Json, """{"model_type":"t5","eos_token_id":1,"pad_token_id":0,"decoder_start_token_id":0}""")
        assertArrayEquals(intArrayOf(3, 4, 1), t5.encode("hi"))
        assertEquals("chao", t5.decode(intArrayOf(0, 5, 1)))
    }

    @Test
    fun `comic normalizer fixes OCR hyphen wraps, majority-caps glitches, and splits clauses`() {
        assertEquals(
            "Oi, Sung-Jin! You're going to school?",
            ComicTextNormalizer.normalize("OI, SUNG-JIN! YOu'RE GOING TO SCHOOL?"),
        )
        assertEquals(
            "Be careful on the way.",
            ComicTextNormalizer.normalize("BE CARE-\nFUL ON THE WAY."),
        )
        assertEquals(
            "Be careful on the way.",
            ComicTextNormalizer.normalize("BE CARE- FUL ON THE WAY."),
        )
        assertEquals(
            listOf("What?", "You were awake?"),
            ComicTextNormalizer.splitClauses("What? You were awake?"),
        )
        assertEquals(
            listOf("Uh... a bit?"),
            ComicTextNormalizer.splitClauses("Uh... a bit?"),
        )
    }

    @Test
    fun `comic style localizer applies casual phrasing, pronouns, glossary, and uncensored tone`() {
        val casual = ComicStyleLocalizer.localize(
            translated = "Bạn ổn chứ? Tôi xin lỗi, Sung-Jin!",
            source = "Are you okay? I'm sorry, Sung-Jin!",
            target = TranslationLanguage.VIETNAMESE,
            tuning = TranslationTuning(
                comicStyle = ComicTranslationStyle.NATURAL_CASUAL,
                glossaryRules = "Sung-Jin = Tấn Vũ",
            ),
        )
        assertEquals("Ổn không đấy? Xin lỗi nhé, Tấn Vũ!", casual)

        val action = ComicStyleLocalizer.localize(
            translated = "Tôi sẽ xử lý bạn, đồ ngốc!",
            source = "I'll take care of you, bastard!",
            target = TranslationLanguage.VIETNAMESE,
            tuning = TranslationTuning(
                comicStyle = ComicTranslationStyle.ACTION_RAW,
                uncensored = true,
            ),
        )
        assertEquals("Tao sẽ xử lý mày, đồ ngu!", action)
    }
}
