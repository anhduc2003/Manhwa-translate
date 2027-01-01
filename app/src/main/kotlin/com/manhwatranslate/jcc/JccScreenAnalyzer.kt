package com.manhwatranslate.jcc

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.live.LiveOcrBlock
import com.manhwatranslate.live.LiveScreenText

/**
 * Pure screen analysis: finds TFT champions, traits and augments in ML Kit OCR blocks, ranks the
 * three augment choices against the selected comp and suggests comps that fit what is on screen.
 * Kept free of Android APIs so it can be unit-tested on the JVM.
 */
class JccScreenAnalyzer(
    private val snapshot: JccMetaSnapshot,
    dictionary: JccNameDictionary = JccNameDictionary.Empty,
) {
    private data class Entry(val name: String, val nameVi: String, val key: String)

    private class NameIndex(entries: List<Entry>, private val maxExtra: Int) {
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
            return null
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
        augmentIndex = NameIndex(augments.values.toList(), maxExtra = 24)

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
    ): JccInMatchAnalysis {
        val units = LinkedHashMap<String, JccOcrMatch>()
        val augments = LinkedHashMap<String, JccOcrMatch>()
        val traits = LinkedHashMap<String, JccOcrMatch>()

        for (block in blocks) {
            val text = LiveScreenText.clean(block.text)
            if (text.isEmpty()) continue
            val augment = augmentIndex.find(text)
            if (augment != null) {
                keepBest(augments, augment, block)
                continue
            }
            val unit = unitIndex.find(text)
            if (unit != null) {
                keepBest(units, unit, block)
            }
            val trait = traitIndex.find(text)
            if (trait != null) {
                keepBest(traits, trait, block)
            }
        }

        val selectedComp = snapshot.comp(selectedCompId)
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
