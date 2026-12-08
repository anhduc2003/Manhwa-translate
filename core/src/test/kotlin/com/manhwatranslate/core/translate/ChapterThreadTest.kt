package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.SourceScript
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChapterThreadTest {

    private fun pair(source: String, translated: String) = TranslationPair(source, translated)

    @Test
    fun `a page after the first carries the chapter's previous lines`() {
        val thread = ChapterThread()
        thread.begin("https://site.test/chapter/12")
        thread.record(
            SourceScript.KOREAN,
            listOf(
                pair("오빠, 어디 가?", "Anh đi đâu đấy?"),
                pair("잠깐만.", "Đợi đã."),
            ),
        )
        val context = thread.context(pageUrl = "https://site.test/chapter/12", pageIndex = 2, pageCount = 6)
        assertEquals(2, context.recentPairs.size)
        assertEquals("Anh đi đâu đấy?", context.recentPairs.first().translated)
        assertTrue(context.continuityNotes.any { it.contains("오빠") })
    }

    @Test
    fun `the pronoun pair the chapter settled into travels to the next page`() {
        val thread = ChapterThread()
        thread.begin("chapter")
        thread.record(
            SourceScript.KOREAN,
            listOf(
                pair("너 뭐 해?", "Mày làm gì đấy?"),
                pair("나 바빠.", "Tao đang bận."),
                pair("너 진짜?", "Mày nói thật?"),
                pair("나 진짜.", "Tao nói thật."),
            ),
        )
        val context = thread.context(pageUrl = "chapter", pageIndex = 3, pageCount = 9)
        assertEquals("tao–mày", context.settledPronounPair)
        assertTrue(context.continuityNotes.any { it.contains("tao–mày") })
    }

    @Test
    fun `two lines are not enough to lock a pronoun pair`() {
        val thread = ChapterThread()
        thread.begin("chapter")
        thread.record(
            SourceScript.KOREAN,
            listOf(pair("너 뭐 해?", "Mày làm gì đấy?"), pair("나 바빠.", "Tao đang bận.")),
        )
        assertEquals("", thread.context(pageUrl = "chapter", pageIndex = 2, pageCount = 3).settledPronounPair)
    }

    @Test
    fun `a new chapter forgets the last one`() {
        val thread = ChapterThread()
        thread.begin("chapter-1")
        thread.record(SourceScript.KOREAN, listOf(pair("오빠", "Anh")))
        thread.begin("chapter-2")
        val context = thread.context(pageUrl = "chapter-2", pageIndex = 1, pageCount = 4)
        assertTrue(context.recentPairs.isEmpty())
        assertTrue(context.continuityNotes.isEmpty())
    }

    @Test
    fun `a line left in the source language is not remembered as chapter style`() {
        val thread = ChapterThread()
        thread.begin("chapter")
        thread.record(
            SourceScript.KOREAN,
            listOf(pair("오빠", "오빠"), pair("괜찮아?", "Cậu ổn chứ?")),
        )
        val context = thread.context(pageUrl = "chapter", pageIndex = 2, pageCount = 3)
        assertEquals(1, context.recentPairs.size)
        assertEquals("Cậu ổn chứ?", context.recentPairs.single().translated)
    }

    @Test
    fun `the memory stays bounded across a long chapter`() {
        val thread = ChapterThread(pairLimit = 4, noteLimit = 3)
        thread.begin("chapter")
        repeat(20) { page ->
            thread.record(
                SourceScript.KOREAN,
                List(3) { index -> pair("line $page-$index", "dòng $page-$index") },
            )
        }
        val context = thread.context(pageUrl = "chapter", pageIndex = 21, pageCount = 21)
        assertEquals(4, context.recentPairs.size)
        assertTrue(context.continuityNotes.size <= 3)
        assertEquals("dòng 19-2", context.recentPairs.last().translated)
    }

    @Test
    fun `an auto script page still records the address terms it can see`() {
        val thread = ChapterThread()
        thread.begin("chapter")
        thread.record(
            SourceScript.AUTO,
            listOf(pair("선배, 잠깐만요", "Tiền bối, đợi chút")),
        )
        assertTrue(thread.context(pageUrl = "chapter", pageIndex = 2, pageCount = 2).continuityNotes.any {
            it.contains("선배")
        })
    }
}
