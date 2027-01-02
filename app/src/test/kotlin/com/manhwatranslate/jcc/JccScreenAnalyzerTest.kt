package com.manhwatranslate.jcc

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.live.LiveOcrBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JccScreenAnalyzerTest {

    private val compA = JccComp(
        id = "a",
        name = "6护卫",
        nameVi = "6 Vệ Sĩ",
        tier = "S",
        units = listOf(
            JccCompUnit("1", "萨勒芬妮", "Seraphine", row = 3, col = 0, isCarry = true),
            JccCompUnit("2", "内瑟斯", "Nasus", row = 0, col = 3),
            JccCompUnit("3", "蕾欧娜", "Leona", row = 0, col = 1),
            JccCompUnit("4", "蔚", "Vi", row = 0, col = 4),
        ),
        traits = listOf(JccName("护卫", "Vệ Sĩ")),
        augments = listOf(
            JccCompAugment("升级咯！", "Thăng Cấp!", pickRate = 7.7, pickCount = 1399),
            JccCompAugment("投资+", "Đầu Tư+", pickRate = 4.6, pickCount = 849),
        ),
    )

    private val compB = JccComp(
        id = "b",
        name = "爵士凯尔",
        nameVi = "Jazz Kayle",
        tier = "S",
        units = listOf(
            JccCompUnit("5", "凯尔", "Kayle", row = 3, col = 6, isCarry = true),
            JccCompUnit("6", "梅尔", "Mel", row = 3, col = 1),
        ),
        traits = listOf(JccName("爵士乐", "Nhạc Jazz")),
        augments = listOf(JccCompAugment("四喜临门", "May Mắn Nhân Bốn", pickRate = 6.0, pickCount = 300)),
    )

    private val snapshot = JccMetaSnapshot(
        comps = listOf(compA, compB),
        augments = listOf(
            JccAugment("1", "升级咯！", "Thăng Cấp!", avgPlacement = 4.0, top4Rate = 60.0, winRate = 15.0, sampleCount = 1000),
            JccAugment("2", "投资+", "Đầu Tư+", avgPlacement = 4.8, top4Rate = 45.0, winRate = 10.0, sampleCount = 800),
            JccAugment(
                "3",
                "四喜临门",
                "May Mắn Nhân Bốn",
                avgPlacement = 4.2,
                top4Rate = 58.0,
                winRate = 14.0,
                sampleCount = 1200,
                roundStats = listOf(JccAugmentRound("2-1", 3.5, 66.0, 20.0, 500)),
            ),
            JccAugment("4", "弱者标记", "Dấu Ấn Kẻ Yếu", avgPlacement = 5.0, top4Rate = 40.0, winRate = 8.0, sampleCount = 500),
        ),
    )

    private fun blocks(): List<LiveOcrBlock> = listOf(
        LiveOcrBlock("2-1", RectI(0, 0, 40, 20)),
        LiveOcrBlock("升级咯！", RectI(100, 200, 220, 240)),
        LiveOcrBlock("四喜临门", RectI(300, 200, 420, 240)),
        LiveOcrBlock("投资+", RectI(500, 200, 600, 240)),
        LiveOcrBlock("弱者标记", RectI(700, 200, 820, 240)),
        LiveOcrBlock("萨勒芬妮", RectI(100, 600, 220, 640)),
        LiveOcrBlock("内瑟斯", RectI(300, 600, 420, 640)),
        LiveOcrBlock("凯尔", RectI(500, 600, 600, 640)),
        LiveOcrBlock("护卫", RectI(100, 100, 180, 130)),
        LiveOcrBlock("蔚", RectI(400, 100, 430, 130)),
        LiveOcrBlock("设置", RectI(700, 100, 760, 130)),
    )

    @Test
    fun `detects units traits augments and stage from ocr blocks`() {
        val analyzer = JccScreenAnalyzer(snapshot)
        val result = analyzer.analyze(blocks(), selectedCompId = "a")
        assertEquals("2-1", result.stageLabel)
        assertEquals(compA, result.selectedComp)
        assertTrue(result.detectedAugments.map { it.name }.containsAll(listOf("升级咯！", "四喜临门", "投资+", "弱者标记")))
        assertTrue(result.detectedUnits.map { it.name }.containsAll(listOf("萨勒芬妮", "内瑟斯", "凯尔", "蔚")))
        assertTrue(result.detectedTraits.any { it.name == "护卫" })
        assertEquals(listOf("萨勒芬妮", "内瑟斯", "蔚"), result.detectedCompUnits.map { it.name })
        assertEquals(listOf("蕾欧娜"), result.missingCompUnits.map { it.name })
        assertEquals(RectI(100, 600, 220, 640), result.detectedCompUnits.first().box)
        assertTrue(result.statusText.contains("lõi"))
    }

    @Test
    fun `augment choices rank comp recommendations first`() {
        val analyzer = JccScreenAnalyzer(snapshot)
        val result = analyzer.analyze(blocks(), selectedCompId = "a")
        val choices = result.augmentChoices
        assertEquals(4, choices.size)
        assertEquals(listOf("升级咯！", "投资+"), choices.take(2).map { it.augmentName })
        assertEquals(JccPickLevel.FIRST, choices[0].level)
        assertEquals(JccPickLevel.GOOD, choices[1].level)
        assertEquals(JccPickLevel.SITUATIONAL, choices[2].level)
        assertTrue(choices[0].reason.contains("Lõi ưu tiên"))
        val four = choices.first { it.augmentName == "四喜临门" }
        assertEquals(3.5, JccAdvice.scoreAugment("四喜临门", compA, snapshot, "2-1").globalAvg!!, 0.001)
        assertTrue(four.reason.contains("2-1"))

        val forB = analyzer.analyze(blocks(), selectedCompId = "b")
        assertEquals("四喜临门", forB.augmentChoices.first().augmentName)
        assertEquals(JccPickLevel.FIRST, forB.augmentChoices.first().level)
    }

    @Test
    fun `suggests comps from detected units traits and augments`() {
        val analyzer = JccScreenAnalyzer(snapshot)
        val result = analyzer.analyze(blocks(), selectedCompId = "a")
        assertTrue(result.suggestedComps.isNotEmpty())
        assertEquals("a", result.suggestedComps.first().id)
        assertTrue(result.suggestedComps.any { it.id == "b" })

        val empty = analyzer.analyze(listOf(LiveOcrBlock("完全无关的文字", RectI(0, 0, 100, 30))), selectedCompId = "a")
        assertTrue(empty.detectedUnits.isEmpty())
        assertTrue(empty.detectedAugments.isEmpty())
        assertTrue(empty.suggestedComps.isEmpty())
        assertTrue(empty.statusText.startsWith("Đang quan sát"))
    }

    @Test
    fun `short names only match exact blocks and long paragraphs do not false match`() {
        val analyzer = JccScreenAnalyzer(snapshot)
        val result = analyzer.analyze(
            listOf(
                LiveOcrBlock("蔚蓝星球", RectI(0, 0, 100, 30)),
                LiveOcrBlock("欢迎来到金铲铲之战，这里有很多很多文字介绍装备和羁绊效果", RectI(0, 40, 400, 80)),
            ),
            selectedCompId = "a",
        )
        assertFalse(result.detectedUnits.any { it.name == "蔚" })
        assertTrue(result.detectedAugments.isEmpty())
    }

    @Test
    fun `detects comp champions in shop separately from board and reads refresh and gold`() {
        val analyzer = JccScreenAnalyzer(snapshot)
        val blocks = listOf(
            LiveOcrBlock("2-1", RectI(10, 10, 60, 30)),
            LiveOcrBlock("萨勒芬妮", RectI(400, 300, 520, 340)),
            LiveOcrBlock("内瑟斯", RectI(800, 320, 920, 360)),
            LiveOcrBlock("蕾欧娜", RectI(400, 520, 520, 560)),
            LiveOcrBlock("刷新", RectI(1380, 560, 1460, 600)),
            LiveOcrBlock("15", RectI(1400, 620, 1450, 660)),
        )
        val result = analyzer.analyze(
            blocks = blocks,
            selectedCompId = "a",
            frameWidth = 1600,
            frameHeight = 720,
        )
        assertEquals(listOf("萨勒芬妮", "内瑟斯"), result.shopOffers.map { it.name })
        assertEquals(listOf("蕾欧娜"), result.detectedUnits.map { it.name })
        assertEquals(listOf("蕾欧娜"), result.detectedCompUnits.map { it.name })
        assertTrue(result.missingCompUnits.map { it.name }.containsAll(listOf("萨勒芬妮", "内瑟斯", "蔚")))
        assertTrue(result.shopVisible)
        assertEquals(15, result.shopGold)
        assertEquals(RectI(1380, 560, 1460, 600), result.refreshBox)
        assertTrue(result.statusText.contains("Shop"))
        assertTrue(result.shopOffers.first().isCarry)
        assertFalse(result.isAugmentScreen)
    }

    @Test
    fun `fuzzy augment matching tolerates one misread character and keeps all choices`() {
        val analyzer = JccScreenAnalyzer(snapshot)
        val result = analyzer.analyze(
            listOf(
                LiveOcrBlock("升及咯", RectI(100, 200, 220, 240)),
                LiveOcrBlock("投资＋", RectI(300, 200, 420, 240)),
                LiveOcrBlock("四喜临门", RectI(500, 200, 620, 240)),
            ),
            selectedCompId = "a",
        )
        assertEquals(setOf("升级咯！", "投资+", "四喜临门"), result.detectedAugments.map { it.name }.toSet())
        assertEquals(3, result.augmentChoices.size)
        assertTrue(result.isAugmentScreen)
        assertEquals(JccPickLevel.SITUATIONAL, result.augmentChoices.last().level)
    }

    @Test
    fun `augment matching tolerates dropped exclamation and full-width plus`() {
        val analyzer = JccScreenAnalyzer(snapshot)
        val result = analyzer.analyze(
            listOf(
                LiveOcrBlock("升级咯", RectI(100, 200, 220, 240)),
                LiveOcrBlock("投资＋", RectI(300, 200, 420, 240)),
            ),
            selectedCompId = "a",
        )
        assertEquals(setOf("升级咯！", "投资+"), result.detectedAugments.map { it.name }.toSet())
        assertEquals(2, result.augmentChoices.size)
        assertEquals("升级咯！", result.augmentChoices.first().augmentName)
    }
}
