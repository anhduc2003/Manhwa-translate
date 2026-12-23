package com.manhwatranslate.web.auto

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.ImagePlan
import com.manhwatranslate.core.image.ImageResampler
import com.manhwatranslate.core.image.planImage
import com.manhwatranslate.data.ImageStore
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.roundToInt

/**
 * Decodes a tall webtoon strip under a pixel budget without throwing away its width. A page that
 * does not fit is read in row bands and each band is scaled straight into the target buffer.
 */
class AutoPageDecoder(private val imageStore: ImageStore) {

    companion object {
        private const val REGION_TILE_PIXELS = 6_000_000L
        private const val REGION_HARD_TILE_PIXELS = 12_000_000L
        private const val REGION_MIN_TILE_ROWS = 512
        private const val REGION_MAX_TILE_ROWS = 4096
    }

    fun plan(bytes: ByteArray, maxPixels: Int): ImagePlan? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        return planImage(bounds.outWidth, bounds.outHeight, maxPixels)
    }

    /** A cheap downsample used only to find quiet rows for native-width slice cuts. */
    fun decodePreview(bytes: ByteArray, sourceWidth: Int, sourceHeight: Int): ArgbImage? {
        if (sourceWidth <= 0 || sourceHeight <= 0) return null
        var sample = 1
        while ((sourceWidth + sample - 1) / sample > 160) sample *= 2
        val bitmap = runCatching {
            BitmapFactory.decodeByteArray(
                bytes,
                0,
                bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample },
            )
        }.getOrNull() ?: return null
        return try {
            imageStore.fromBitmap(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    /** Decodes one native-width row band of a tall page. */
    @Suppress("DEPRECATION")
    fun decodeSegment(bytes: ByteArray, sourceWidth: Int, top: Int, bottom: Int): ArgbImage? {
        if (sourceWidth <= 0 || bottom <= top) return null
        val decoder = runCatching {
            BitmapRegionDecoder.newInstance(bytes, 0, bytes.size, false)
        }.getOrNull() ?: return null
        try {
            val bitmap = runCatching {
                decoder.decodeRegion(
                    android.graphics.Rect(0, top, sourceWidth, bottom),
                    BitmapFactory.Options(),
                )
            }.getOrNull() ?: return null
            return try {
                if (bitmap.width == sourceWidth && bitmap.height == bottom - top) {
                    imageStore.fromBitmap(bitmap)
                } else {
                    val source = IntArray(bitmap.width * bitmap.height)
                    bitmap.getPixels(source, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                    val target = IntArray(sourceWidth * (bottom - top))
                    ImageResampler.resizeInto(
                        src = source,
                        srcWidth = bitmap.width,
                        srcHeight = bitmap.height,
                        dst = target,
                        dstWidth = sourceWidth,
                        dstHeight = bottom - top,
                    )
                    ArgbImage(sourceWidth, bottom - top, target)
                }
            } finally {
                bitmap.recycle()
            }
        } catch (error: OutOfMemoryError) {
            throw error
        } catch (error: Exception) {
            return null
        } finally {
            runCatching { decoder.recycle() }
        }
    }

    fun decode(bytes: ByteArray, plan: ImagePlan): ArgbImage? {
        if (plan.regionDecode) {
            decodeRegions(bytes, plan)?.let { return it }
        }
        return decodeWhole(bytes, plan)
    }

    private fun decodeWhole(bytes: ByteArray, plan: ImagePlan): ArgbImage? {
        val bitmap = BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            BitmapFactory.Options().apply { inSampleSize = plan.sample },
        ) ?: return null
        return try {
            if (bitmap.width == plan.width && bitmap.height == plan.height) {
                imageStore.fromBitmap(bitmap)
            } else {
                val source = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(source, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                val target = IntArray(plan.width * plan.height)
                ImageResampler.resizeInto(
                    src = source,
                    srcWidth = bitmap.width,
                    srcHeight = bitmap.height,
                    dst = target,
                    dstWidth = plan.width,
                    dstHeight = plan.height,
                )
                ArgbImage(plan.width, plan.height, target)
            }
        } finally {
            bitmap.recycle()
        }
    }

    @Suppress("DEPRECATION")
    private fun decodeRegions(bytes: ByteArray, plan: ImagePlan): ArgbImage? {
        val decoder = runCatching {
            BitmapRegionDecoder.newInstance(bytes, 0, bytes.size, false)
        }.getOrNull() ?: return null
        try {
            val tileRows = (REGION_TILE_PIXELS / plan.sourceWidth.coerceAtLeast(1))
                .toInt()
                .coerceIn(REGION_MIN_TILE_ROWS, REGION_MAX_TILE_ROWS)
            val sample = regionSample(plan, tileRows)
            val sampledWidth = (plan.sourceWidth - 1) / sample + 1
            if (sampledWidth.toLong() * tileRows > REGION_HARD_TILE_PIXELS) return null
            val target = IntArray(plan.pixels)
            val rowScale = plan.height.toDouble() / plan.sourceHeight.toDouble()
            var sourceTop = 0
            var targetTop = 0
            while (sourceTop < plan.sourceHeight && targetTop < plan.height) {
                val sourceBottom = minOf(sourceTop + tileRows * sample, plan.sourceHeight)
                val tile = runCatching {
                    decoder.decodeRegion(
                        android.graphics.Rect(0, sourceTop, plan.sourceWidth, sourceBottom),
                        BitmapFactory.Options().apply { inSampleSize = sample },
                    )
                }.getOrNull() ?: return null
                val targetBottom = if (sourceBottom >= plan.sourceHeight) {
                    plan.height
                } else {
                    (sourceBottom * rowScale).roundToInt().coerceIn(targetTop + 1, plan.height)
                }
                val rows = targetBottom - targetTop
                if (tile.width == plan.width && tile.height == rows) {
                    tile.getPixels(target, targetTop * plan.width, plan.width, 0, 0, plan.width, rows)
                } else {
                    val source = IntArray(tile.width * tile.height)
                    tile.getPixels(source, 0, tile.width, 0, 0, tile.width, tile.height)
                    ImageResampler.resizeInto(
                        src = source,
                        srcWidth = tile.width,
                        srcHeight = tile.height,
                        dst = target,
                        dstWidth = plan.width,
                        dstHeight = rows,
                        dstOffset = targetTop * plan.width,
                    )
                }
                tile.recycle()
                sourceTop = sourceBottom
                targetTop = targetBottom
            }
            if (targetTop != plan.height || sourceTop < plan.sourceHeight) return null
            return ArgbImage(plan.width, plan.height, target)
        } catch (error: OutOfMemoryError) {
            throw error
        } catch (error: Exception) {
            return null
        } finally {
            runCatching { decoder.recycle() }
        }
    }

    private fun regionSample(plan: ImagePlan, tileRows: Int): Int {
        var sample = 1
        while (true) {
            val width = (plan.sourceWidth - 1) / sample + 1
            if (width.toLong() * tileRows <= REGION_TILE_PIXELS) break
            val nextWidth = (plan.sourceWidth - 1) / (sample * 2) + 1
            if (nextWidth < plan.width) break
            sample *= 2
        }
        return sample
    }

    fun encodeJpeg(image: ArgbImage, quality: Int): ByteArray? {
        val bitmap = imageStore.toBitmap(image)
        return try {
            ByteArrayOutputStream().use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(70, 98), out)) {
                    throw IOException("Không mã hoá được ảnh")
                }
                out.toByteArray()
            }
        } catch (error: Exception) {
            null
        } finally {
            bitmap.recycle()
        }
    }
}
