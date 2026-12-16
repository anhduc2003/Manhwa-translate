package com.manhwatranslate.web

import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WebChapterSessionTest {

    private fun open(): WebChapterSession = WebChapterSession().also {
        it.open("https://site.test/series/chapter-1")
    }

    private fun image(index: Int, src: String = "https://cdn.test/$index.jpg") =
        PageImage(index = index, src = src, width = 800, height = 1200, top = index * 1000)

    @Test
    fun `a repeated scan with a re-signed query does not queue the strip twice`() {
        val session = open()
        assertEquals(1, session.discover(listOf(image(0))).size)
        assertTrue(session.discover(listOf(image(0, "https://cdn.test/0.jpg?token=abc"))).isEmpty())
        assertTrue(session.discover(listOf(image(0, "https://cdn.test/0.jpg#fragment"))).isEmpty())
        assertEquals(1, session.state().total)
        assertEquals(1, session.state().tasks.single().attempt)
    }

    @Test
    fun `a failed strip can be offered again and keeps its attempt count`() {
        val session = open()
        session.discover(listOf(image(0)))
        val failed = session.fail("https://cdn.test/0.jpg", "429")
        assertTrue(failed.completedNow)
        assertEquals(WebTaskState.FAILED, session.state().tasks.single().state)
        assertEquals("429", session.state().tasks.single().reason)
        assertEquals(WebReaderPhase.FAILED, session.state().phase)

        assertEquals(1, session.discover(listOf(image(0))).size)
        val task = session.state().tasks.single()
        assertEquals(2, task.attempt)
        assertEquals(WebTaskState.QUEUED, task.state)
        assertNull(task.reason)
        assertEquals(0, session.state().failed)
        assertEquals(1, session.state().total)
    }

    @Test
    fun `duplicate terminal callbacks never double-count or report completion twice`() {
        val session = open()
        session.discover(listOf(image(0), image(1)))

        val first = session.stage("https://cdn.test/0.jpg", WebTaskState.TRANSLATING)
        assertFalse(first.completedNow)
        val done = session.markDone("https://cdn.test/0.jpg")
        assertTrue(done.changed)
        assertFalse(done.completedNow)
        val duplicate = session.markDone("https://cdn.test/0.jpg")
        assertFalse(duplicate.changed)
        assertFalse(duplicate.completedNow)
        assertEquals(1, session.state().succeeded)

        session.note(1, "không dịch được")
        val last = session.fail("https://cdn.test/1.jpg", "404")
        assertTrue(last.changed)
        assertTrue(last.completedNow)
        assertFalse(session.markDone("https://cdn.test/0.jpg").completedNow)
        val state = session.state()
        assertEquals(2, state.total)
        assertEquals(1, state.succeeded)
        assertEquals(1, state.failed)
        assertEquals(2, state.finished)
        assertEquals(WebReaderPhase.FINISHED, state.phase)
        assertFalse(session.fail("https://cdn.test/0.jpg", "late failure").changed)
        assertEquals(1, session.state().succeeded)
        assertEquals(1, session.state().failed)
    }

    @Test
    fun `a chapter change drops tasks and focus and invalidates older generations`() {
        val session = open()
        val old = session.generation()
        session.discover(listOf(image(0), image(1)))
        session.focus(listOf("https://cdn.test/0.jpg"))
        session.warn("cảnh báo cũ")

        session.open("https://site.test/series/chapter-2")

        val state = session.state()
        assertFalse(session.isCurrent(old))
        assertTrue(session.isCurrent(session.generation()))
        assertTrue(state.tasks.isEmpty())
        assertTrue(state.focused.isEmpty())
        assertTrue(state.warnings.isEmpty())
        assertEquals(0, state.total)
        assertEquals(0, state.succeeded)
        assertEquals(0, state.failed)
        assertEquals(WebReaderPhase.LOADING, state.phase)
        assertTrue(state.reports.isEmpty())

        val stale = session.markDone("https://cdn.test/0.jpg")
        assertFalse(stale.changed)
        assertEquals(0, session.state().total)
    }

    @Test
    fun `focus reports dropped keys and adding focus keeps the previous strip`() {
        val session = open()
        session.discover(listOf(image(0), image(1), image(2)))
        session.focus(listOf("https://cdn.test/0.jpg?token=1"))
        val change = session.focus(listOf("https://cdn.test/1.jpg"))
        assertEquals(listOf("https://cdn.test/0.jpg?token=1"), change.dropped)
        assertTrue(session.state().isFocused("https://cdn.test/1.jpg?token=2"))
        assertFalse(session.state().isFocused("https://cdn.test/0.jpg"))

        val added = session.addFocus(listOf("https://cdn.test/2.jpg"))
        assertTrue(added.dropped.isEmpty())
        assertTrue(session.state().isFocused("https://cdn.test/1.jpg"))
        assertTrue(session.state().isFocused("https://cdn.test/2.jpg"))
    }

    @Test
    fun `automatic retry increments attempts and keeps the reason while queued`() {
        val session = open()
        session.discover(listOf(image(0)))
        session.stage("https://cdn.test/0.jpg", WebTaskState.READING)
        val retry = session.retry("https://cdn.test/0.jpg", "timeout")
        assertTrue(retry.changed)
        assertFalse(retry.completedNow)
        val task = session.state().tasks.single()
        assertEquals(WebTaskState.QUEUED, task.state)
        assertEquals(2, task.attempt)
        assertEquals("timeout", task.reason)
        assertEquals(0, session.state().finished)

        session.stage("https://cdn.test/0.jpg", WebTaskState.DOWNLOADING)
        assertNull(session.state().tasks.single().reason)
        session.markDone("https://cdn.test/0.jpg")
        assertFalse(session.retry("https://cdn.test/0.jpg", "late").changed)
    }

    @Test
    fun `a fresh batch clears old reports and warnings while an active scan keeps them`() {
        val session = open()
        session.discover(listOf(image(0)))
        session.warn("một cảnh báo")
        session.note(0, "ghi chú cũ")
        session.stage("https://cdn.test/0.jpg", WebTaskState.DOWNLOADING)
        session.discover(listOf(image(1)))
        assertEquals(setOf("một cảnh báo"), session.state().warnings)
        assertEquals("ghi chú cũ", session.state().reports[0])

        session.markDone("https://cdn.test/0.jpg")
        session.fail("https://cdn.test/1.jpg", "lỗi")
        assertTrue(session.state().complete)

        session.discover(listOf(image(1)))
        assertTrue(session.state().warnings.isEmpty())
        assertTrue(session.state().reports.isEmpty())
        assertFalse(session.state().complete)
    }

    @Test
    fun `phase moves from scanning to translating to finished and failed`() {
        val session = open()
        session.pageLoaded(autoTranslate = true)
        session.discover(listOf(image(0), image(1)))
        assertEquals(WebReaderPhase.SCANNING, session.state().phase)

        session.stage("https://cdn.test/0.jpg", WebTaskState.DOWNLOADING)
        assertEquals(WebReaderPhase.TRANSLATING, session.state().phase)
        assertEquals(1, session.state().active)
        session.stage("https://cdn.test/0.jpg", WebTaskState.TRANSLATING)
        session.markDone("https://cdn.test/0.jpg")
        assertEquals(WebReaderPhase.SCANNING, session.state().phase)
        assertEquals(1, session.state().succeeded)
        assertEquals(0, session.state().active)

        session.fail("https://cdn.test/1.jpg", "404")
        assertEquals(WebReaderPhase.FINISHED, session.state().phase)
        assertEquals(1, session.state().failed)
        assertTrue(session.state().complete)
    }

    @Test
    fun `page load without auto translate stays idle`() {
        val session = WebChapterSession()
        session.open("https://site.test/series/chapter-1")
        assertEquals(WebReaderPhase.LOADING, session.state().phase)
        session.pageLoaded(autoTranslate = false)
        assertEquals(WebReaderPhase.IDLE, session.state().phase)
    }

    @Test
    fun `chapter identity is kept by the session`() {
        val session = open()
        session.setChapterInfo("Chapter 1", "Series", "1")
        val state = session.state()
        assertEquals("Chapter 1", state.title)
        assertEquals("Series", state.series)
        assertEquals("1", state.chapterNumber)
        assertEquals("https://site.test/series/chapter-1", state.chapterUrl)
        assertTrue(state.chapterKey.isNotBlank())
    }

    @Test
    fun `parallel terminal callbacks count every strip once and complete exactly once`() {
        val session = open()
        val count = 32
        session.discover((0 until count).map { image(it) })
        val completed = AtomicInteger(0)
        val pool = Executors.newFixedThreadPool(8)
        try {
            repeat(count) { index ->
                val src = "https://cdn.test/$index.jpg"
                pool.execute {
                    if (session.markDone(src).completedNow) completed.incrementAndGet()
                    if (session.markDone(src).completedNow) completed.incrementAndGet()
                }
            }
        } finally {
            pool.shutdown()
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS))
        }
        val state = session.state()
        assertEquals(count, state.total)
        assertEquals(count, state.succeeded)
        assertEquals(count, state.finished)
        assertEquals(1, completed.get())
        assertEquals(WebReaderPhase.FINISHED, state.phase)
    }
}
