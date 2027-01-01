package com.manhwatranslate.jcc

import kotlin.math.ln

data class JccBoardPlacement(
    val row: Int,
    val col: Int,
    val unit: JccCompUnit,
    val fallback: Boolean,
)

/**
 * Turns a comp's 4x7 board into a stable grid and readable Vietnamese positioning advice.
 * Row 0 is the front line next to the opponent, row 3 is the back line.
 */
object JccBoard {
    const val ROWS = 4
    const val COLS = 7

    private val centerOut = listOf(3, 2, 4, 1, 5, 0, 6)

    fun placements(comp: JccComp): List<JccBoardPlacement> {
        val cells = arrayOfNulls<JccBoardPlacement>(ROWS * COLS)
        val occupied = BooleanArray(ROWS * COLS)
        val placed = HashSet<String>()

        for (unit in comp.units) {
            if (unit.row !in 0 until ROWS || unit.col !in 0 until COLS) continue
            val index = unit.row * COLS + unit.col
            if (occupied[index]) continue
            occupied[index] = true
            cells[index] = JccBoardPlacement(unit.row, unit.col, unit, fallback = false)
            placed += unit.name
        }

        for (unit in comp.units) {
            if (unit.name in placed) continue
            val preferredRows = if (unit.isCarry || unit.isSubCarry) {
                listOf(3, 2, 1, 0)
            } else {
                listOf(0, 1, 2, 3)
            }
            val index = preferredRows.asSequence()
                .flatMap { row -> centerOut.asSequence().map { col -> row * COLS + col } }
                .firstOrNull { !occupied[it] }
                ?: continue
            occupied[index] = true
            cells[index] = JccBoardPlacement(index / COLS, index % COLS, unit, fallback = true)
            placed += unit.name
        }

        return cells.filterNotNull().sortedWith(compareBy({ it.row }, { it.col }))
    }

    fun grid(comp: JccComp): List<List<JccCompUnit?>> {
        val result = MutableList(ROWS) { MutableList<JccCompUnit?>(COLS) { null } }
        for (placement in placements(comp)) {
            if (placement.row in 0 until ROWS && placement.col in 0 until COLS) {
                result[placement.row][placement.col] = placement.unit
            }
        }
        return result
    }

    fun placementOf(comp: JccComp, unit: JccCompUnit): JccBoardPlacement? =
        placements(comp).firstOrNull { it.unit.name == unit.name }

    fun cellLabel(row: Int, col: Int): String = "hàng ${row + 1} cột ${col + 1}"

    /** Human-readable board + item plan for the selected comp. */
    fun positioningLines(comp: JccComp): List<String> {
        val placements = placements(comp)
        if (placements.isEmpty()) return emptyList()
        val lines = ArrayList<String>()
        val front = placements.filter { it.row <= 1 }
        val back = placements.filter { it.row >= 2 }
        if (front.isNotEmpty()) {
            lines += "Hàng trước: " + front.joinToString(", ") {
                "${it.unit.display} (${it.row + 1},${it.col + 1})"
            }
        }
        if (back.isNotEmpty()) {
            lines += "Hàng sau: " + back.joinToString(", ") {
                "${it.unit.display} (${it.row + 1},${it.col + 1})"
            }
        }
        for (unit in comp.units.filter { it.isCarry || it.isSubCarry }) {
            val placement = placements.firstOrNull { it.unit.name == unit.name } ?: continue
            val role = if (unit.isCarry) "Chủ lực" else "Chủ lực phụ"
            val items = unit.items.joinToString(", ") { it.display }
            lines += buildString {
                append(role).append(' ').append(unit.display)
                append(": ").append(cellLabel(placement.row, placement.col))
                if (items.isNotBlank()) append(" • đồ: ").append(items)
            }
        }
        val itemLines = comp.units
            .filter { it.items.isNotEmpty() }
            .take(4)
            .map { unit ->
                "${unit.display} ← ${unit.items.joinToString(", ") { it.display }}"
            }
        if (itemLines.isNotEmpty()) {
            lines += "Lên đồ: " + itemLines.joinToString("; ")
        }
        lines += "Giữ đội hình theo cột dọc; đổi cột chủ lực nếu đối thủ có sát thủ nhắm vào."
        return lines
    }

    fun shortPositioning(comp: JccComp): String {
        val placements = placements(comp)
        if (placements.isEmpty()) return "Chưa có sơ đồ đặt bài cho đội hình này."
        val carries = placements.filter { it.unit.isCarry || it.unit.isSubCarry }
        val front = placements.filter { it.row <= 1 }.take(3)
        return buildString {
            if (front.isNotEmpty()) {
                append("Trước: ").append(front.joinToString(", ") { it.unit.display })
            }
            if (carries.isNotEmpty()) {
                if (isNotEmpty()) append(" • ")
                append("Sau: ").append(carries.joinToString(", ") {
                    "${it.unit.display} (${it.row + 1},${it.col + 1})"
                })
            }
        }
    }

    /** Item + component recipe plan, prioritising comp units currently seen on the board. */
    fun itemRecipeLines(comp: JccComp, boardUnitNames: Set<String> = emptySet()): List<String> {
        val boardKeys = boardUnitNames.map { JccText.normalize(it) }.toSet()
        val units = comp.units
            .filter { it.items.isNotEmpty() }
            .sortedWith(
                compareBy<JccCompUnit>(
                    {
                        val keys = listOf(JccText.normalize(it.name), JccText.normalize(it.nameVi))
                        if (keys.any { key -> key in boardKeys }) 0 else 1
                    },
                    { if (it.isCarry) 0 else if (it.isSubCarry) 1 else if (it.isCore) 2 else 3 },
                    { -it.cost },
                ),
            )
            .take(5)
        return units.map { unit ->
            val items = unit.items.joinToString("; ") { item ->
                val recipe = item.recipe
                if (recipe.isNotBlank()) "${item.display} ($recipe)" else item.display
            }
            "${unit.display}: $items"
        }
    }
}

data class JccAugmentAdvice(
    val name: String,
    val nameVi: String,
    val pickRate: Double = 0.0,
    val pickCount: Int = 0,
    val globalAvg: Double? = null,
    val globalTop4: Double? = null,
    val reason: String = "",
) {
    val display: String get() = nameVi.ifBlank { name }
}

data class JccAugmentScore(
    val score: Double,
    val reason: String,
    val compPickRate: Double? = null,
    val globalAvg: Double? = null,
    val globalTop4: Double? = null,
)

/** Ranks augments for a comp and for the three choices shown in the augment selection screen. */
object JccAdvice {
    fun augmentAdvice(
        comp: JccComp?,
        snapshot: JccMetaSnapshot,
        stage: String? = null,
        limit: Int = 5,
    ): List<JccAugmentAdvice> {
        if (comp == null) return topGlobalAugments(snapshot, stage, limit)
        val result = ArrayList<JccAugmentAdvice>()
        for (rec in comp.augments.sortedWith(compareByDescending<JccCompAugment> { it.pickRate }.thenByDescending { it.pickCount })) {
            if (result.size >= limit) break
            val global = findGlobal(snapshot, rec.name)
            val stats = statsFor(global, stage)
            val reason = when {
                rec.pickRate > 0.0 -> "Chọn ${String.format(java.util.Locale.US, "%.1f", rec.pickRate)}% trong đội hình"
                else -> "Gợi ý từ hướng dẫn đội hình"
            }
            result += JccAugmentAdvice(
                name = rec.name,
                nameVi = rec.nameVi.ifBlank { global?.nameVi.orEmpty() },
                pickRate = rec.pickRate,
                pickCount = rec.pickCount,
                globalAvg = stats?.avg,
                globalTop4 = stats?.top4,
                reason = reason,
            )
        }
        if (result.isNotEmpty()) return result
        return topGlobalAugments(snapshot, stage, limit)
    }

    fun topGlobalAugments(snapshot: JccMetaSnapshot, stage: String? = null, limit: Int = 5): List<JccAugmentAdvice> =
        snapshot.augments
            .filter { it.avgPlacement != null && it.sampleCount > 0 }
            .sortedWith(
                compareBy<JccAugment>(
                    { statsFor(it, stage)?.avg ?: 99.0 },
                    { -(statsFor(it, stage)?.top4 ?: 0.0) },
                    { -(statsFor(it, stage)?.win ?: 0.0) },
                ),
            )
            .take(limit)
            .map { augment ->
                val stats = statsFor(augment, stage)
                JccAugmentAdvice(
                    name = augment.name,
                    nameVi = augment.nameVi,
                    globalAvg = stats?.avg,
                    globalTop4 = stats?.top4,
                    reason = "Mạnh theo meta toàn cục" + (stage?.let { " ($it)" } ?: ""),
                )
            }

    fun scoreAugment(
        name: String,
        comp: JccComp?,
        snapshot: JccMetaSnapshot,
        stage: String? = null,
    ): JccAugmentScore {
        val compIndex = comp?.augments?.indexOfFirst { JccText.normalize(it.name) == JccText.normalize(name) } ?: -1
        val compRec = if (compIndex >= 0) comp?.augments?.get(compIndex) else null
        val global = findGlobal(snapshot, name)
        val stats = statsFor(global, stage)
        val globalScore = stats?.let { s ->
            (5.0 - s.avg) * 25.0 + s.top4 * 0.4 + s.win * 0.7 + ln((s.sample.coerceAtLeast(0) + 1).toDouble()) * 0.1
        } ?: 0.0

        if (compRec != null) {
            val score = 1000.0 - compIndex * 5.0 + compRec.pickRate * 10.0 + globalScore
            val reason = buildString {
                append("Lõi ưu tiên của ").append(comp?.displayName.orEmpty())
                if (compRec.pickRate > 0.0) {
                    append(" (tỷ lệ chọn ")
                    append(String.format(java.util.Locale.US, "%.1f", compRec.pickRate))
                    append("%)")
                }
            }
            return JccAugmentScore(score, reason, compRec.pickRate, stats?.avg, stats?.top4)
        }

        if (stats != null) {
            val scope = if (stage != null && stats.roundLabel == stage) " ở $stage" else ""
            val reason = buildString {
                if (comp != null) append("Không nằm trong gợi ý chính của ${comp.displayName}; ")
                append("meta toàn cục").append(scope).append(": TB hạng ")
                append(String.format(java.util.Locale.US, "%.2f", stats.avg))
                append(", Top4 ")
                append(String.format(java.util.Locale.US, "%.1f", stats.top4)).append('%')
            }
            return JccAugmentScore(globalScore, reason, null, stats.avg, stats.top4)
        }

        return JccAugmentScore(0.0, "Chưa có dữ liệu meta cho lõi này", null, null, null)
    }

    private data class Stats(
        val avg: Double,
        val top4: Double,
        val win: Double,
        val sample: Int,
        val roundLabel: String?,
    )

    private fun findGlobal(snapshot: JccMetaSnapshot, name: String): JccAugment? {
        val key = JccText.normalize(name)
        return snapshot.augments.firstOrNull { JccText.normalize(it.name) == key }
            ?: snapshot.augments.firstOrNull { JccText.dictionaryKey(it.name) == JccText.dictionaryKey(name) }
    }

    private fun statsFor(augment: JccAugment?, stage: String?): Stats? {
        if (augment == null) return null
        if (stage != null) {
            val round = augment.roundStats.firstOrNull { it.label == stage && it.sampleCount >= 20 }
            if (round != null) {
                return Stats(round.avgPlacement, round.top4Rate, round.winRate, round.sampleCount, stage)
            }
        }
        val avg = augment.avgPlacement ?: return null
        return Stats(avg, augment.top4Rate ?: 0.0, augment.winRate ?: 0.0, augment.sampleCount, null)
    }
}
