package com.manhwatranslate.core.erase

/** Separable binary morphology on row-major byte masks (1 = set). */
object Morphology {

    fun dilate(mask: ByteArray, width: Int, height: Int, radius: Int) {
        if (radius <= 0) return
        horizontalMax(mask, width, height, radius)
        verticalMax(mask, width, height, radius)
    }

    /**
     * Circular/octagonal dilation: rounds off the 90-degree corners of square dilation so
     * curved glyph strokes do not unnecessarily eat into nearby bubble outlines or artwork.
     */
    fun dilateOctagonal(mask: ByteArray, width: Int, height: Int, radius: Int) {
        if (radius <= 0) return
        if (radius == 1) {
            dilate(mask, width, height, 1)
            return
        }
        val source = mask.copyOf()
        val r2 = radius * radius + 1
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (source[y * width + x].toInt() != 0) continue
                var hit = false
                val yFrom = maxOf(0, y - radius)
                val yTo = minOf(height - 1, y + radius)
                val xFrom = maxOf(0, x - radius)
                val xTo = minOf(width - 1, x + radius)
                var ny = yFrom
                while (ny <= yTo && !hit) {
                    val dy = ny - y
                    val dy2 = dy * dy
                    val rowOffset = ny * width
                    var nx = xFrom
                    while (nx <= xTo) {
                        val dx = nx - x
                        if (dx * dx + dy2 <= r2 && source[rowOffset + nx].toInt() != 0) {
                            hit = true
                            break
                        }
                        nx++
                    }
                    ny++
                }
                if (hit) mask[y * width + x] = 1
            }
        }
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
