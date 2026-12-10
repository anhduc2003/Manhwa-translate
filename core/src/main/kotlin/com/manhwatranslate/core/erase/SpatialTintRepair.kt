package com.manhwatranslate.core.erase

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import kotlin.math.floor

/**
 * Applies a conservative, spatially varying colour correction to an already-filled text mask.
 *
 * A single global tint offset can make a gradient bubble look like a flat sticker: the left and
 * right sides of the hole may have different local paper colours. This repair measures robust
 * ring-vs-fill offsets in a small grid, then smoothly interpolates those offsets across the hole.
 * It only corrects modest colour drift; large disagreements are treated as a bad fill/model result
 * and deliberately left untouched rather than being painted over with a guessed colour.
 */
internal object SpatialTintRepair {
    data class Options(
        val gridSize: Int = 3,
        val ringRadius: Int = 7,
        val minimumSamples: Int = 4,
        val maxCorrectionPerChannel: Int = 12,
        val maxAcceptedDistance: Float = 24f,
    )

    data class Report(
        val correctedPixels: Int,
        val sampledCells: Int,
        val skipped: Boolean,
    )

    private data class ChannelDelta(val red: Float, val green: Float, val blue: Float)

    fun repair(
        image: ArgbImage,
        mask: TextMask,
        options: Options = Options(),
    ): Report {
        val grid = options.gridSize.coerceIn(2, 5)
        if (mask.width < grid || mask.height < grid || mask.markedCount() == 0) {
            return Report(0, 0, true)
        }
        val size = mask.width * mask.height
        val distance = IntArray(size) { options.ringRadius + 1 }
        for (index in mask.data.indices) if (mask.data[index].toInt() != 0) distance[index] = 0
        // Manhattan distance to the nearest masked pixel.
        for (y in 0 until mask.height) {
            val row = y * mask.width
            for (x in 1 until mask.width) distance[row + x] = minOf(distance[row + x], distance[row + x - 1] + 1)
            for (x in mask.width - 2 downTo 0) distance[row + x] = minOf(distance[row + x], distance[row + x + 1] + 1)
        }
        for (x in 0 until mask.width) {
            for (y in 1 until mask.height) distance[y * mask.width + x] = minOf(distance[y * mask.width + x], distance[(y - 1) * mask.width + x] + 1)
            for (y in mask.height - 2 downTo 0) distance[y * mask.width + x] = minOf(distance[y * mask.width + x], distance[(y + 1) * mask.width + x] + 1)
        }

        val cells = grid * grid
        val ringR = Array(cells) { ArrayList<Int>() }
        val ringG = Array(cells) { ArrayList<Int>() }
        val ringB = Array(cells) { ArrayList<Int>() }
        val fillR = Array(cells) { ArrayList<Int>() }
        val fillG = Array(cells) { ArrayList<Int>() }
        val fillB = Array(cells) { ArrayList<Int>() }
        fun cell(x: Int, y: Int): Int {
            val cx = (x * grid / mask.width).coerceIn(0, grid - 1)
            val cy = (y * grid / mask.height).coerceIn(0, grid - 1)
            return cy * grid + cx
        }

        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                val index = y * mask.width + x
                val pixel = image.get(mask.left + x, mask.top + y)
                val bucket = cell(x, y)
                if (mask.data[index].toInt() != 0) {
                    fillR[bucket] += Colors.red(pixel)
                    fillG[bucket] += Colors.green(pixel)
                    fillB[bucket] += Colors.blue(pixel)
                } else if (distance[index] in 1..options.ringRadius) {
                    ringR[bucket] += Colors.red(pixel)
                    ringG[bucket] += Colors.green(pixel)
                    ringB[bucket] += Colors.blue(pixel)
                }
            }
        }

        fun median(values: MutableList<Int>): Int {
            values.sort()
            return values[values.size / 2]
        }
        fun mean(values: List<Int>): Float = values.average().toFloat()
        val deltas = arrayOfNulls<ChannelDelta>(cells)
        var sampled = 0
        for (i in 0 until cells) {
            if (ringR[i].size < options.minimumSamples || fillR[i].size < options.minimumSamples) continue
            val dr = median(ringR[i]) - mean(fillR[i])
            val dg = median(ringG[i]) - mean(fillG[i])
            val db = median(ringB[i]) - mean(fillB[i])
            val colorDistance = kotlin.math.sqrt(dr * dr + dg * dg + db * db)
            if (colorDistance > options.maxAcceptedDistance) continue
            deltas[i] = ChannelDelta(
                dr.coerceIn(-options.maxCorrectionPerChannel.toFloat(), options.maxCorrectionPerChannel.toFloat()),
                dg.coerceIn(-options.maxCorrectionPerChannel.toFloat(), options.maxCorrectionPerChannel.toFloat()),
                db.coerceIn(-options.maxCorrectionPerChannel.toFloat(), options.maxCorrectionPerChannel.toFloat()),
            )
            sampled++
        }
        if (sampled == 0) return Report(0, 0, true)

        // Empty cells inherit the nearest measured cell, preventing abrupt uncorrected islands.
        // The lookup reads a snapshot of the measured cells only: a cell that just inherited a
        // delta must not count as a measurement of its own, or a far corner's correction travels
        // across the grid and lands where the opposite corner should have applied.
        val measuredCells = (0 until cells).filter { deltas[it] != null }
        for (i in deltas.indices) {
            if (deltas[i] != null) continue
            var best = -1
            var bestDistance = Int.MAX_VALUE
            val x = i % grid
            val y = i / grid
            for (j in measuredCells) {
                val d = kotlin.math.abs(x - j % grid) + kotlin.math.abs(y - j / grid)
                if (d < bestDistance) { bestDistance = d; best = j }
            }
            if (best >= 0) deltas[i] = deltas[best]
        }

        fun interpolated(x: Int, y: Int): ChannelDelta {
            val fx = ((x + 0.5f) * grid / mask.width - 0.5f).coerceIn(0f, (grid - 1).toFloat())
            val fy = ((y + 0.5f) * grid / mask.height - 0.5f).coerceIn(0f, (grid - 1).toFloat())
            val x0 = floor(fx).toInt(); val y0 = floor(fy).toInt()
            val x1 = minOf(x0 + 1, grid - 1); val y1 = minOf(y0 + 1, grid - 1)
            val wx = fx - x0; val wy = fy - y0
            val a = deltas[y0 * grid + x0] ?: ChannelDelta(0f, 0f, 0f)
            val b = deltas[y0 * grid + x1] ?: a
            val c = deltas[y1 * grid + x0] ?: a
            val d = deltas[y1 * grid + x1] ?: b
            fun blend(select: (ChannelDelta) -> Float): Float {
                val top = select(a) + (select(b) - select(a)) * wx
                val bottom = select(c) + (select(d) - select(c)) * wx
                return top + (bottom - top) * wy
            }
            return ChannelDelta(blend { it.red }, blend { it.green }, blend { it.blue })
        }

        var corrected = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (!mask.at(x, y)) continue
                val delta = interpolated(x, y)
                if (delta.red == 0f && delta.green == 0f && delta.blue == 0f) continue
                val px = mask.left + x
                val py = mask.top + y
                val old = image.get(px, py)
                image.set(px, py, Colors.opaque(
                    (Colors.red(old) + delta.red).toInt().coerceIn(0, 255),
                    (Colors.green(old) + delta.green).toInt().coerceIn(0, 255),
                    (Colors.blue(old) + delta.blue).toInt().coerceIn(0, 255),
                ))
                corrected++
            }
        }
        return Report(corrected, sampled, false)
    }
}
