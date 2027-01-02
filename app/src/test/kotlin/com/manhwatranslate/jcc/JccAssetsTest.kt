package com.manhwatranslate.jcc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class JccAssetsTest {

    @Test
    fun `bundled meta seed has usable comps positions and augments`() {
        val file = File("src/main/assets/jcc/meta_seed.json")
        assertTrue("meta seed missing at ${file.absolutePath}", file.isFile)
        val snapshot = JccMetaParser.parseSnapshot(file.readText())
        assertEquals(1, snapshot.schema)
        assertTrue("expected at least 10 comps, got ${snapshot.comps.size}", snapshot.comps.size >= 10)
        assertTrue(snapshot.augments.size >= 200)
        assertTrue(snapshot.patch.isNotBlank())
        for (comp in snapshot.comps) {
            assertTrue("${comp.name} has too few units", comp.units.size >= 3)
            assertTrue("${comp.name} has no augments", comp.augments.isNotEmpty())
            assertTrue("${comp.name} has no tips", comp.tips.isNotEmpty())
            assertTrue(
                "${comp.name} has a unit without an icon",
                comp.units.all { it.iconUrl.startsWith("https://") },
            )
            assertTrue(
                "${comp.name} has a unit without a bundled icon asset",
                comp.units.all { it.iconAsset.isNotBlank() },
            )
            for (unit in comp.units) {
                val asset = File("src/main/assets/${unit.iconAsset}")
                assertTrue("missing bundled icon ${asset.path}", asset.isFile && asset.length() > 100)
            }
            val placements = JccBoard.placements(comp)
            assertEquals("${comp.name} placement count", comp.units.size, placements.size)
            assertTrue("${comp.name} board overflow", placements.all {
                it.row in 0 until JccBoard.ROWS && it.col in 0 until JccBoard.COLS
            })
        }
        val comp = snapshot.comps.first { it.name == "琴女17" }
        val sona = comp.units.first { it.name == "娑娜" }
        assertEquals("Sona", sona.nameVi)
        assertTrue(sona.iconUrl.endsWith("/s19/hero/s19_head_sona.png"))
        assertTrue(sona.items.isNotEmpty())
        assertTrue(sona.items.all { it.components.size == 2 })
        assertEquals("Thăng Cấp!", comp.augments.first { it.name == "升级咯！" }.nameVi)
    }

    @Test
    fun `bundled chinese to vietnamese dictionary covers current comp terms`() {
        val file = File("src/main/assets/jcc/zh_vi_names.json")
        assertTrue("name dictionary missing at ${file.absolutePath}", file.isFile)
        val dictionary = JccMetaParser.parseDictionary(file.readText())
        assertEquals("Kayle", dictionary.vi(JccNameKind.CHAMPION, "凯尔"))
        assertEquals("Seraphine", dictionary.vi(JccNameKind.CHAMPION, "萨勒芬妮"))
        assertEquals("Thăng Cấp!", dictionary.vi(JccNameKind.AUGMENT, "升级咯！"))
        assertEquals("Đầu Tư+", dictionary.vi(JccNameKind.AUGMENT, "投资+"))
        assertEquals("Vô Cực Kiếm", dictionary.vi(JccNameKind.ITEM, "无尽之刃"))
        assertEquals("Renata Glasc", dictionary.vi(JccNameKind.CHAMPION, "烈娜塔戈拉斯克"))
        assertEquals("6 Vệ Sĩ", dictionary.heuristicCompName("6护卫"))
        assertFalse(dictionary.heuristicCompName("琴女17").contains("Vệ Sĩ"))
        assertEquals(listOf("Kiếm B.F.", "Găng Đấu Tập"), dictionary.recipe("无尽之刃"))
        assertEquals(listOf("Nước Mắt Nữ Thần", "Nước Mắt Nữ Thần"), dictionary.recipe("蓝霸符"))
        assertTrue(dictionary.recipe("异兽绘卷").isEmpty())
    }
}
