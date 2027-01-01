package com.manhwatranslate.jcc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JccMetaParserTest {

    @Test
    fun `rsc pushes decode and dataj comp rows parse`() {
        val payload = "\"initialRows\":[{\"compId\":\"150\",\"name\":\"琴女17\",\"tier\":\"S\"," +
            "\"avgPlacement\":3.58,\"top4Rate\":62.57,\"topRate\":43.03,\"pickRate\":0.27,\"sampleCount\":5821," +
            "\"heroes\":[{\"id\":\"2631\",\"heroId\":\"7553\",\"heroName\":\"娑娜\",\"isCarry\":true,\"price\":5,\"position\":\"4,7\"}]," +
            "\"traits\":[{\"name\":\"爵士乐\"}]}],\"gameVersions\":[{\"setId\":19,\"gameVersion\":\"19.2d\",\"battleCount\":173665}]"
        val literal = "\"" + payload.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        val html = "self.__next_f.push([1,$literal])"
        val rsc = JccMetaParser.extractRsc(html)
        val rows = JccMetaParser.parseDataJCompRows(rsc)
        assertEquals(1, rows.size)
        val row = rows.first()
        assertEquals("150", row.compId)
        assertEquals("琴女17", row.name)
        assertEquals("S", row.tier)
        assertEquals(3.58, row.avgPlacement, 0.001)
        assertEquals(62.57, row.top4Rate, 0.001)
        assertEquals(43.03, row.winRate, 0.001)
        assertEquals(5821, row.sampleCount)
        assertEquals(1, row.heroes.size)
        assertEquals("娑娜", row.heroes.first().heroName)
        assertTrue(row.heroes.first().isCarry)
        assertEquals("4,7", row.heroes.first().position)
        assertEquals(listOf("爵士乐"), row.traits)
        val versions = JccMetaParser.parseDataJVersions(rsc)
        assertEquals(19, versions.first().setId)
        assertEquals("19.2d", versions.first().gameVersion)
    }

    @Test
    fun `dataj detail recommended hexes and hex catalog parse`() {
        val detail = "\"initialComp\":{\"compId\":\"150\",\"name\":\"琴女17\",\"gameCode\":\"【阵容码】#x#y\"," +
            "\"heroes\":[{\"heroId\":\"7553\",\"heroName\":\"娑娜\",\"isCarry\":true,\"price\":5,\"position\":\"4,7\"}]," +
            "\"traits\":[{\"name\":\"爵士乐\"}],\"equips\":[{\"heroId\":\"7553\",\"equipId\":\"2022\",\"compHeroId\":\"2631\"}]," +
            "\"avgPlacement\":3.58,\"top4Rate\":62.57,\"topRate\":43.03,\"pickRate\":0.27,\"sampleCount\":5821,\"tier\":\"S\"}," +
            "\"initialRecommendedHexes\":{\"compId\":\"150\",\"hexes\":[{\"id\":\"3008\",\"name\":\"升级咯！\",\"pickRate\":7.72,\"pickCount\":1399}]}"
        val parsed = JccMetaParser.parseDataJDetail(detail)
        assertNotNull(parsed)
        assertEquals("琴女17", parsed!!.name)
        assertEquals("【阵容码】#x#y", parsed.gameCode)
        assertEquals("2022", parsed.equips.first().equipId)
        val hexes = JccMetaParser.parseDataJRecommendedHexes(detail)
        assertEquals(1, hexes.size)
        assertEquals("升级咯！", hexes.first().name)
        assertEquals(7.72, hexes.first().pickRate, 0.001)
        assertEquals(1399, hexes.first().pickCount)

        val hexRsc = "\"initialRows\":[{\"hexId\":20855,\"name\":\"四喜临门\",\"avgPlacement\":4.9,\"top4Rate\":41.72,\"topRate\":10.51," +
            "\"sampleCount\":12432,\"roundStats\":[{\"roundLabel\":\"2-1\",\"avgPlacement\":5.37,\"top4Rate\":31.35,\"topRate\":11.35,\"sampleCount\":185}," +
            "{\"roundLabel\":\"4-2\",\"avgPlacement\":4.89,\"top4Rate\":41.88,\"topRate\":10.5,\"sampleCount\":12245}]}]"
        val rows = JccMetaParser.parseDataJHexRows(hexRsc)
        assertEquals(1, rows.size)
        assertEquals("四喜临门", rows.first().name)
        assertEquals(2, rows.first().roundStats.size)
        assertEquals("2-1", rows.first().roundStats.first().label)
        assertEquals(5.37, rows.first().roundStats.first().avgPlacement, 0.001)

        val equipRsc = "\"initialRows\":[{\"equipId\":2010,\"name\":\"鬼索的狂暴之刃\"}]"
        assertEquals("鬼索的狂暴之刃", JccMetaParser.parseDataJEquipNames(equipRsc)["2010"])
    }

    @Test
    fun `dataj gamedata hero icons map tiered ids and names to pictures`() {
        val payload = """
            {"code":200,"success":true,"data":{"hero":[
              {"id":"17553","name":"娑娜","tftHeroId":"17553","picture":"https://img.dataj.cc/images/s19/hero/s19_head_sona.png"},
              {"id":"27553","name":"娑娜","picture":"https://img.dataj.cc/images/s19/hero/s19_head_sona.png"},
              {"id":"15553","name":"蒙多医生","picture":"//img.dataj.cc/images/s19/hero/s19_head_mundo.png"},
              {"id":"15554","name":"无图","picture":""}
            ]}}
        """.trimIndent()
        val icons = JccMetaParser.parseDataJHeroIcons(payload)
        assertEquals("https://img.dataj.cc/images/s19/hero/s19_head_sona.png", icons.url("7553", "娑娜"))
        assertEquals("https://img.dataj.cc/images/s19/hero/s19_head_sona.png", icons.url("", "娑娜"))
        assertEquals("https://img.dataj.cc/images/s19/hero/s19_head_mundo.png", icons.url("5553", "蒙多医生"))
        assertEquals("", icons.url("9999", "不存在"))
        assertTrue(JccMetaParser.parseDataJHeroIcons("not json").byId.isEmpty())
    }

    @Test
    fun `datatft rank strategy and tables parse`() {
        val rank = """
            {"code":1,"message":"","data":{"updateTime":"2026-12-31T13:49:19","list":[
              {"id":16402,"title":"爵士乐凯尔","tier":"S","heroId":"919010","heros":[
                {"id":"919010","key":"DA_Kayle19","tftEquips":["DA_GuinsoosRageblade"]},
                {"id":"919083","key":"DA_Yorick19"}
              ]}
            ]}}
        """.trimIndent()
        val rows = JccMetaParser.parseDatatftRank(rank)
        assertEquals(1, rows.size)
        assertEquals(16402L, rows.first().id)
        assertEquals("爵士乐凯尔", rows.first().title)
        assertEquals("S", rows.first().tier)
        assertEquals(listOf("DA_Kayle19", "DA_Yorick19"), rows.first().heroes.map { it.key })

        val strategy = """
            {"code":1,"data":{"id":16402,"title":"爵士乐凯尔","core":"主C凯尔","open":"2-1升4","earlyDesc":"前期过渡",
            "midDesc":"4-1速8","finalDesc":"八人口成型","teamUrl":"https://jcc.datatft.com/team-builder/AAA%7Chhs19",
            "jccCode":"【阵容码】#爵士乐凯尔#x","difficulty":2,"tags":["速升8级"],"place":4.56,"top4":48.5,"won":10.3,
            "updateTime":"2026-12-24T18:42:54"}}
        """.trimIndent()
        val parsed = JccMetaParser.parseDatatftStrategy(strategy)
        assertNotNull(parsed)
        assertEquals("主C凯尔", parsed!!.core)
        assertEquals("2-1升4", parsed.open)
        assertEquals("【阵容码】#爵士乐凯尔#x", parsed.jccCode)
        assertEquals(listOf("速升8级"), parsed.tags)
        assertEquals(4.56, parsed.place!!, 0.001)

        val h5 = """
            {"heros19":[{"code":"AA","displayName":"凯尔","key":"DA_Kayle19","chessId":919010}],
             "hexs19":[[{"code":"hh","name":"升级咯！"}]]}
        """.trimIndent()
        val tables = JccMetaParser.parseDatatftTables(h5, 19)
        assertEquals("凯尔", tables.heroByCode["AA"])
        assertEquals("凯尔", tables.heroByKey["DA_Kayle19"])
        assertEquals("升级咯！", tables.hexByCode["hh"])

        val decoded = JccMetaParser.decodeTeamUrl("https://jcc.datatft.com/team-builder/AAA%7Chhs19", tables)
        assertEquals(1, decoded.cells.size)
        assertEquals("凯尔", decoded.cells.first().name)
        assertEquals(0, decoded.cells.first().row)
        assertEquals(0, decoded.cells.first().col)
        assertEquals(listOf("升级咯！"), decoded.augments)
    }

    @Test
    fun `team url decoder handles stars main marker and percent encoding`() {
        val tables = DatatftCodeTables(
            heroByCode = mapOf("AA" to "凯尔"),
            hexByCode = mapOf("hh" to "升级咯！"),
        )
        // C = board index 2 -> row 0, col 2; *3 = three stars; - = main carry marker.
        val decoded = JccMetaParser.decodeTeamUrl("https://jcc.datatft.com/team-builder/CAA*3-x%7Chh", tables)
        assertEquals(1, decoded.cells.size)
        val cell = decoded.cells.first()
        assertEquals(0, cell.row)
        assertEquals(2, cell.col)
        assertEquals(3, cell.stars)
        assertTrue(cell.isMain)
        assertEquals(listOf("升级咯！"), decoded.augments)
        assertFalse(JccMetaParser.decodeTeamUrl(null, tables).cells.isNotEmpty())
    }
}
