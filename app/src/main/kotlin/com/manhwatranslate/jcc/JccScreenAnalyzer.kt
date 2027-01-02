package com.manhwatranslate.jcc

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.live.LiveOcrBlock
import com.manhwatranslate.live.LiveScreenText
import kotlin.math.abs

/**
 * Pure screen analysis: finds TFT champions, traits and augments in ML Kit OCR blocks, ranks the
 * augment choices against the selected comp, detects shop champions that belong to the comp and
 * suggests comps that fit what is on screen. Kept free of Android APIs so it can be unit-tested.
 */
class JccScreenAnalyzer(
    private val snapshot: JccMetaSnapshot,
    dictionary: JccNameDictionary = JccNameDictionary.Empty,
) {
    private data class Entry(val name: String, val nameVi: String, val key: String)

    private class NameIndex(
        entries: List<Entry>,
        private val maxExtra: Int,
        private val fuzzy: Boolean = false,
    ) {
        private val sorted = entries
            .filter { it.key.isNotBlank() }
            .sortedByDescending { it.key.length }

        fun find(text: String): Entry? {
            val normalized = JccText.normalize(text)
            if (normalized.isEmpty()) return null
            for (entry in sorted) {
                val key = entry.key
                if (key.length < 2) {
                    if (normalized == key) return entry
                    continue
                }
                if (normalized.contains(key) && normalized.length <= key.length + maxExtra) {
                    return entry
                }
            }
            if (!fuzzy || normalized.length < 3) return null
            var best: Entry? = null
            var bestDistance = Int.MAX_VALUE
            for (entry in sorted) {
                val key = entry.key
                if (key.length < 3 || abs(normalized.length - key.length) > 2) continue
                val distance = editDistance(normalized, key)
                val allowed = if (key.length <= 5) 1 else 2
                if (distance <= allowed && distance < bestDistance) {
                    best = entry
                    bestDistance = distance
                }
            }
            return best
        }

        private fun editDistance(a: String, b: String): Int {
            if (a == b) return 0
            if (a.isEmpty()) return b.length
            if (b.isEmpty()) return a.length
            var previous = IntArray(b.length + 1) { it }
            var current = IntArray(b.length + 1)
            for (i in 1..a.length) {
                current[0] = i
                for (j in 1..b.length) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    current[j] = minOf(
                        previous[j] + 1,
                        current[j - 1] + 1,
                        previous[j - 1] + cost,
                    )
                }
                val swap = previous
                previous = current
                current = swap
            }
            return previous[b.length]
        }
    }

    private val unitIndex: NameIndex
    private val augmentIndex: NameIndex
    private val traitIndex: NameIndex

    init {
        val units = LinkedHashMap<String, Entry>()
        for (comp in snapshot.comps) {
            for (unit in comp.units) {
                val vi = unit.nameVi.ifBlank { dictionary.vi(JccNameKind.CHAMPION, unit.name) }
                val key = JccText.normalize(unit.name)
                units.putIfAbsent(key, Entry(unit.name, vi, key))
                if (vi.isNotBlank()) units.putIfAbsent(JccText.normalize(vi), Entry(unit.name, vi, JccText.normalize(vi)))
            }
        }
        unitIndex = NameIndex(units.values.toList(), maxExtra = 10)

        val augments = LinkedHashMap<String, Entry>()
        for (augment in snapshot.augments) {
            val vi = augment.nameVi.ifBlank { dictionary.vi(JccNameKind.AUGMENT, augment.name) }
            val key = JccText.normalize(augment.name)
            augments.putIfAbsent(key, Entry(augment.name, vi, key))
        }
        for (comp in snapshot.comps) {
            for (augment in comp.augments) {
                val vi = augment.nameVi.ifBlank { dictionary.vi(JccNameKind.AUGMENT, augment.name) }
                val key = JccText.normalize(augment.name)
                augments.putIfAbsent(key, Entry(augment.name, vi, key))
            }
        }
        augmentIndex = NameIndex(augments.values.toList(), maxExtra = 24, fuzzy = true)

        val traits = LinkedHashMap<String, Entry>()
        for (comp in snapshot.comps) {
            for (trait in comp.traits) {
                val vi = trait.vi.ifBlank { dictionary.vi(JccNameKind.TRAIT, trait.zh) }
                val key = JccText.normalize(trait.zh)
                traits.putIfAbsent(key, Entry(trait.zh, vi, key))
            }
        }
        traitIndex = NameIndex(traits.values.toList(), maxExtra = 8)
    }

    fun analyze(
        blocks: List<LiveOcrBlock>,
        selectedCompId: String?,
        stageHint: String? = null,
        frameWidth: Int = 0,
        frameHeight: Int = 0,
    ): JccInMatchAnalysis {
        val selectedComp = snapshot.comp(selectedCompId)
        val units = LinkedHashMap<String, JccOcrMatch>()
        val augments = LinkedHashMap<String, JccOcrMatch>()
        val traits = LinkedHashMap<String, JccOcrMatch>()
        val shopMap = LinkedHashMap<String, JccShopOffer>()
        var refreshBox: RectI? = null
        var shopUnitSeen = false
        val hasFrame = frameWidth > 0 && frameHeight > 0

        for (block in blocks) {
            val text = LiveScreenText.clean(block.text)
            if (text.isEmpty()) continue
            if (hasFrame && refreshBox == null && isRefreshText(text) && isBottomRight(block.box, frameWidth, frameHeight)) {
                refreshBox = block.box
            }
            val augment = augmentIndex.find(text)
            if (augment != null) {
                keepBest(augments, augment, block)
                continue
            }
            val unit = unitIndex.find(text)
            if (unit != null) {
                if (hasFrame && isShopBox(block.box, frameWidth, frameHeight)) {
                    shopUnitSeen = true
                    val compUnit = selectedComp?.units?.firstOrNull {
                        JccText.normalize(it.name) == JccText.normalize(unit.name)
                    }
                    if (compUnit != null) {
                        val slot = shopSlot(block.box, frameWidth)
                        val key = JccText.normalize(unit.name) + "#" + slot
                        val offer = JccShopOffer(
                            name = compUnit.name,
                            nameVi = compUnit.nameVi.ifBlank { unit.nameVi },
                            box = block.box,
                            slot = slot,
                            isCarry = compUnit.isCarry,
                            isSubCarry = compUnit.isSubCarry,
                            isCore = compUnit.isCore,
                            cost = compUnit.cost,
                        )
                        val previous = shopMap[key]
                        if (previous == null || block.box.area > previous.box.area) shopMap[key] = offer
                    }
                } else {
                    keepBest(units, unit, block)
                }
            }
            val trait = traitIndex.find(text)
            if (trait != null) {
                keepBest(traits, trait, block)
            }
        }

        val shopOffers = shopMap.values.sortedWith(
            compareBy<JccShopOffer>({ it.priority }, { it.slot }, { it.box.left }),
        )
        val gold = if (hasFrame) detectGold(blocks, frameWidth, frameHeight) else null
        val shopVisible = refreshBox != null || gold != null || shopOffers.isNotEmpty() || shopUnitSeen

        val detectedUnits = units.values.sortedWith(compareBy({ it.box.top }, { it.box.left }))
        val detectedAugments = augments.values.sortedWith(compareBy({ it.box.top }, { it.box.left }))
        val detectedTraits = traits.values.sortedWith(compareBy({ it.box.top }, { it.box.left }))

        val detectedUnitKeys = detectedUnits.map { JccText.normalize(it.name) }.toSet()
        val detectedCompUnits = selectedComp?.units?.filter {
            JccText.normalize(it.name) in detectedUnitKeys
        }.orEmpty()
        val missingCompUnits = selectedComp?.units?.filter {
            JccText.normalize(it.name) !in detectedUnitKeys
        }.orEmpty()

        val stageLabel = detectStage(blocks) ?: stageHint
        val stageForStats = stageLabel?.takeIf { it in setOf("2-1", "3-2", "4-2") }
        val choices = detectedAugments
            .map { match ->
                val score = JccAdvice.scoreAugment(match.name, selectedComp, snapshot, stageForStats)
                Triple(match, score, JccText.normalize(match.name))
            }
            .sortedByDescending { it.second.score }
            .take(5)
            .mapIndexed { index, (match, score, _) ->
                val level = when {
                    index == 0 -> JccPickLevel.FIRST
                    index == 1 -> JccPickLevel.GOOD
                    else -> JccPickLevel.SITUATIONAL
                }
                JccAugmentChoice(
                    augmentName = match.name,
                    augmentNameVi = match.nameVi,
                    box = match.box,
                    rank = index,
                    level = level,
                    score = score.score,
                    reason = score.reason,
                )
            }
        val isAugmentScreen = choices.size >= 2 || detectedAugments.size >= 2

        val suggestedComps = suggestComps(
            detectedUnits = detectedUnits,
            detectedTraits = detectedTraits,
            detectedAugments = detectedAugments,
        )

        val status = when {
            choices.size >= 2 && selectedComp != null ->
                "Thấy ${choices.size} lõi — ưu tiên ${choices.first().display}"
            choices.size >= 2 ->
                "Thấy ${choices.size} lõi — ưu tiên ${choices.first().display}"
            shopOffers.isNotEmpty() ->
                "Shop có ${shopOffers.size} tướng đội hình — ưu tiên ${shopOffers.first().display}"
            shopVisible && selectedComp != null ->
                "Shop không có tướng đội hình" + missingCompUnits.take(3).takeIf { it.isNotEmpty() }?.let {
                    " — cần tìm " + it.joinToString(", ") { unit -> unit.display }
                }.orEmpty()
            selectedComp != null && detectedCompUnits.isNotEmpty() ->
                "Thấy ${detectedCompUnits.size}/${selectedComp.units.size} tướng của ${selectedComp.displayName}"
            detectedUnits.isNotEmpty() ->
                "Thấy ${detectedUnits.size} tướng trên màn hình"
            choices.isNotEmpty() ->
                "Thấy lõi ${choices.first().display}"
            else -> "Đang quan sát màn hình game…"
        }

        return JccInMatchAnalysis(
            selectedComp = selectedComp,
            detectedUnits = detectedUnits,
            detectedCompUnits = detectedCompUnits.map { unit ->
                val match = detectedUnits.firstOrNull { JccText.normalize(it.name) == JccText.normalize(unit.name) }
                JccOcrMatch(
                    name = unit.name,
                    nameVi = unit.nameVi.ifBlank { match?.nameVi.orEmpty() },
                    box = match?.box ?: RectI(0, 0, 0, 0),
                    text = match?.text ?: unit.name,
                )
            }.filter { it.box.area > 0L },
            missingCompUnits = missingCompUnits,
            detectedTraits = detectedTraits,
            detectedAugments = detectedAugments,
            augmentChoices = choices,
            suggestedComps = suggestedComps,
            stageLabel = stageLabel,
            shopOffers = shopOffers,
            shopVisible = shopVisible,
            shopGold = gold,
            refreshBox = refreshBox,
            isAugmentScreen = isAugmentScreen,
            statusText = status,
        )
    }

    private fun keepBest(target: MutableMap<String, JccOcrMatch>, entry: Entry, block: LiveOcrBlock) {
        val key = JccText.normalize(entry.name)
        val match = JccOcrMatch(
            name = entry.name,
            nameVi = entry.nameVi,
            box = block.box,
            text = block.text,
        )
        val existing = target[key]
        if (existing == null || block.box.area > existing.box.area) {
            target[key] = match
        }
    }

    private fun isRefreshText(text: String): Boolean =
        text.contains("刷新") || text.contains("换一批") || text.contains("刷新商店")

    private fun isBottomRight(box: RectI, width: Int, height: Int): Boolean =
        box.centerX >= width * 0.52f && box.centerY >= height * 0.50f

    private fun isShopBox(box: RectI, width: Int, height: Int): Boolean {
        val cx = box.centerX.toFloat() / width
        val cy = box.centerY.toFloat() / height
        if (cx !in 0.08f..0.96f || cy !in 0.12f..0.62f) return false
        if (box.width > width * 0.35f || box.height > height * 0.14f) return false
        return true
    }

    private fun shopSlot(box: RectI, width: Int): Int {
        val fraction = (box.centerX.toFloat() / width).coerceIn(0f, 1f)
        val start = 0.15f
        val end = 0.92f
        val slot = ((fraction - start) / (end - start) * 5f).toInt()
        return slot.coerceIn(0, 4)
    }

    private fun detectGold(blocks: List<LiveOcrBlock>, width: Int, height: Int): Int? {
        val numbers = Regex("^\\d{1,4}$")
        return blocks
            .filter { block ->
                val cx = block.box.centerX.toFloat() / width
                val cy = block.box.centerY.toFloat() / height
                cx >= 0.72f && cy >= 0.68f && numbers.matches(block.text.trim())
            }
            .sortedWith(compareByDescending<LiveOcrBlock> { it.box.area }.thenByDescending { it.box.centerY })
            .firstOrNull()
            ?.text
            ?.trim()
            ?.toIntOrNull()
    }

    private fun suggestComps(
        detectedUnits: List<JccOcrMatch>,
        detectedTraits: List<JccOcrMatch>,
        detectedAugments: List<JccOcrMatch>,
    ): List<JccComp> {
        if (detectedUnits.isEmpty() && detectedTraits.isEmpty() && detectedAugments.isEmpty()) return emptyList()
        val unitKeys = detectedUnits.map { JccText.normalize(it.name) }.toSet()
        val traitKeys = detectedTraits.map { JccText.normalize(it.name) }.toSet()
        val augmentKeys = detectedAugments.map { JccText.normalize(it.name) }.toSet()
        return snapshot.comps
            .map { comp ->
                val unitsHit = comp.units.count { JccText.normalize(it.name) in unitKeys }
                val traitsHit = comp.traits.count { JccText.normalize(it.zh) in traitKeys }
                val augmentsHit = comp.augments.count { JccText.normalize(it.name) in augmentKeys }
                val score = unitsHit * 10 + traitsHit * 3 + augmentsHit * 12
                comp to score
            }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<JccComp, Int>> { it.second }.thenBy { it.first.avgPlacement })
            .take(3)
            .map { it.first }
    }

    private fun detectStage(blocks: List<LiveOcrBlock>): String? {
        val pattern = Regex("(?<!\\d)([1-7])\\s*[-–—]\\s*([1-7])(?!\\d)")
        for (block in blocks) {
            val match = pattern.find(block.text) ?: continue
            val label = "${match.groupValues[1]}-${match.groupValues[2]}"
            if (label in setOf("2-1", "3-2", "4-2")) return label
        }
        return null
    }
}
