package com.manhwatranslate.jcc

import com.manhwatranslate.core.geometry.RectI
import kotlinx.serialization.Serializable

/** A Chinese game term and, when CommunityDragon knows it, the official Vietnamese name. */
@Serializable
data class JccName(
    val zh: String,
    val vi: String = "",
    val components: List<String> = emptyList(),
) {
    val display: String get() = vi.ifBlank { zh }
    val recipe: String get() = components.joinToString(" + ")
}

@Serializable
data class JccCompUnit(
    val id: String = "",
    val name: String,
    val nameVi: String = "",
    val iconUrl: String = "",
    val iconAsset: String = "",
    val cost: Int = 0,
    val isCarry: Boolean = false,
    val isSubCarry: Boolean = false,
    val isCore: Boolean = false,
    val stars: Int = 2,
    val row: Int = -1,
    val col: Int = -1,
    val items: List<JccName> = emptyList(),
) {
    val display: String get() = nameVi.ifBlank { name }
}

@Serializable
data class JccCompAugment(
    val name: String,
    val nameVi: String = "",
    val pickRate: Double = 0.0,
    val pickCount: Int = 0,
) {
    val display: String get() = nameVi.ifBlank { name }
}

@Serializable
data class JccTip(
    val stage: String,
    val text: String,
    val textVi: String = "",
)

@Serializable
data class JccComp(
    val id: String,
    val name: String,
    val nameVi: String = "",
    val tier: String = "B",
    val avgPlacement: Double = 4.5,
    /** Percentage in 0..100, matching the public meta site's numbers. */
    val top4Rate: Double = 0.0,
    /** Percentage in 0..100. */
    val winRate: Double = 0.0,
    val pickRate: Double = 0.0,
    val sampleCount: Int = 0,
    val units: List<JccCompUnit> = emptyList(),
    val traits: List<JccName> = emptyList(),
    val augments: List<JccCompAugment> = emptyList(),
    val tips: List<JccTip> = emptyList(),
    val gameCode: String = "",
    val source: String = "",
    val difficulty: String = "",
    val style: String = "",
) {
    val displayName: String get() = nameVi.ifBlank { name }

    fun unitNamed(name: String): JccCompUnit? {
        val key = JccText.normalize(name)
        return units.firstOrNull {
            JccText.normalize(it.name) == key || JccText.normalize(it.nameVi) == key
        }
    }
}

@Serializable
data class JccAugmentRound(
    val label: String,
    val avgPlacement: Double,
    val top4Rate: Double = 0.0,
    val winRate: Double = 0.0,
    val sampleCount: Int = 0,
)

@Serializable
data class JccAugment(
    val id: String = "",
    val name: String,
    val nameVi: String = "",
    val avgPlacement: Double? = null,
    val top4Rate: Double? = null,
    val winRate: Double? = null,
    val sampleCount: Int = 0,
    val roundStats: List<JccAugmentRound> = emptyList(),
) {
    val display: String get() = nameVi.ifBlank { name }
}

@Serializable
data class JccMetaSnapshot(
    val schema: Int = 1,
    val season: Int = 19,
    val patch: String = "",
    val updatedAt: String = "",
    val fetchedAt: Long = 0L,
    val source: String = "",
    val comps: List<JccComp> = emptyList(),
    val augments: List<JccAugment> = emptyList(),
) {
    fun comp(id: String?): JccComp? =
        id?.let { wanted -> comps.firstOrNull { it.id == wanted } }
}

enum class JccMetaPhase {
    LOADING,
    READY,
    REFRESHING,
    ERROR,
}

data class JccMetaState(
    val phase: JccMetaPhase = JccMetaPhase.LOADING,
    val snapshot: JccMetaSnapshot? = null,
    val refreshing: Boolean = false,
    val error: String? = null,
    val lastAttemptAt: Long = 0L,
)

data class JccShopOffer(
    val name: String,
    val nameVi: String = "",
    val box: RectI,
    val slot: Int = -1,
    val isCarry: Boolean = false,
    val isSubCarry: Boolean = false,
    val isCore: Boolean = false,
    val cost: Int = 0,
) {
    val display: String get() = nameVi.ifBlank { name }
    val priority: Int get() = when {
        isCarry -> 0
        isSubCarry -> 1
        isCore -> 2
        else -> 3
    }
    val roleLabel: String get() = when {
        isCarry -> "chủ lực"
        isSubCarry -> "chủ lực phụ"
        isCore -> "core"
        else -> ""
    }
}

data class JccOcrMatch(
    val name: String,
    val nameVi: String,
    val box: RectI,
    val text: String,
) {
    val display: String get() = nameVi.ifBlank { name }
}

enum class JccPickLevel {
    FIRST,
    GOOD,
    SITUATIONAL,
}

data class JccAugmentChoice(
    val augmentName: String,
    val augmentNameVi: String,
    val box: RectI,
    val rank: Int,
    val level: JccPickLevel,
    val score: Double,
    val reason: String,
) {
    val display: String get() = augmentNameVi.ifBlank { augmentName }
}

data class JccInMatchAnalysis(
    val selectedComp: JccComp? = null,
    val detectedUnits: List<JccOcrMatch> = emptyList(),
    val detectedCompUnits: List<JccOcrMatch> = emptyList(),
    val missingCompUnits: List<JccCompUnit> = emptyList(),
    val detectedTraits: List<JccOcrMatch> = emptyList(),
    val detectedAugments: List<JccOcrMatch> = emptyList(),
    val augmentChoices: List<JccAugmentChoice> = emptyList(),
    val suggestedComps: List<JccComp> = emptyList(),
    val stageLabel: String? = null,
    val shopOffers: List<JccShopOffer> = emptyList(),
    val shopVisible: Boolean = false,
    val shopGold: Int? = null,
    val refreshBox: RectI? = null,
    val isAugmentScreen: Boolean = false,
    val statusText: String = "",
) {
    companion object {
        val Empty = JccInMatchAnalysis(statusText = "Đang quan sát màn hình game…")
    }
}

/** Pure text helpers shared by OCR matching, advice and tests. */
object JccText {
    private val spacesAndDots = Regex("[\\s·•・]+")

    /**
     * Normalization for OCR/name matching: whitespace and middle dots disappear, Latin case is
     * folded. Punctuation such as '+' stays because TFT augment tiers use it (Đầu Tư vs Đầu Tư+).
     */
    fun normalize(raw: String): String =
        raw.replace(spacesAndDots, "")
            .replace('＋', '+')
            .lowercase()
            .trimEnd('!', '！')

    /** A slightly looser key for dictionary lookup where OCR may drop trailing punctuation. */
    fun dictionaryKey(raw: String): String =
        normalize(raw).trimEnd('.', '!', '?', ':', ';', ',', '，', '。', '！', '？')

    fun statLine(comp: JccComp): String = buildString {
        append("TB hạng ").append(String.format(java.util.Locale.US, "%.2f", comp.avgPlacement))
        append(" • Top4 ").append(String.format(java.util.Locale.US, "%.1f", comp.top4Rate)).append('%')
        append(" • Thắng ").append(String.format(java.util.Locale.US, "%.1f", comp.winRate)).append('%')
        if (comp.sampleCount > 0) append(" • ").append(comp.sampleCount).append(" mẫu")
    }
}

/** Name lookup built from CommunityDragon's zh_cn/vi_vn TFT catalogs bundled in assets. */
class JccNameDictionary(
    private val maps: Map<JccNameKind, Map<String, String>>,
    private val recipes: Map<String, List<String>> = emptyMap(),
) {
    private val recipeIndex: Map<String, List<String>> = buildMap {
        for ((zh, components) in recipes) {
            if (components.isEmpty()) continue
            putIfAbsent(zh, components)
            putIfAbsent(JccText.normalize(zh), components)
            putIfAbsent(JccText.dictionaryKey(zh), components)
        }
    }
    private val normalized: Map<JccNameKind, Map<String, String>> = maps.mapValues { (_, map) ->
        HashMap<String, String>(map.size * 2).apply {
            for ((zh, vi) in map) {
                if (vi.isNotBlank()) {
                    putIfAbsent(JccText.normalize(zh), vi)
                    putIfAbsent(JccText.dictionaryKey(zh), vi)
                }
            }
        }
    }

    fun vi(kind: JccNameKind, zh: String): String {
        val map = maps[kind] ?: return ""
        map[zh]?.takeIf { it.isNotBlank() }?.let { return it }
        val index = normalized[kind] ?: return ""
        return index[JccText.normalize(zh)] ?: index[JccText.dictionaryKey(zh)] ?: ""
    }

    fun named(kind: JccNameKind, zh: String): JccName = JccName(zh, vi(kind, zh))

    fun recipe(zh: String): List<String> =
        recipes[zh] ?: recipeIndex[JccText.normalize(zh)] ?: recipeIndex[JccText.dictionaryKey(zh)] ?: emptyList()

    /** Replaces known champion/trait names inside a Chinese comp title with Vietnamese. */
    fun heuristicCompName(name: String): String {
        var out = name
        val terms = buildList {
            for (kind in listOf(JccNameKind.CHAMPION, JccNameKind.TRAIT)) {
                for ((zh, vi) in maps[kind].orEmpty()) {
                    if (zh.length >= 2 && vi.isNotBlank()) add(zh to vi)
                }
            }
        }.sortedByDescending { it.first.length }
        for ((zh, vi) in terms) {
            if (zh in out) out = out.replace(zh, " $vi ")
        }
        out = out.replace(Regex("\\s+"), " ").trim()
        return if (out.isNotBlank() && out != name) out else ""
    }

    companion object {
        val Empty = JccNameDictionary(emptyMap())
    }
}

enum class JccNameKind(val jsonKey: String) {
    CHAMPION("champions"),
    TRAIT("traits"),
    ITEM("items"),
    AUGMENT("augments"),
}
