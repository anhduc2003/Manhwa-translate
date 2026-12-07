package com.manhwatranslate.core.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WebAutoToolsTest {

    @Test
    fun `registry exposes exactly 50 unique numbered tools across 6 synchronized skills`() {
        assertEquals(50, WebAutoTool.entries.size)
        assertEquals((1..50).toList(), WebAutoTool.entries.map { it.number })
        assertEquals(6, WebAutoSkill.entries.size)
        assertEquals((1..6).toList(), WebAutoSkill.entries.map { it.number })

        WebAutoSkill.entries.forEach { skill ->
            val tools = WebAutoTools.toolsForSkill(skill)
            assertTrue(tools.isNotEmpty(), "Skill $skill must own at least one tool")
        }
        assertEquals(50, WebAutoSkill.entries.sumOf { WebAutoTools.toolsForSkill(it).size })
    }

    @Test
    fun `default policy enables all 6 skills and all 50 tools with synchronized timings`() {
        val policy = WebAutoTools.buildPolicy()

        assertEquals(6, policy.activeSkillCount)
        assertEquals(50, policy.activeToolCount)
        assertTrue(policy.enableDomLazyRescue)
        assertTrue(policy.enableSpaSync)
        assertTrue(policy.enableMagicSniffer)
        assertTrue(policy.enableSafeOriginalPreserve)
        assertEquals(2, policy.lockChapterScriptThreshold)
        assertEquals(6, policy.maxConcurrentDownloads)
        assertEquals(8_500_000, policy.maxPagePixels)
        assertEquals(192, policy.pixelBudgetUnits)
        assertEquals(92, policy.jpegQuality)
        assertEquals(3, policy.retryAttempts.size)

        val domConfig = policy.toDomConfigJson()
        assertTrue(domConfig.contains("\"domSync\":true"))
        assertTrue(domConfig.contains("\"lazyRescue\":true"))
        assertTrue(domConfig.contains("\"spaSync\":true"))
        assertTrue(domConfig.contains("\"adClean\":true"))
    }

    @Test
    fun `disabling ad block keeps hotlink shield while turning off ad-dependent tools`() {
        val policy = WebAutoTools.buildPolicy(adBlockEnabled = false)
        val expectedAdTools = WebAutoTool.entries.count { it.requiresAdBlock }
        assertEquals(3, expectedAdTools)
        assertEquals(50 - expectedAdTools, policy.activeToolCount)
        assertFalse(WebAutoTool.AD_HOST_INTERCEPTOR in policy.activeTools)
        assertTrue(WebAutoTool.COOKIE_SESSION_BRIDGE in policy.activeTools)
        assertTrue(WebAutoTool.REFERER_HOTLINK_ROTATOR in policy.activeTools)
        assertTrue(policy.toDomConfigJson().contains("\"adClean\":false"))
    }

    @Test
    fun `turning a skill off removes its tools from the active set`() {
        val policy = WebAutoTools.buildPolicy(
            enabledSkills = WebAutoSkill.entries.toSet() - WebAutoSkill.DOM_HARVEST_SYNC,
        )
        val domTools = WebAutoTools.toolsForSkill(WebAutoSkill.DOM_HARVEST_SYNC).size

        assertEquals(5, policy.activeSkillCount)
        assertEquals(50 - domTools, policy.activeToolCount)
        assertFalse(WebAutoTool.DOM_IMAGE_SELECTOR in policy.activeTools)
        assertTrue(WebAutoTool.DATA_SRC_EXTRACTOR in policy.activeTools)
    }

    @Test
    fun `cross-skill feedback tightens memory budget and download concurrency`() {
        val stressed = WebAutoTools.buildPolicy(
            memoryPressureMode = true,
            rateLimitDetected = true,
        )
        assertTrue(stressed.maxPagePixels <= 6_000_000)
        assertEquals(96, stressed.pixelBudgetUnits)
        assertEquals(88, stressed.jpegQuality)
        assertEquals(3, stressed.maxConcurrentDownloads)

        val paused = WebAutoTools.buildPolicy(autoTranslateEnabled = false)
        assertEquals(0, paused.activeSkillCount)
        assertEquals(0, paused.activeToolCount)

        val summaries = WebAutoTools.summarizeSkills(paused)
        assertEquals(6, summaries.size)
        assertTrue(summaries.all { !it.enabled && it.activeToolCount == 0 })
    }
}
