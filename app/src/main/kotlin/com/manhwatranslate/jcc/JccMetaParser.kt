package com.manhwatranslate.jcc

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject

data class DataJVersion(
    val setId: Int,
    val gameVersion: String,
    val battleCount: Int,
)

data class DataJHeroRow(
    val id: String = "",
    val heroId: String = "",
    val heroName: String = "",
    val isCarry: Boolean = false,
    val isSubCarry: Boolean = false,
    val isCore: Boolean = false,
    val price: Int = 0,
    val heroStarNum: Int? = null,
    val position: String? = null,
)

data class DataJHeroIcons(
    val byId: Map<String, String> = emptyMap(),
    val byName: Map<String, String> = emptyMap(),
) {
    fun url(heroId: String, name: String): String =
        byId[heroId].orEmpty().ifBlank { byName[name].orEmpty() }
}

data class DataJEquipRow(
    val heroId: String = "",
    val equipId: String = "",
    val compHeroId: String = "",
)

data class DataJTraitRow(val name: String)

data class DataJCompRow(
    val compId: String,
    val name: String,
    val tier: String,
    val avgPlacement: Double,
    val top4Rate: Double,
    val winRate: Double,
    val pickRate: Double,
    val sampleCount: Int,
    val heroes: List<DataJHeroRow> = emptyList(),
    val traits: List<String> = emptyList(),
)

data class DataJCompDetail(
    val compId: String,
    val name: String,
    val gameCode: String = "",
    val heroes: List<DataJHeroRow> = emptyList(),
    val traits: List<String> = emptyList(),
    val equips: List<DataJEquipRow> = emptyList(),
    val avgPlacement: Double = 4.5,
    val top4Rate: Double = 0.0,
    val winRate: Double = 0.0,
    val pickRate: Double = 0.0,
    val sampleCount: Int = 0,
    val tier: String = "B",
)

data class DataJRecAugment(
    val name: String,
    val pickRate: Double = 0.0,
    val pickCount: Int = 0,
)

data class DataJRoundRow(
    val label: String,
    val avgPlacement: Double,
    val top4Rate: Double = 0.0,
    val winRate: Double = 0.0,
    val sampleCount: Int = 0,
)

data class DataJHexRow(
    val hexId: String = "",
    val name: String,
    val avgPlacement: Double? = null,
    val top4Rate: Double? = null,
    val winRate: Double? = null,
    val sampleCount: Int = 0,
    val roundStats: List<DataJRoundRow> = emptyList(),
)

data class DatatftHeroRef(
    val key: String = "",
    val id: String = "",
)

data class DatatftRankRow(
    val id: Long,
    val title: String,
    val tier: String = "B",
    val heroes: List<DatatftHeroRef> = emptyList(),
)

data class DatatftStrategy(
    val id: Long = 0L,
    val title: String = "",
    val core: String = "",
    val open: String = "",
    val earlyDesc: String = "",
    val midDesc: String = "",
    val finalDesc: String = "",
    val teamUrl: String = "",
    val jccCode: String = "",
    val difficulty: String = "",
    val tags: List<String> = emptyList(),
    val updateTime: String = "",
    val place: Double? = null,
    val top4: Double? = null,
    val won: Double? = null,
    val playRate: Double? = null,
)

data class DatatftCell(
    val name: String,
    val row: Int,
    val col: Int,
    val stars: Int = 2,
    val isMain: Boolean = false,
)

data class DecodedTeam(
    val cells: List<DatatftCell> = emptyList(),
    val augments: List<String> = emptyList(),
)

data class DatatftCodeTables(
    val heroByCode: Map<String, String> = emptyMap(),
    val heroByKey: Map<String, String> = emptyMap(),
    val heroById: Map<String, String> = emptyMap(),
    val hexByCode: Map<String, String> = emptyMap(),
) {
    fun heroName(ref: DatatftHeroRef): String =
        heroByKey[ref.key] ?: heroById[ref.id] ?: ""
}

/** Parses the public dataj.cc (Next.js RSC) and jcc.datatft.com payloads without executing JS. */
object JccMetaParser {
    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    fun extractRsc(html: String): String {
        val builder = StringBuilder()
        val marker = "self.__next_f.push([1,"
        var index = 0
        while (true) {
            val start = html.indexOf(marker, index)
            if (start < 0) break
            var cursor = start + marker.length
            while (cursor < html.length && html[cursor].isWhitespace()) cursor++
            if (cursor >= html.length || html[cursor] != '"') {
                index = start + marker.length
                continue
            }
            val literalStart = cursor
            cursor++
            var escaped = false
            var closed = false
            while (cursor < html.length) {
                val ch = html[cursor]
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    closed = true
                    break
                }
                cursor++
            }
            if (!closed) break
            val literal = html.substring(literalStart, cursor + 1)
            val decoded = runCatching {
                (json.parseToJsonElement(literal) as? JsonPrimitive)?.takeIf { it.isString }?.content
            }.getOrNull()
            if (decoded != null) builder.append(decoded)
            index = cursor + 1
        }
        return builder.toString()
    }

    fun jsonAfter(rsc: String, marker: String): JsonElement? {
        val markerIndex = rsc.indexOf(marker)
        if (markerIndex < 0) return null
        var start = markerIndex + marker.length
        while (start < rsc.length && rsc[start].isWhitespace()) start++
        if (start >= rsc.length) return null
        val first = rsc[start]
        if (first != '{' && first != '[') return null
        var depth = 0
        var inString = false
        var escaped = false
        var end = -1
        for (index in start until rsc.length) {
            val ch = rsc[index]
            if (inString) {
                when {
                    escaped -> escaped = false
                    ch == '\\' -> escaped = true
                    ch == '"' -> inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                '{', '[' -> depth++
                '}', ']' -> {
                    depth--
                    if (depth == 0) {
                        end = index + 1
                        break
                    }
                }
            }
        }
        if (end < 0) return null
        return runCatching { json.parseToJsonElement(rsc.substring(start, end)) }.getOrNull()
    }

    fun parseDataJVersions(rsc: String): List<DataJVersion> =
        (jsonAfter(rsc, "\"gameVersions\":") as? JsonArray).orEmpty().mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            DataJVersion(
                setId = obj.int("setId") ?: 19,
                gameVersion = obj.string("gameVersion"),
                battleCount = obj.int("battleCount") ?: 0,
            )
        }

    fun parseDataJCompRows(rsc: String): List<DataJCompRow> =
        (jsonAfter(rsc, "\"initialRows\":") as? JsonArray).orEmpty().mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = obj.scalar("compId")
            if (id.isBlank()) return@mapNotNull null
            DataJCompRow(
                compId = id,
                name = obj.string("name").ifBlank { id },
                tier = obj.string("tier").uppercase().ifBlank { "B" },
                avgPlacement = obj.double("avgPlacement") ?: 4.5,
                top4Rate = obj.double("top4Rate") ?: 0.0,
                winRate = obj.double("topRate") ?: 0.0,
                pickRate = obj.double("pickRate") ?: 0.0,
                sampleCount = obj.int("sampleCount") ?: 0,
                heroes = parseHeroes(obj["heroes"]),
                traits = parseTraits(obj["traits"]),
            )
        }

    fun parseDataJDetail(rsc: String): DataJCompDetail? {
        val element = jsonAfter(rsc, "\"initialComp\":") ?: jsonAfter(rsc, "\"comp\":") ?: return null
        val obj = element as? JsonObject ?: return null
        val id = obj.scalar("compId")
        return DataJCompDetail(
            compId = id,
            name = obj.string("name"),
            gameCode = obj.string("gameCode"),
            heroes = parseHeroes(obj["heroes"]),
            traits = parseTraits(obj["traits"]),
            equips = parseEquips(obj["equips"]),
            avgPlacement = obj.double("avgPlacement") ?: 4.5,
            top4Rate = obj.double("top4Rate") ?: 0.0,
            winRate = obj.double("topRate") ?: 0.0,
            pickRate = obj.double("pickRate") ?: 0.0,
            sampleCount = obj.int("sampleCount") ?: 0,
            tier = obj.string("tier").uppercase().ifBlank { "B" },
        )
    }

    fun parseDataJRecommendedHexes(rsc: String): List<DataJRecAugment> {
        val obj = jsonAfter(rsc, "\"initialRecommendedHexes\":") as? JsonObject ?: return emptyList()
        return (obj["hexes"] as? JsonArray).orEmpty().mapNotNull { element ->
            val hex = element as? JsonObject ?: return@mapNotNull null
            val name = hex.string("name")
            if (name.isBlank()) return@mapNotNull null
            DataJRecAugment(
                name = name,
                pickRate = hex.double("pickRate") ?: 0.0,
                pickCount = hex.int("pickCount") ?: 0,
            )
        }
    }

    fun parseDataJHexRows(rsc: String): List<DataJHexRow> =
        (jsonAfter(rsc, "\"initialRows\":") as? JsonArray).orEmpty().mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val name = obj.string("name")
            if (name.isBlank()) return@mapNotNull null
            val rounds = (obj["roundStats"] as? JsonArray).orEmpty().mapNotNull { roundEl ->
                val round = roundEl as? JsonObject ?: return@mapNotNull null
                val label = round.string("roundLabel")
                val avg = round.double("avgPlacement") ?: return@mapNotNull null
                if (label !in setOf("2-1", "3-2", "4-2")) return@mapNotNull null
                DataJRoundRow(
                    label = label,
                    avgPlacement = avg,
                    top4Rate = round.double("top4Rate") ?: 0.0,
                    winRate = round.double("topRate") ?: 0.0,
                    sampleCount = round.int("sampleCount") ?: 0,
                )
            }
            DataJHexRow(
                hexId = obj.scalar("hexId"),
                name = name,
                avgPlacement = obj.double("avgPlacement"),
                top4Rate = obj.double("top4Rate"),
                winRate = obj.double("topRate"),
                sampleCount = obj.int("sampleCount") ?: 0,
                roundStats = rounds,
            )
        }

    fun parseDataJEquipNames(rsc: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        val rows = jsonAfter(rsc, "\"initialRows\":") as? JsonArray ?: return result
        for (element in rows) {
            val obj = element as? JsonObject ?: continue
            val id = obj.scalar("equipId")
            val name = obj.string("name")
            if (id.isNotBlank() && name.isNotBlank()) result[id] = name
        }
        return result
    }

    fun parseDataJHeroIcons(jsonText: String): DataJHeroIcons {
        val root = runCatching { json.parseToJsonElement(jsonText).jsonObject }.getOrNull() ?: return DataJHeroIcons()
        val data = root["data"] as? JsonObject ?: root
        val rows = data["hero"] as? JsonArray ?: return DataJHeroIcons()
        val idCandidates = HashMap<String, Pair<Int, String>>()
        val nameCandidates = HashMap<String, Pair<Int, String>>()
        val tierPrefix = Regex("^([1-4])(.+)$")
        fun offer(map: HashMap<String, Pair<Int, String>>, key: String, tier: Int, picture: String) {
            if (key.isBlank()) return
            val current = map[key]
            if (current == null || tier < current.first) map[key] = tier to picture
        }
        for (element in rows) {
            val hero = element as? JsonObject ?: continue
            val rawPicture = hero.string("picture").trim()
            if (rawPicture.isBlank()) continue
            val picture = when {
                rawPicture.startsWith("//") -> "https:$rawPicture"
                rawPicture.startsWith("/") -> "https://www.dataj.cc$rawPicture"
                else -> rawPicture
            }
            val fullId = hero.scalar("id")
            val match = tierPrefix.matchEntire(fullId)
            val tier = match?.groupValues?.get(1)?.toIntOrNull() ?: 9
            val restId = match?.groupValues?.get(2) ?: fullId
            offer(idCandidates, restId, tier, picture)
            offer(idCandidates, fullId, tier, picture)
            hero.scalar("tftHeroId").takeIf { it.isNotBlank() }?.let { offer(idCandidates, it, tier, picture) }
            val name = hero.string("name").trim()
            offer(nameCandidates, name, tier, picture)
        }
        return DataJHeroIcons(
            byId = idCandidates.mapValues { it.value.second },
            byName = nameCandidates.mapValues { it.value.second },
        )
    }

    fun parseDatatftRank(jsonText: String): List<DatatftRankRow> {
        val root = runCatching { json.parseToJsonElement(jsonText).jsonObject }.getOrNull() ?: return emptyList()
        val data = root["data"] as? JsonObject ?: return emptyList()
        return (data["list"] as? JsonArray).orEmpty().mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = obj.long("id") ?: return@mapNotNull null
            val heroes = (obj["heros"] as? JsonArray).orEmpty().mapNotNull { heroEl ->
                val hero = heroEl as? JsonObject ?: return@mapNotNull null
                DatatftHeroRef(key = hero.string("key"), id = hero.scalar("id"))
            }
            DatatftRankRow(
                id = id,
                title = obj.string("title"),
                tier = obj.string("tier").uppercase().ifBlank { "B" },
                heroes = heroes,
            )
        }
    }

    fun parseDatatftStrategy(jsonText: String): DatatftStrategy? {
        val root = runCatching { json.parseToJsonElement(jsonText).jsonObject }.getOrNull() ?: return null
        val data = root["data"] as? JsonObject ?: return null
        return DatatftStrategy(
            id = data.long("id") ?: 0L,
            title = data.string("title"),
            core = data.string("core"),
            open = data.string("open"),
            earlyDesc = data.string("earlyDesc"),
            midDesc = data.string("midDesc"),
            finalDesc = data.string("finalDesc"),
            teamUrl = data.string("teamUrl"),
            jccCode = data.string("jccCode"),
            difficulty = data.scalar("difficulty"),
            tags = (data["tags"] as? JsonArray).orEmpty().mapNotNull {
                (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content
            },
            updateTime = data.string("updateTime"),
            place = data.double("place"),
            top4 = data.double("top4"),
            won = data.double("won"),
            playRate = data.double("playRate"),
        )
    }

    fun parseDatatftTables(h5Json: String, season: Int): DatatftCodeTables {
        val root = runCatching { json.parseToJsonElement(h5Json).jsonObject }.getOrNull()
            ?: return DatatftCodeTables()
        val heroByCode = LinkedHashMap<String, String>()
        val heroByKey = LinkedHashMap<String, String>()
        val heroById = LinkedHashMap<String, String>()
        (root["heros$season"] as? JsonArray).orEmpty().forEach { element ->
            val hero = element as? JsonObject ?: return@forEach
            val name = hero.string("displayName").ifBlank { hero.string("name") }
            if (name.isBlank()) return@forEach
            hero.string("code").takeIf { it.isNotBlank() }?.let { heroByCode[it] = name }
            hero.string("key").takeIf { it.isNotBlank() }?.let { heroByKey[it] = name }
            hero.scalar("chessId").takeIf { it.isNotBlank() }?.let { heroById[it] = name }
        }
        val hexByCode = LinkedHashMap<String, String>()
        val hexBuckets = root["hexs$season"] as? JsonArray
        if (hexBuckets != null) {
            for (bucket in flatten(hexBuckets)) {
                val hex = bucket as? JsonObject ?: continue
                val code = hex.string("code")
                val name = hex.string("name")
                if (code.isNotBlank() && name.isNotBlank()) hexByCode[code] = name
            }
        }
        return DatatftCodeTables(heroByCode, heroByKey, heroById, hexByCode)
    }

    private fun flatten(array: JsonArray): List<JsonElement> {
        val result = ArrayList<JsonElement>()
        fun visit(element: JsonElement) {
            when (element) {
                is JsonArray -> element.forEach(::visit)
                else -> result += element
            }
        }
        visit(array)
        return result
    }

    private const val ALPHA = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
    private const val MAP_CHARS = ALPHA + "!<>" + "."
    private val teamPrefix = Regex(
        "^https?://(?:www|jcc)\\.datatft\\.com/(?:team-builder|simulator)/",
        RegexOption.IGNORE_CASE,
    )
    private val seasonSuffix = Regex("s\\d{1,2}$", RegexOption.IGNORE_CASE)

    fun decodeTeamUrl(url: String?, tables: DatatftCodeTables): DecodedTeam {
        if (url.isNullOrBlank()) return DecodedTeam()
        var token = teamPrefix.replace(url.trim(), "")
        token = percentDecode(token).replace(" ", "")
        if (token.endsWith(".")) token = token.dropLast(1)
        token = seasonSuffix.replace(token, "")
        if (token.isEmpty()) return DecodedTeam()

        val cells = ArrayList<DatatftCell>()
        val augments = ArrayList<String>()
        var i = 0
        val n = token.length
        while (i < n) {
            if (token[i] == '|') {
                i++
                while (i + 2 <= n) {
                    val name = tables.hexByCode[token.substring(i, i + 2)]
                    if (!name.isNullOrBlank() && name !in augments) augments += name
                    i += 2
                }
                break
            }
            val mapChar = token[i]
            i++
            val boardIndex = MAP_CHARS.indexOf(mapChar)
            if (boardIndex < 0 || i + 2 > n) break
            val heroCode = token.substring(i, i + 2)
            i += 2
            val name = tables.heroByCode[heroCode]

            if (i < n && token[i].isDigit()) {
                val count = token[i].digitToInt()
                i++
                repeat(count) {
                    if (i + 2 > n) return@repeat
                    i += 2
                }
            }
            if (i < n && token[i] == '~') {
                i++
                if (i < n && token[i].isDigit()) {
                    val count = token[i].digitToInt()
                    i++
                    i += count * 3
                }
            }
            var stars = 2
            if (i < n && token[i] == '*') {
                i++
                if (i < n && token[i].isDigit()) {
                    stars = token[i].digitToInt()
                    i++
                }
            }
            if (i < n && token[i] == '_') i += 3
            while (i < n && token[i] == '^') i += 2
            var isMain = false
            if (i < n && token[i] == '-') {
                i += 2
                isMain = true
            }
            if (!name.isNullOrBlank() && boardIndex in 0 until 28) {
                cells += DatatftCell(
                    name = name,
                    row = boardIndex / 7,
                    col = boardIndex % 7,
                    stars = stars,
                    isMain = isMain,
                )
            }
        }
        return DecodedTeam(cells = cells, augments = augments)
    }

    private fun percentDecode(value: String): String {
        if ('%' !in value) return value
        val bytes = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < value.length) {
            val ch = value[i]
            if (ch == '%' && i + 2 < value.length) {
                val code = value.substring(i + 1, i + 3).toIntOrNull(16)
                if (code != null) {
                    bytes.write(code)
                    i += 3
                    continue
                }
            }
            bytes.write(ch.toString().toByteArray(Charsets.UTF_8))
            i++
        }
        return bytes.toString("UTF-8")
    }

    fun parseSnapshot(text: String): JccMetaSnapshot =
        json.decodeFromString(JccMetaSnapshot.serializer(), text)

    fun parseDictionary(text: String): JccNameDictionary {
        val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: return JccNameDictionary.Empty
        val maps = LinkedHashMap<JccNameKind, Map<String, String>>()
        for (kind in JccNameKind.entries) {
            val obj = root[kind.jsonKey] as? JsonObject ?: continue
            val map = LinkedHashMap<String, String>()
            for ((key, value) in obj) {
                val vi = (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: continue
                if (vi.isNotBlank()) map[key] = vi
            }
            maps[kind] = map
        }
        val recipes = LinkedHashMap<String, List<String>>()
        val recipeObj = root["recipes"] as? JsonObject
        if (recipeObj != null) {
            for ((key, value) in recipeObj) {
                val parts = (value as? JsonArray).orEmpty().mapNotNull { part ->
                    (part as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
                }
                if (parts.isNotEmpty()) recipes[key] = parts
            }
        }
        return JccNameDictionary(maps, recipes)
    }

    private fun parseHeroes(element: JsonElement?): List<DataJHeroRow> =
        (element as? JsonArray).orEmpty().mapNotNull { heroEl ->
            val hero = heroEl as? JsonObject ?: return@mapNotNull null
            DataJHeroRow(
                id = hero.scalar("id"),
                heroId = hero.scalar("heroId"),
                heroName = hero.string("heroName"),
                isCarry = hero.bool("isCarry"),
                isSubCarry = hero.bool("isSubCarry"),
                isCore = hero.bool("isCore"),
                price = hero.int("price") ?: 0,
                heroStarNum = hero.int("heroStarNum"),
                position = hero.string("position").takeIf { it.isNotBlank() },
            )
        }

    private fun parseTraits(element: JsonElement?): List<String> =
        (element as? JsonArray).orEmpty().mapNotNull { traitEl ->
            when (traitEl) {
                is JsonObject -> traitEl.string("name").takeIf { it.isNotBlank() }
                is JsonPrimitive -> traitEl.content.takeIf { it.isNotBlank() }
                else -> null
            }
        }

    private fun parseEquips(element: JsonElement?): List<DataJEquipRow> =
        (element as? JsonArray).orEmpty().mapNotNull { equipEl ->
            val equip = equipEl as? JsonObject ?: return@mapNotNull null
            DataJEquipRow(
                heroId = equip.scalar("heroId"),
                equipId = equip.scalar("equipId"),
                compHeroId = equip.scalar("compHeroId"),
            )
        }

    private fun JsonObject.string(key: String): String =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

    private fun JsonObject.scalar(key: String): String {
        val primitive = this[key] as? JsonPrimitive ?: return ""
        if (primitive is JsonNull) return ""
        return primitive.content
    }

    private fun JsonObject.double(key: String): Double? =
        (this[key] as? JsonPrimitive)?.content?.toDoubleOrNull()

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toInt()

    private fun JsonObject.long(key: String): Long? =
        (this[key] as? JsonPrimitive)?.content?.toLongOrNull()
            ?: (this[key] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toLong()

    private fun JsonObject.bool(key: String): Boolean =
        (this[key] as? JsonPrimitive)?.booleanOrNull ?: false
}
