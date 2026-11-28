package com.manhwatranslate.core.erase

/** Separable binary morphology on row-major byte masks (1 = set). */
object Morphology {

    fun dilate(mask: ByteArray, width: Int, height: Int, radius: Int) {
        if (radius <= 0) return
        horizontalMax(mask, width, height, radius)
        verticalMax(mask, width, height, radius)
    }

    fun erode(mask: ByteArray, width: Int, height: Int, radius: Int) {
        if (radius <= 0) return
        horizontalMin(mask, width, height, radius)
        verticalMin(mask, width, height, radius)
    }

    /** Dilation followed by erosion: fills gaps inside letters and closes broken strokes. */
    fun close(mask: ByteArray, width: Int, height: Int, radius: Int) {
        if (radius <= 0) return
        dilate(mask, width, height, radius)
        erode(mask, width, height, radius)
    }

    /**
     * Fills the holes enclosed by the mask, up to [maxArea] pixels each.
     *
     * Lettering drawn as a light fill with a dark outline is only the outline as far as a colour
     * test is concerned: the fill matches the paper, so erasing the outline leaves the word
     * standing in white. The fill is inside the outline, so it is a hole in the mask and gets
     * sealed with everything else. The area cap keeps a whole bubble interior from being filled
     * when its outline happens to join the mask.
     */
    fun fillHoles(mask: ByteArray, width: Int, height: Int, maxArea: Int) {
        if (maxArea <= 0) return
        val reached = BooleanArray(mask.size)
        val queue = IntArray(mask.size)
        var head = 0
        var tail = 0
        fun seed(index: Int) {
            if (mask[index].toInt() != 0 || reached[index]) return
            reached[index] = true
            queue[tail++] = index
        }
        for (x in 0 until width) {
            seed(x)
            seed((height - 1) * width + x)
        }
        for (y in 0 until height) {
            seed(y * width)
            seed(y * width + width - 1)
        }
        while (head < tail) {
            val index = queue[head++]
            val x = index % width
            val y = index / width
            if (x > 0) seed(index - 1)
            if (x < width - 1) seed(index + 1)
            if (y > 0) seed(index - width)
            if (y < height - 1) seed(index + width)
        }
        val hole = IntArray(mask.size)
        for (start in mask.indices) {
            if (mask[start].toInt() != 0 || reached[start] || hole[start] != 0) continue
            var holeHead = 0
            var holeTail = 0
            queue[holeTail++] = start
            hole[start] = 1
            var area = 0
            while (holeHead < holeTail) {
                val index = queue[holeHead++]
                area++
                val x = index % width
                val y = index / width
                if (x > 0) markHole(index - 1, mask, reached, hole, queue, holeTail).let { holeTail = it }
                if (x < width - 1) markHole(index + 1, mask, reached, hole, queue, holeTail).let { holeTail = it }
                if (y > 0) markHole(index - width, mask, reached, hole, queue, holeTail).let { holeTail = it }
                if (y < height - 1) markHole(index + width, mask, reached, hole, queue, holeTail).let { holeTail = it }
            }
            if (area > maxArea) continue
            for (offset in 0 until holeTail) mask[queue[offset]] = 1
        }
    }

    private fun markHole(
        index: Int,
        mask: ByteArray,
        reached: BooleanArray,
        hole: IntArray,
        queue: IntArray,
        tail: Int,
    ): Int {
        if (mask[index].toInt() != 0 || reached[index] || hole[index] != 0) return tail
        hole[index] = 1
        queue[tail] = index
        return tail + 1
    }

    fun countSet(mask: ByteArray): Int {
        var count = 0
        for (value in mask) if (value.toInt() != 0) count++
        return count
    }

    private fun horizontalMax(mask: ByteArray, width: Int, height: Int, radius: Int) {
        val row = ByteArray(width)
        for (y in 0 until height) {
            val offset = y * width
            java.lang.System.arraycopy(mask, offset, row, 0, width)
            for (x in 0 until width) {
                var value = 0
                val from = maxOf(0, x - radius)
                val to = minOf(width - 1, x + radius)
                var i = from
                while (i <= to) {
                    if (row[i].toInt() != 0) {
                        value = 1
                        break
                    }
                    i++
                }
                mask[offset + x] = value.toByte()
            }
        }
    }

    private fun verticalMax(mask: ByteArray, width: Int, height: Int, radius: Int) {
        val column = ByteArray(height)
        for (x in 0 until width) {
            for (y in 0 until height) column[y] = mask[y * width + x]
            for (y in 0 until height) {
                var value = 0
                val from = maxOf(0, y - radius)
                val to = minOf(height - 1, y + radius)
                var i = from
                while (i <= to) {
                    if (column[i].toInt() != 0) {
                        value = 1
                        break
                    }
                    i++
                }
                mask[y * width + x] = value.toByte()
            }
        }
    }

    private fun horizontalMin(mask: ByteArray, width: Int, height: Int, radius: Int) {
        val row = ByteArray(width)
        for (y in 0 until height) {
            val offset = y * width
            java.lang.System.arraycopy(mask, offset, row, 0, width)
            for (x in 0 until width) {
                var value = 1
                val from = maxOf(0, x - radius)
                val to = minOf(width - 1, x + radius)
                var i = from
                while (i <= to) {
                    if (row[i].toInt() == 0) {
                        value = 0
                        break
                    }
                    i++
                }
                mask[offset + x] = value.toByte()
            }
        }
    }

    private fun verticalMin(mask: ByteArray, width: Int, height: Int, radius: Int) {
        val column = ByteArray(height)
        for (x in 0 until width) {
            for (y in 0 until height) column[y] = mask[y * width + x]
            for (y in 0 until height) {
                var value = 1
                val from = maxOf(0, y - radius)
                val to = minOf(height - 1, y + radius)
                var i = from
                while (i <= to) {
                    if (column[i].toInt() == 0) {
                        value = 0
                        break
                    }
                    i++
                }
                mask[y * width + x] = value.toByte()
            }
        }
    }
}
