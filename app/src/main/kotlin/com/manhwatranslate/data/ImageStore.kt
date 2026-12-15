package com.manhwatranslate.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.manhwatranslate.core.image.ArgbImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

class ImageStore(private val context: Context) {

    private val writeLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()

    companion object {
        /** Pixel budget for a page held in memory; the pipeline slices taller pages anyway. */
        const val DEFAULT_MAX_PIXELS = 24_000_000
    }

    suspend fun import(uri: Uri, maxPixels: Int): ArgbImage = withContext(Dispatchers.IO) {
        decodeScaled(uri, maxPixels)
    }

    /** Decodes an image already in memory (for example a page received from the web reader). */
    fun decodeBytes(bytes: ByteArray, maxPixels: Int = DEFAULT_MAX_PIXELS): ArgbImage {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth > 0 && bounds.outHeight > 0 &&
            bounds.outWidth.toLong() * bounds.outHeight.toLong() / (sample.toLong() * sample) > maxPixels
        ) {
            sample *= 2
        }
        var attempt = sample
        while (attempt <= sample * 8) {
            val bitmap = BitmapFactory.decodeByteArray(
                bytes,
                0,
                bytes.size,
                BitmapFactory.Options().apply { inSampleSize = attempt },
            )
            if (bitmap != null) return decodeBitmapToArgb(bitmap)
            attempt *= 2
        }
        throw IOException("Không đọc được ảnh")
    }

    /**
     * Decodes only the band of [file] that a card of [aspect] shows, at [targetWidth]: a tall
     * strip is read with [BitmapRegionDecoder] instead of decoded whole, so rebuilding a 720 px
     * cover for an 11 MP page costs a 720x973 buffer rather than the page itself.
     */
    fun decodeFileCover(file: File, targetWidth: Int, aspect: Float): ArgbImage {
        if (!file.isFile || file.length() == 0L) throw IOException("Không đọc được ảnh")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0) throw IOException("Không đọc được ảnh")
        val outWidth = minOf(width, targetWidth)
        val outHeight = (outWidth / aspect).toInt().coerceAtLeast(1)
        if (height <= outHeight) {
            return decodeFileWidth(file, outWidth)
        }
        val bandHeight = (outHeight.toLong() * width / outWidth).toInt().coerceIn(1, height)
        val top = (height - bandHeight) / 2
        var sample = 1
        while (width / (sample * 2) >= outWidth) sample *= 2
        @Suppress("DEPRECATION")
        val decoder = BitmapRegionDecoder.newInstance(file.absolutePath, false)
            ?: throw IOException("Không đọc được ảnh")
        val bitmap = try {
            decoder.decodeRegion(
                android.graphics.Rect(0, top, width, top + bandHeight),
                BitmapFactory.Options().apply { inSampleSize = sample },
            )
        } finally {
            decoder.recycle()
        } ?: throw IOException("Không đọc được ảnh")
        val band = decodeBitmapToArgb(bitmap)
        if (band.width == outWidth && band.height == outHeight) return band
        return com.manhwatranslate.core.image.ImageResampler.resize(band, outWidth, outHeight)
    }

    /**
     * Decodes [file] at exactly [targetWidth] (preserving aspect), for a thumbnail rewrite: the
     * decoder samples during the decode, so a 12 MP strip costs a 720 px buffer instead of the
     * whole page and the old 360 px thumbnails can be rebuilt without the page's memory.
     */
    fun decodeFileWidth(file: File, targetWidth: Int): ArgbImage {
        if (!file.isFile || file.length() == 0L) throw IOException("Không đọc được ảnh")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = false
                if (info.size.width > targetWidth && targetWidth > 0) {
                    val height = (info.size.height.toLong() * targetWidth / info.size.width)
                        .toInt()
                        .coerceAtLeast(1)
                    decoder.setTargetSize(targetWidth, height)
                }
            }
            return decodeBitmapToArgb(bitmap)
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        while (bounds.outWidth > 0 && bounds.outWidth / (sample * 2) >= targetWidth) sample *= 2
        val bitmap = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: throw IOException("Không đọc được ảnh")
        if (bitmap.width == targetWidth) return decodeBitmapToArgb(bitmap)
        val height = (bitmap.height.toLong() * targetWidth / bitmap.width).toInt().coerceAtLeast(1)
        val scaled = com.manhwatranslate.core.image.ImageResampler.resize(
            decodeBitmapToArgb(bitmap),
            targetWidth,
            height,
        )
        bitmap.recycle()
        return scaled
    }

    fun decodeFile(file: File, maxPixels: Int = DEFAULT_MAX_PIXELS): ArgbImage {
        if (!file.isFile || file.length() == 0L) throw IOException("Không đọc được ảnh")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        while (bounds.outWidth > 0 && bounds.outHeight > 0 &&
            bounds.outWidth.toLong() * bounds.outHeight.toLong() / (sample.toLong() * sample) > maxPixels
        ) {
            sample *= 2
        }
        // BitmapFactory answers null instead of throwing when the allocation does not fit, so a
        // tall webtoon page used to fail with "Không đọc được ảnh" on a phone that simply had no
        // room for it at that size. Halving the sample keeps the page readable instead.
        var attempt = sample
        while (attempt <= sample * 8) {
            val options = BitmapFactory.Options().apply { inSampleSize = attempt }
            val bitmap = BitmapFactory.decodeFile(file.absolutePath, options)
            if (bitmap != null) {
                return decodeBitmapToArgb(bitmap)
            }
            attempt *= 2
        }
        throw IOException("Không đọc được ảnh")
    }

    fun encodePng(image: ArgbImage, file: File) {
        encode(image, file, Bitmap.CompressFormat.PNG, 100)
    }

    fun encodeJpeg(image: ArgbImage, file: File, quality: Int = 92) {
        encode(image, file, Bitmap.CompressFormat.JPEG, quality)
    }

    /**
     * Writes through a sibling `.part` file and renames it into place.
     *
     * A compress that fails on a full disk used to leave a truncated page image behind while the
     * save still reported success, and the page then failed to open with "tệp ảnh bị hỏng". The
     * rename means a page image is either the whole previous file or the whole new one.
     */
    private fun encode(image: ArgbImage, file: File, format: Bitmap.CompressFormat, quality: Int) {
        file.parentFile?.mkdirs()
        val parent = file.parentFile
        // One temporary per write: two canvas saves can overlap (a cancelled render does not stop
        // the encode already running), and a shared name let one writer delete the file the other
        // had just finished.
        val stamp = System.nanoTime()
        val temp = if (parent != null) {
            File(parent, "${file.name}.$stamp.part")
        } else {
            File("${file.absolutePath}.$stamp.part")
        }
        val bitmap = toBitmap(image)
        try {
            val written = FileOutputStream(temp).use { output -> bitmap.compress(format, quality, output) }
            if (!written || temp.length() == 0L) {
                throw IOException("Không ghi được ảnh: bộ nhớ máy có thể đã đầy")
            }
            replace(temp, file)
        } finally {
            bitmap.recycle()
            if (temp.exists()) temp.delete()
        }
    }

    /**
     * Puts [temp] in place of [target]. Where the platform can move atomically the old file is
     * replaced in one step; the portable path takes a lock per destination so two writers cannot
     * interleave between the delete and the rename.
     */
    private fun replace(temp: File, target: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                java.nio.file.Files.move(
                    temp.toPath(),
                    target.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                )
                return
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                // Fall through to the portable path.
            }
        }
        synchronized(writeLockFor(target)) {
            if (target.exists() && !target.delete()) throw IOException("Không ghi đè được ảnh")
            if (!temp.renameTo(target)) throw IOException("Không ghi được ảnh")
        }
    }

    private fun writeLockFor(file: File): Any =
        writeLocks.computeIfAbsent(file.absolutePath) { Any() }

    fun toBitmap(image: ArgbImage): Bitmap {
        val bitmap = Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(image.pixels, 0, image.width, 0, 0, image.width, image.height)
        return bitmap
    }

    fun fromBitmap(bitmap: Bitmap): ArgbImage {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return ArgbImage(bitmap.width, bitmap.height, pixels)
    }

    /** Writes to the public gallery when allowed, otherwise to the app's own exports folder. */
    suspend fun exportToGallery(image: ArgbImage, displayName: String): Uri = withContext(Dispatchers.IO) {
        val bitmap = toBitmap(image)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = android.content.ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Manhwa Translate")
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IOException("Không tạo được mục trong thư viện ảnh")
                resolver.openOutputStream(uri)?.use { stream ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
                } ?: throw IOException("Không ghi được ảnh")
                uri
            } else {
                val directory = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    "Manhwa Translate",
                )
                directory.mkdirs()
                val file = File(directory, displayName)
                FileOutputStream(file).use { stream ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
                }
                MediaStore.Images.Media.insertImage(
                    context.contentResolver,
                    file.absolutePath,
                    displayName,
                    "Manhwa Translate",
                )?.let { Uri.parse(it) } ?: Uri.fromFile(file)
            }
        } finally {
            bitmap.recycle()
        }
    }

    suspend fun exportToCache(image: ArgbImage, fileName: String): Uri = withContext(Dispatchers.IO) {
        val directory = File(context.cacheDir, "shared").apply { mkdirs() }
        val file = File(directory, fileName)
        encodePng(image, file)
        androidx.core.content.FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
    }

    private fun decodeScaled(uri: Uri, maxPixels: Int): ArgbImage {
        val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = false
                val pixels = info.size.width.toLong() * info.size.height.toLong()
                if (pixels > maxPixels) {
                    val scale = kotlin.math.sqrt(maxPixels.toDouble() / pixels.toDouble())
                    decoder.setTargetSize(
                        (info.size.width * scale).toInt().coerceAtLeast(1),
                        (info.size.height * scale).toInt().coerceAtLeast(1),
                    )
                }
            }
        } else {
            decodeLegacy(uri, maxPixels)
        }
        return decodeBitmapToArgb(bitmap)
    }

    private fun decodeLegacy(uri: Uri, maxPixels: Int): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth.toLong() * bounds.outHeight.toLong() / (sample * sample) > maxPixels) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        } ?: throw IOException("Không đọc được ảnh")
        return applyExifRotation(uri, bitmap)
    }

    private fun applyExifRotation(uri: Uri, bitmap: Bitmap): Bitmap {
        val orientation = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (degrees == 0f) return bitmap
        val matrix = Matrix().apply { postRotate(degrees) }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated != bitmap) bitmap.recycle()
        return rotated
    }

    private fun decodeBitmapToArgb(bitmap: Bitmap): ArgbImage {
        val argb = fromBitmap(bitmap)
        bitmap.recycle()
        return argb
    }
}
