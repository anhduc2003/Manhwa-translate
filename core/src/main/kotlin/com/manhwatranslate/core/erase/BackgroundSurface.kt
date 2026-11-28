package com.manhwatranslate.core.erase

import com.manhwatranslate.core.image.Colors

/**
 * A quadratic colour surface fitted through the bubble around the letters. One plane is not
 * enough for manhwa bubbles, which often carry a soft radial or diagonal gradient; the extra
 * cross and squared terms track those, and the fitted value is what the erased letters get
 * painted with so the patch matches the surrounding colour instead of a flat average.
 */
class BackgroundSurface(
    private val coefficients: FloatArray,
    private val width: Int,
    private val height: Int,
    private val minRed: Float,
    private val maxRed: Float,
    private val minGreen: Float,
    private val maxGreen: Float,
    private val minBlue: Float,
    private val maxBlue: Float,
    /** Root-mean-square residual (RGB distance) on the inlier background samples. */
    val fitError: Float = 0f,
) {
    fun redAt(x: Int, y: Int): Float = channelAt(x, y, 0).coerceIn(minRed, maxRed)

    fun greenAt(x: Int, y: Int): Float = channelAt(x, y, 1).coerceIn(minGreen, maxGreen)

    fun blueAt(x: Int, y: Int): Float = channelAt(x, y, 2).coerceIn(minBlue, maxBlue)

    fun argbAt(x: Int, y: Int): Int = Colors.opaque(
        redAt(x, y).toInt(),
        greenAt(x, y).toInt(),
        blueAt(x, y).toInt(),
    )

    private fun channelAt(x: Int, y: Int, channel: Int): Float {
        val nx = if (width > 1) (x.toFloat() / (width - 1)) * 2f - 1f else 0f
        val ny = if (height > 1) (y.toFloat() / (height - 1)) * 2f - 1f else 0f
        val offset = channel * BASIS_SIZE
        return coefficients[offset] +
            coefficients[offset + 1] * nx +
            coefficients[offset + 2] * ny +
            coefficients[offset + 3] * nx * nx +
            coefficients[offset + 4] * nx * ny +
            coefficients[offset + 5] * ny * ny
    }

    companion object {
        const val BASIS_SIZE = 6
        private const val MIN_SAMPLES = 24

        private fun basis(nx: Float, ny: Float, out: DoubleArray) {
            out[0] = 1.0
            out[1] = nx.toDouble()
            out[2] = ny.toDouble()
            out[3] = (nx * nx).toDouble()
            out[4] = (nx * ny).toDouble()
            out[5] = (ny * ny).toDouble()
        }

        /**
         * Fits through pixels where [used] is 0. Uses two-pass robust refitting so stray ink
         * fringes, bubble outlines, or contrasting outer margins inside the crop do not pull the
         * surface away from the true paper colour. Returns null when there are too few samples or
         * the system is degenerate, so callers can fall back to a plain average.
         */
        fun fit(
            pixels: IntArray,
            width: Int,
            height: Int,
            used: ByteArray,
            sampleStep: Int = 1,
        ): BackgroundSurface? {
            if (width < 3 || height < 3) return null
            val step = sampleStep.coerceAtLeast(1)
            val firstPass = fitPass(pixels, width, height, used, step) ?: return null
            val totalSamples = countSamples(width, height, used, step)
            val residuals = FloatArray(totalSamples)
            var count = 0
            for (y in 0 until height step step) {
                for (x in 0 until width step step) {
                    val index = y * width + x
                    if (used[index].toInt() != 0) continue
                    residuals[count++] = Colors.distance(pixels[index], firstPass.argbAt(x, y))
                }
            }
            if (count < MIN_SAMPLES) return firstPass

            val sorted = residuals.copyOf(count).apply { sort() }
            val median = sorted[count / 2]
            val cutoff = (median * 2.8f).coerceIn(12f, 42f)

            val inlierMask = ByteArray(pixels.size) { 1 }
            var inliers = 0
            for (y in 0 until height step step) {
                for (x in 0 until width step step) {
                    val index = y * width + x
                    if (used[index].toInt() != 0) continue
                    if (Colors.distance(pixels[index], firstPass.argbAt(x, y)) <= cutoff) {
                        inlierMask[index] = 0
                        inliers++
                    }
                }
            }

            val refined = if (inliers >= MIN_SAMPLES && inliers * 5 >= count * 2) {
                fitPass(pixels, width, height, inlierMask, step) ?: firstPass
            } else {
                firstPass
            }
            val error = computeRmsError(pixels, width, height, used, step, refined)
            return BackgroundSurface(
                coefficients = refined.coefficients,
                width = width,
                height = height,
                minRed = refined.minRed,
                maxRed = refined.maxRed,
                minGreen = refined.minGreen,
                maxGreen = refined.maxGreen,
                minBlue = refined.minBlue,
                maxBlue = refined.maxBlue,
                fitError = error,
            )
        }

        private fun countSamples(width: Int, height: Int, used: ByteArray, step: Int): Int {
            var count = 0
            for (y in 0 until height step step) {
                for (x in 0 until width step step) {
                    if (used[y * width + x].toInt() == 0) count++
                }
            }
            return count
        }

        private fun computeRmsError(
            pixels: IntArray,
            width: Int,
            height: Int,
            used: ByteArray,
            step: Int,
            surface: BackgroundSurface,
        ): Float {
            var sumSq = 0.0
            var count = 0
            for (y in 0 until height step step) {
                for (x in 0 until width step step) {
                    val index = y * width + x
                    if (used[index].toInt() != 0) continue
                    val d = Colors.distance(pixels[index], surface.argbAt(x, y)).toDouble()
                    sumSq += d * d
                    count++
                }
            }
            return if (count == 0) 0f else kotlin.math.sqrt(sumSq / count).toFloat()
        }

        private fun fitPass(
            pixels: IntArray,
            width: Int,
            height: Int,
            used: ByteArray,
            step: Int,
        ): BackgroundSurface? {
            val normal = Array(BASIS_SIZE) { DoubleArray(BASIS_SIZE) }
            val rhs = Array(3) { DoubleArray(BASIS_SIZE) }
            val basis = DoubleArray(BASIS_SIZE)
            var samples = 0

            var minRed = Float.MAX_VALUE
            var maxRed = -Float.MAX_VALUE
            var minGreen = Float.MAX_VALUE
            var maxGreen = -Float.MAX_VALUE
            var minBlue = Float.MAX_VALUE
            var maxBlue = -Float.MAX_VALUE

            for (y in 0 until height step step) {
                val ny = (y.toFloat() / (height - 1)) * 2f - 1f
                for (x in 0 until width step step) {
                    val index = y * width + x
                    if (used[index].toInt() != 0) continue
                    val nx = (x.toFloat() / (width - 1)) * 2f - 1f
                    basis(nx, ny, basis)
                    for (row in 0 until BASIS_SIZE) {
                        val b = basis[row]
                        for (column in 0 until BASIS_SIZE) {
                            normal[row][column] += b * basis[column]
                        }
                    }
                    val pixel = pixels[index]
                    val red = Colors.red(pixel).toDouble()
                    val green = Colors.green(pixel).toDouble()
                    val blue = Colors.blue(pixel).toDouble()
                    for (k in 0 until BASIS_SIZE) {
                        val bk = basis[k]
                        rhs[0][k] += bk * red
                        rhs[1][k] += bk * green
                        rhs[2][k] += bk * blue
                    }
                    if (red < minRed) minRed = red.toFloat()
                    if (red > maxRed) maxRed = red.toFloat()
                    if (green < minGreen) minGreen = green.toFloat()
                    if (green > maxGreen) maxGreen = green.toFloat()
                    if (blue < minBlue) minBlue = blue.toFloat()
                    if (blue > maxBlue) maxBlue = blue.toFloat()
                    samples++
                }
            }
            if (samples < MIN_SAMPLES) return null

            for (index in 0 until BASIS_SIZE) normal[index][index] += 1e-3
            val solution = solve(normal, rhs) ?: return null

            return BackgroundSurface(
                coefficients = solution,
                width = width,
                height = height,
                minRed = minRed,
                maxRed = maxRed,
                minGreen = minGreen,
                maxGreen = maxGreen,
                minBlue = minBlue,
                maxBlue = maxBlue,
            )
        }

        /** Solves A·x = B for every right-hand side column using Gaussian elimination. */
        private fun solve(matrix: Array<DoubleArray>, right: Array<DoubleArray>): FloatArray? {
            val size = BASIS_SIZE
            val a = Array(size) { row -> matrix[row].copyOf() }
            val b = Array(right.size) { channel -> right[channel].copyOf() }

            for (column in 0 until size) {
                var pivot = column
                for (row in column + 1 until size) {
                    if (kotlin.math.abs(a[row][column]) > kotlin.math.abs(a[pivot][column])) pivot = row
                }
                if (kotlin.math.abs(a[pivot][column]) < 1e-9) return null
                if (pivot != column) {
                    val temp = a[pivot]
                    a[pivot] = a[column]
                    a[column] = temp
                    for (channel in b.indices) {
                        val value = b[channel][pivot]
                        b[channel][pivot] = b[channel][column]
                        b[channel][column] = value
                    }
                }
                val diagonal = a[column][column]
                for (row in column + 1 until size) {
                    val factor = a[row][column] / diagonal
                    if (factor == 0.0) continue
                    for (k in column until size) a[row][k] -= factor * a[column][k]
                    for (channel in b.indices) b[channel][row] -= factor * b[channel][column]
                }
            }

            val result = FloatArray(size * 3)
            for (channel in b.indices) {
                for (row in size - 1 downTo 0) {
                    var sum = b[channel][row]
                    for (k in row + 1 until size) sum -= a[row][k] * result[channel * size + k]
                    result[channel * size + row] = (sum / a[row][row]).toFloat()
                }
            }
            return result
        }
    }
}
