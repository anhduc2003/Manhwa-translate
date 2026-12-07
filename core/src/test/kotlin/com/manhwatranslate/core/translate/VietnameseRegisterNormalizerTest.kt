package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.ComicTranslationStyle
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class VietnameseRegisterNormalizerTest {

    private fun chapter(style: ComicTranslationStyle, lines: List<String>): List<String> {
        val normalizer = VietnameseRegisterNormalizer(style)
        lines.forEach { normalizer.observe(it) }
        return lines.map { normalizer.normalize(it) }
    }

    @Test
    fun `a rough line in a polite chapter is brought back to the style's pair`() {
        val lines = listOf(
            "TÔI KHÔNG BIẾT CẬU ẤY LÀ AI.",
            "CẬU ĐI ĐÂU ĐẤY?",
            "MÀY ĐI ĐÂU ĐẤY?",
            "TÔI ĐI TÌM CẬU.",
            "CẬU BÌNH TĨNH ĐI.",
            "TAO KHÔNG CẦN CẬU GIÚP.",
        )
        val normalized = chapter(ComicTranslationStyle.NATURAL_CASUAL, lines)
        assertEquals("CẬU ĐI ĐÂU ĐẤY?", normalized[2])
        assertEquals("TÔI KHÔNG CẦN CẬU GIÚP.", normalized[5])
        // A polite line is left exactly as the backend wrote it.
        assertEquals(lines[0], normalized[0])
    }

    @Test
    fun `a chapter that speaks roughly keeps its voice`() {
        val lines = listOf(
            "MÀY LÀ AI?",
            "TAO KHÔNG NÓI CHO MÀY ĐÂU.",
            "MÀY CHẾT CHẮC RỒI.",
            "TAO SẼ GIẾT MÀY.",
            "ĐỨNG LẠI, MÀY!",
            "TAO ĐẾN ĐÂY.",
        )
        val normalized = chapter(ComicTranslationStyle.NATURAL_CASUAL, lines)
        assertEquals(lines, normalized)
    }

    @Test
    fun `the literal style never rewrites`() {
        val lines = listOf("TÔI BIẾT.", "MÀY SAI RỒI.", "CẬU ĐỪNG ĐI.", "TÔI XIN LỖI.", "CẬU ỔN CHỨ?")
        val normalized = chapter(ComicTranslationStyle.LITERAL, lines)
        assertEquals(lines, normalized)
    }

    @Test
    fun `kin names are never rewritten`() {
        val lines = listOf("CÔ ẤY NÓI GÌ?", "TÔI KHÔNG HIỂU CÔ.", "MÀY HIỂU CÔ KHÔNG?", "CẬU VỀ ĐI.")
        val normalized = chapter(ComicTranslationStyle.NATURAL_CASUAL, lines)
        assertEquals("CẬU HIỂU CÔ KHÔNG?", normalized[2])
    }

    @Test
    fun `a shouted line is set in one case`() {
        val normalizer = VietnameseRegisterNormalizer(ComicTranslationStyle.NATURAL_CASUAL)
        assertEquals("BẠN CÓ LÀ KẺ HỦY DIỆT?", normalizer.normalize("BẠN CÓ LÀ Kẻ hủy diệt?"))
        assertEquals("Chào cậu, lâu rồi không gặp.", normalizer.normalize("Chào cậu, lâu rồi không gặp."))
    }

    @Test
    fun `the casual style aligns a lone ban with its pair`() {
        val lines = listOf("TÔI KHÔNG BIẾT BẠN.", "BẠN ĐI ĐÂU?", "CẬU ẤY NÓI VẬY.", "TÔI NGHĨ VẬY.")
        val normalized = chapter(ComicTranslationStyle.NATURAL_CASUAL, lines)
        assertEquals("TÔI KHÔNG BIẾT CẬU.", normalized[0])
        // No first person in the line, so "bạn" may be plural and is left alone.
        assertEquals("BẠN ĐI ĐÂU?", normalized[1])
    }
}
