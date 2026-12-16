package com.manhwatranslate.pipeline

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TranslationWarningsTest {

    @Test
    fun `per-region erase measurements are not user-facing completion warnings`() {
        val warnings = listOf(
            "Kiểm tra mask vùng 3: many mask pixels lie outside detected text box (phủ 55%, ngoài khung 46%, sát mép 1%)",
            "Chất lượng xoá vùng 1: possible residual original lettering (mực còn nghi ngờ 12%, lệch màu mép 19)",
            "Dò chữ bổ sung: đã chuẩn hoá 2 vùng",
        )
        assertTrue(warnings.all(TranslationWarnings::isQualityDiagnostic))
        assertTrue(TranslationWarnings.userFacing(warnings).isEmpty())
    }

    @Test
    fun `actionable page and provider warnings stay in order`() {
        val warnings = listOf(
            "Kiểm tra mask vùng 0: mask coverage is unusually dense (phủ 93%, ngoài khung 35%, sát mép 1%)",
            "Giữ nguyên 2 vùng chưa xoá được chữ gốc",
            "OpenAI (deepseek/deepseek-v4.1-flash-1214-free) không dịch được (trả lại nguyên văn bản gốc)",
            "Không tìm thấy vùng chữ nào trên trang này",
            "Bỏ qua 2 vùng hiệu ứng âm thanh",
        )
        assertEquals(
            listOf(
                "Giữ nguyên 2 vùng chưa xoá được chữ gốc",
                "OpenAI (deepseek/deepseek-v4.1-flash-1214-free) không dịch được (trả lại nguyên văn bản gốc)",
                "Không tìm thấy vùng chữ nào trên trang này",
                "Bỏ qua 2 vùng hiệu ứng âm thanh",
            ),
            TranslationWarnings.userFacing(warnings),
        )
        assertFalse(TranslationWarnings.isQualityDiagnostic("Không tìm thấy vùng chữ nào trên trang này"))
    }
}
