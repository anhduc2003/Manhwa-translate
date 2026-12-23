package com.manhwatranslate.web.auto

import com.manhwatranslate.core.model.TranslationSpeedPreset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AutoTranslateSessionTest {

    @Test
    fun `open normalises the chapter url and starts a new generation`() {
        val session = AutoTranslateSession()
        val first = session.open("https://omegascans.org/series/x/chapter-1/?utm_source=1#top")
        val second = session.open("https://omegascans.org/series/x/chapter-2/")

        assertEquals("https://omegascans.org/series/x/chapter-1", first.chapterUrl)
        assertTrue(second.generation > first.generation)
        assertFalse(session.isCurrent(first.generation))
        assertTrue(session.isCurrent(second.generation))
    }

    @Test
    fun `discover dedupes re-signed cdn links by their stable path`() {
        val session = AutoTranslateSession()
        session.open("https://omegascans.org/series/x/chapter-1")
        val first = AutoPageImage(0, "https://cdn.example/01.jpg?token=old", 412, 900)
        val resigned = AutoPageImage(1, "https://cdn.example/01.jpg?token=new", 412, 900)
        val second = AutoPageImage(2, "https://cdn.example/02.jpg", 412, 900)

        val accepted = session.discover(listOf(first, resigned, second))

        assertEquals(listOf(first, second), accepted)
        assertEquals(2, session.state().total)
        assertEquals("https://cdn.example/01.jpg", session.state().tasks.first().key)
    }

    @Test
    fun `a failed task can be offered again and keeps its attempt count`() {
        val session = AutoTranslateSession()
        session.open("https://omegascans.org/series/x/chapter-1")
        val image = AutoPageImage(0, "https://cdn.example/01.jpg", 412, 900)
        session.discover(listOf(image))
        session.update(image.src, AutoTaskState.FAILED, "timeout")

        val accepted = session.discover(listOf(image))

        assertEquals(1, accepted.size)
        assertEquals(2, session.state().tasks.single().attempt)
        assertEquals(AutoTaskState.QUEUED, session.state().tasks.single().state)
    }

    @Test
    fun `counts are derived and completion fires once`() {
        val session = AutoTranslateSession()
        session.open("https://omegascans.org/series/x/chapter-1")
        val a = AutoPageImage(0, "https://cdn.example/01.jpg", 412, 900)
        val b = AutoPageImage(1, "https://cdn.example/02.jpg", 412, 900)
        session.discover(listOf(a, b))

        val first = session.update(a.src, AutoTaskState.DONE)
        val second = session.update(b.src, AutoTaskState.STORED)
        val third = session.update(b.src, AutoTaskState.DONE)

        assertFalse(first.completedNow)
        assertTrue(second.completedNow)
        assertFalse(third.changed)
        assertEquals(2, session.state().succeeded)
        assertEquals(0, session.state().failed)
        assertTrue(session.state().complete)
        assertEquals(AutoPhase.FINISHED, session.state().phase)
    }

    @Test
    fun `focus matches a re-signed link by its stable key`() {
        val session = AutoTranslateSession()
        session.open("https://omegascans.org/series/x/chapter-1")
        session.focus(listOf("https://cdn.example/01.jpg?token=old"))

        assertTrue(session.state().isFocused("https://cdn.example/01.jpg?token=new"))
        assertFalse(session.state().isFocused("https://cdn.example/02.jpg"))
    }
}

class AutoCatalogTest {

    @Test
    fun `catalog exposes six groups and thirty unique tools`() {
        assertEquals(6, AutoCatalog.TOTAL_SKILLS)
        assertEquals(30, AutoCatalog.TOTAL_TOOLS)
        assertEquals(6, AutoCatalog.ALL_SKILLS.size)
        assertEquals(30, AutoTool.entries.size)
        assertEquals(30, AutoTool.entries.map { it.number }.distinct().size)
        AutoCatalog.ALL_SKILLS.forEach { skill ->
            assertEquals(5, AutoCatalog.toolsForSkill(skill).size, "tools for ${skill.name}")
        }
    }

    @Test
    fun `policy counts enabled skills and tools and drops the ad filter when ad block is off`() {
        val all = AutoSkill.entries.toSet()
        val withAds = AutoCatalog.buildPolicy(
            autoTranslateEnabled = true,
            adBlockEnabled = true,
            readerModeEnabled = true,
            enabledSkills = all,
            memoryPressureMode = false,
            rateLimitDetected = false,
            preferredMaxPixels = 24_000_000,
        )
        val withoutAds = AutoCatalog.buildPolicy(
            autoTranslateEnabled = true,
            adBlockEnabled = false,
            readerModeEnabled = true,
            enabledSkills = all,
            memoryPressureMode = false,
            rateLimitDetected = false,
            preferredMaxPixels = 24_000_000,
        )

        assertEquals(6, withAds.activeSkillCount)
        assertEquals(30, withAds.activeToolCount)
        assertEquals(8_500_000, withAds.maxPagePixels)
        assertEquals(29, withoutAds.activeToolCount)
        assertFalse(AutoTool.AD_SLOT_FILTER in withoutAds.activeTools)
        assertEquals(6, AutoCatalog.summarizeSkills(withAds).size)
        assertTrue(AutoCatalog.summarizeSkills(withAds).all { it.enabled && it.activeToolCount == 5 })
    }

    @Test
    fun `memory pressure and rate limit tighten the policy`() {
        val policy = AutoCatalog.buildPolicy(
            autoTranslateEnabled = true,
            adBlockEnabled = true,
            readerModeEnabled = true,
            enabledSkills = AutoSkill.entries.toSet(),
            memoryPressureMode = true,
            rateLimitDetected = true,
            preferredMaxPixels = 24_000_000,
        )

        assertEquals(6_500_000, policy.maxPagePixels)
        assertEquals(88, policy.jpegQuality)
        assertTrue(policy.rescanIntervalMs > 1_500L)
        assertTrue(policy.slowRescanIntervalMs > 4_000L)
    }
}

class AutoMemoryBudgetTest {

    @Test
    fun `a page reserves and releases its working set`() = runBlocking {
        val budget = AutoMemoryBudget(10)
        assertEquals(6, budget.acquire(6))
        assertEquals(10, budget.capacity())
        budget.release(6)
        assertEquals(10, budget.acquire(10))
        budget.release(10)
    }

    @Test
    fun `a reservation larger than the budget is refused with the available size`() = runBlocking {
        val budget = AutoMemoryBudget(8)
        val error = runCatching { budget.acquire(12) }.exceptionOrNull()
        assertTrue(error is AutoMemoryBudget.BudgetTooSmallException)
        assertEquals(8, (error as AutoMemoryBudget.BudgetTooSmallException).available)
    }

    @Test
    fun `a waiter wakes when the budget grows and a cancelled waiter releases its reservation`() = runBlocking {
        val budget = AutoMemoryBudget(10)
        budget.acquire(8)
        val waiting = async { budget.acquire(6) }
        delay(30)
        budget.resize(16)
        assertEquals(6, waiting.await())
        budget.release(6)
        budget.release(8)

        val held = budget.acquire(10)
        val cancelled = launch { budget.acquire(10) }
        delay(30)
        cancelled.cancelAndJoin()
        budget.release(held)
        assertEquals(10, budget.acquire(10))
        budget.release(10)
    }
}

class AutoPriorityGateTest {

    @Test
    fun `a higher priority waiter is served first after release`() = runBlocking {
        val gate = AutoPriorityGate(1)
        gate.acquire("first", 0)
        val order = ArrayList<String>()
        val low = launch {
            gate.acquire("low", 2)
            order += "low"
            gate.release()
        }
        delay(20)
        val high = launch {
            gate.acquire("high", 0)
            order += "high"
            gate.release()
        }
        delay(20)
        gate.release()
        low.join()
        high.join()

        assertEquals(listOf("high", "low"), order)
    }

    @Test
    fun `reprioritize promotes a waiting strip and abandon cancels waiters`() = runBlocking {
        val gate = AutoPriorityGate(1)
        gate.acquire("first", 0)
        val waiting = CompletableDeferred<Unit>()
        val job = launch {
            gate.acquire("strip", 2)
            waiting.complete(Unit)
            gate.release()
        }
        delay(20)
        gate.reprioritize(setOf("strip"), 0)
        gate.release()
        waiting.await()
        job.join()

        gate.acquire("first", 0)
        val abandoned = launch { gate.acquire("other", 0) }
        delay(20)
        gate.abandonWaiting()
        abandoned.join()
        assertTrue(abandoned.isCancelled)
        gate.release()
    }
}

class AutoPageSlicerTest {

    @Test
    fun `a tall strip is cut into native-width slices inside the page budget`() {
        val plan = AutoPageSlicer.plan(
            sourceWidth = 720,
            sourceHeight = 14_945,
            downscaledWidth = 639,
            pageBudgetMb = 160,
            requiredWidth = 1080,
            speed = TranslationSpeedPreset.BALANCED,
        )

        assertNotNull(plan)
        plan!!
        assertEquals(3, plan.slices)
        assertEquals(42, plan.stitchMb)
        assertTrue(plan.maxSliceHeight >= 1_200)
        assertTrue(plan.slicePixels > 0)
    }

    @Test
    fun `a page that already keeps its width or the fast preset is not sliced`() {
        assertNull(
            AutoPageSlicer.plan(
                sourceWidth = 720,
                sourceHeight = 2_000,
                downscaledWidth = 720,
                pageBudgetMb = 160,
                requiredWidth = 1080,
                speed = TranslationSpeedPreset.BALANCED,
            ),
        )
        assertNull(
            AutoPageSlicer.plan(
                sourceWidth = 720,
                sourceHeight = 14_945,
                downscaledWidth = 639,
                pageBudgetMb = 160,
                requiredWidth = 1080,
                speed = TranslationSpeedPreset.FAST,
            ),
        )
    }

    @Test
    fun `bounds cover the whole page without gaps`() {
        val bounds = AutoPageSlicer.bounds(listOf(4_000, 8_000), 12_000)

        assertEquals(listOf(0 until 4_000, 4_000 until 8_000, 8_000 until 12_000), bounds)
        assertEquals(12_000, bounds.sumOf { it.last - it.first + 1 })
    }
}

class AutoTranslateScriptTest {

    @Test
    fun `the page script uses the new namespace and exposes the new scanner`() {
        val script = AutoTranslateScript.script

        assertTrue(script.contains("window.__mtAuto"))
        assertTrue(script.contains("function scan("))
        assertTrue(script.contains("function pickSource("))
        assertTrue(script.contains("function isChapterImage("))
        assertTrue(script.contains("MutationObserver"))
        assertFalse(script.contains("window.__mtScan"))
        assertFalse(script.contains("window.__mtApply"))
        assertFalse(script.contains("window.__mtDoneSrc"))
    }

    @Test
    fun `config and prime scripts carry the new config and escaped urls`() {
        val config = AutoTranslateScript.configScript(AutoTranslateConfig())
        assertTrue(config.contains("\"minColWidth\":180"))
        assertTrue(config.contains("\"minArea\":30000"))
        assertTrue(config.contains("__mtAuto.configure"))

        val prime = AutoTranslateScript.primeScript(
            mapOf("https://cdn.example/a\"b.jpg" to "https://manhwa-translate.local/page/t1"),
        )
        assertTrue(prime.contains("__mtAuto.prime"))
        assertTrue(prime.contains("a\\\"b.jpg"))
        assertTrue(prime.contains("manhwa-translate.local/page/t1"))
    }

    @Test
    fun `apply fail reset scan focus and links call the new namespace`() {
        assertEquals(
            "window.__mtAuto && window.__mtAuto.apply(3, \"https://cdn.example/03.jpg\")",
            AutoTranslateScript.applyScript(3, "https://cdn.example/03.jpg"),
        )
        assertTrue(AutoTranslateScript.failScript(2).contains("__mtAuto.fail(2)"))
        assertTrue(AutoTranslateScript.resetScript().contains("__mtAuto.reset()"))
        assertTrue(AutoTranslateScript.scanScript().contains("__mtAuto.scan(false)"))
        assertTrue(AutoTranslateScript.scanScript(true).contains("__mtAuto.scan(true)"))
        assertTrue(AutoTranslateScript.focusScript().contains("__mtAuto.focus()"))
        assertTrue(AutoTranslateScript.linksScript().contains("__mtAuto.links()"))
        assertTrue(AutoTranslateScript.watchScript().contains("__mtAuto.watch()"))
        assertTrue(AutoTranslateScript.presentScript().contains("__mtAuto"))
    }
}

class AutoTranslateModelsTest {

    @Test
    fun `source key strips query and fragment and keeps the path`() {
        assertEquals(
            "https://media.omegascans.org/file/x/03.jpg",
            autoSourceKey("https://media.omegascans.org/file/x/03.jpg?token=abc#frag"),
        )
        assertEquals("https://cdn.example/03.jpg", autoSourceKey("https://cdn.example/03.jpg"))
    }

    @Test
    fun `display width uses the device pixel ratio`() {
        val image = AutoPageImage(0, "https://cdn.example/03.jpg", width = 412, height = 900, dpr = 2.625f)
        assertEquals(1082, image.displayWidthPx())
        assertEquals(0, AutoPageImage(0, "https://cdn.example/03.jpg", 0, 0).displayWidthPx())
    }
}
