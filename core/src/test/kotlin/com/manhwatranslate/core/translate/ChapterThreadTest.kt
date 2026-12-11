package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.SourceScript
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChapterThreadTest {

    private fun pair(source: String, translated: String) = TranslationPair(source, translated)

    @Test
    fun `a page after the first carries the chapter's previous lines`() {
        val thread = ChapterThread()
        thread.begin("https://site.test/chapter/12")
        thread.record(
            stripIndex = 0,
            script = SourceScript.KOREAN,
            translated = listOf(
                pair("오빠, 어디 가?", "Anh đi đâu đấy?"),
                pair("잠깐만.", "Đợi đã."),
            ),
        )
        val context = thread.context(stripIndex = 1, pageUrl = "https://site.test/chapter/12", pageCount = 6)
        assertEquals(2, context.recentPairs.size)
        assertEquals("Anh đi đâu đấy?", context.recentPairs.first().translated)
        assertTrue(context.continuityNotes.any { it.contains("오빠") })
        assertEquals(2, context.pageIndex, "the reader's page number is 1-based in the prompt")
    }

    @Test
    fun `a page never reads dialogue from a later page that finished first`() {
        val thread = ChapterThread()
        thread.begin("chapter")
        // Three strips are in flight; the third one finishes first.
        thread.record(2, SourceScript.KOREAN, listOf(pair("셋째 장면", "Cảnh thứ ba")))
        thread.record(0, SourceScript.KOREAN, listOf(pair("첫 장면", "Cảnh thứ nhất")))

        val second = thread.context(stripIndex = 1, pageUrl = "chapter", pageCount = 5)
        assertEquals(listOf("Cảnh thứ nhất"), second.recentPairs.map { it.translated })

        val fourth = thread.context(stripIndex = 3, pageUrl = "chapter", pageCount = 5)
        assertEquals(
            listOf("Cảnh thứ nhất", "Cảnh thứ ba"),
            fourth.recentPairs.map { it.translated },
            "the chapter is read in page order, not in the order the workers finished",
        )
    }

    @Test
    fun `the next slice of a tall page sees the slices above it`() {
        val thread = ChapterThread()
        thread.begin("chapter")
        thread.record(4, SourceScript.KOREAN, listOf(pair("위쪽 컷", "Khung trên")))
        val context = thread.context(stripIndex = 4, pageUrl = "chapter", pageCount = 8)
        assertEquals(listOf("Khung trên"), context.recentPairs.map { it.translated })
    }

    @Test
    fun `the pronoun pair the chapter settled into travels to the next page`() {
        val thread = ChapterThread()
        thread.begin("chapter")
        thread.record(
            0,
            SourceScript.KOREAN,
            listOf(
                pair("너 뭐 해?", "Mày làm gì đấy?"),
                pair("나 바빠.", "Tao đang bận."),
                pair("너 진짜?", "Mày nói thật?"),
                pair("나 진짜.", "Tao nói thật."),
            ),
        )
        val context = thread.context(stripIndex = 1, pageUrl = "chapter", pageCount = 9)
        assertEquals("tao–mày", context.settledPronounPair)
        assertTrue(context.continuityNotes.any { it.contains("tao–mày") })
    }

    @Test
    fun `two lines are not enough to lock a pronoun pair`() {
        val thread = ChapterThread()
        thread.begin("chapter")
        thread.record(
            0,
            SourceScript.KOREAN,
            listOf(pair("너 뭐 해?", "Mày làm gì đấy?"), pair("나 바빠.", "Tao đang bận.")),
        )
        assertEquals("", thread.context(stripIndex = 1, pageUrl = "chapter", pageCount = 3).settledPronounPair)
    }

    @Test
    fun `a new chapter forgets the last one`() {
        val thread = ChapterThread()
        thread.begin("chapter-1")
        thread.record(0, SourceScript.KOREAN, listOf(pair("오빠", "Anh")))
        thread.begin("chapter-2")
        val context = thread.context(stripIndex = 0, pageUrl = "chapter-2", pageCount = 4)
        assertTrue(context.recentPairs.isEmpty())
        assertTrue(context.continuityNotes.isEmpty())
    }

    @Test
    fun `a line left in the source language is not remembered as chapter style`() {
        val thread = ChapterThread()
        thread.begin("chapter")
        thread.record(
            0,
            SourceScript.KOREAN,
            listOf(pair("오빠", "오빠"), pair("괜찮아?", "Cậu ổn chứ?")),
        )
        val context = thread.context(stripIndex = 1, pageUrl = "chapter", pageCount = 3)
        assertEquals(1, context.recentPairs.size)
        assertEquals("Cậu ổn chứ?", context.recentPairs.single().translated)
    }

    @Test
    fun `the memory stays bounded across a long chapter`() {
        val thread = ChapterThread(pairLimit = 4, noteLimit = 3)
        thread.begin("chapter")
        repeat(20) { page ->
            thread.record(
                page,
                SourceScript.KOREAN,
                List(3) { index -> pair("line $page-$index", "dòng $page-$index") },
            )
        }
        val context = thread.context(stripIndex = 20, pageUrl = "chapter", pageCount = 21)
        assertEquals(4, context.recentPairs.size)
        assertTrue(context.continuityNotes.size <= 3)
        assertEquals("dòng 19-2", context.recentPairs.last().translated)
    }

    @Test
    fun `an auto script page still records the address terms it can see`() {
        val thread = ChapterThread()
        thread.begin("chapter")
        thread.record(0, SourceScript.AUTO, listOf(pair("선배, 잠깐만요", "Tiền bối, đợi chút")))
        assertTrue(
            thread.context(stripIndex = 1, pageUrl = "chapter", pageCount = 2).continuityNotes.any {
                it.contains("선배")
            },
        )
    }

    @Test
    fun `a page that only shows ordinary words records no address term`() {
        val thread = ChapterThread()
        thread.begin("chapter")
        thread.record(
            0,
            SourceScript.KOREAN,
            listOf(pair("날씨가 형편없어", "Thời tiết tệ thật"), pair("왕따 당했어", "Bị cô lập rồi")),
        )
        val notes = thread.context(stripIndex = 1, pageUrl = "chapter", pageCount = 2).continuityNotes
        assertTrue(notes.none { it.contains("\"형\"") || it.contains("\"왕\"") || it.contains("\"씨\"") }, notes.toString())
    }

    @Test
    fun `an empty page keeps the previous stop`() {
        val thread = ChapterThread()
        thread.begin("chapter")
        thread.record(0, SourceScript.KOREAN, listOf(pair("오빠", "Anh")))
        thread.record(1, SourceScript.KOREAN, emptyList())
        assertFalse(thread.context(stripIndex = 2, pageUrl = "chapter", pageCount = 3).recentPairs.isEmpty())
    }
}
