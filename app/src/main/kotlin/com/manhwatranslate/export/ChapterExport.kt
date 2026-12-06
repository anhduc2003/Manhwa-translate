package com.manhwatranslate.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.FileProvider
import com.manhwatranslate.core.export.ChapterIdentity
import com.manhwatranslate.core.export.ChapterZipPage
import com.manhwatranslate.core.export.ChapterZipWriter
import com.manhwatranslate.data.AppSettings
import com.manhwatranslate.data.ImageStore
import com.manhwatranslate.data.ProjectStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** A translated page waiting in the chapter draft, already encoded as the bridge's JPEG. */
data class DraftPage(val index: Int, val file: File)

/**
 * Stores translated pages on disk while a web chapter runs. Keeping them out of RAM matters:
 * a 20-strip chapter is roughly 100 MB of JPEG and the reader is also holding the next page.
 */
class ChapterDraftStore(context: Context) {

    private val root = File(context.cacheDir, "chapter-draft")

    @Synchronized
    fun reset() {
        root.deleteRecursively()
        root.mkdirs()
    }

    @Synchronized
    fun savePage(index: Int, bytes: ByteArray) {
        root.mkdirs()
        val target = File(root, "%04d.jpg".format(index + 1))
        val temp = File(root, "${target.name}.tmp")
        temp.writeBytes(bytes)
        if (target.exists()) target.delete()
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
    }

    @Synchronized
    fun pages(): List<DraftPage> = root.listFiles()
        .orEmpty()
        .filter { it.isFile && it.extension.equals("jpg", ignoreCase = true) }
        .mapNotNull { file ->
            file.nameWithoutExtension.toIntOrNull()?.let { DraftPage(it - 1, file) }
        }
        .sortedBy { it.index }

    @Synchronized
    fun clear() {
        root.deleteRecursively()
    }
}

enum class ChapterImageFormat(
    val label: String,
    val extension: String,
    val keepsOriginal: Boolean = false,
) {
    ORIGINAL_JPEG("Giữ JPEG gốc (không nén lại)", "jpg", keepsOriginal = true),
    JPEG("JPEG (chất lượng tùy chỉnh)", "jpg"),
    PNG("PNG (không mất chi tiết)", "png"),
    WEBP("WebP (nhẹ hơn)", "webp"),
}

/** Everything the export sheet can change before the ZIP is written. */
data class ChapterExportOptions(
    val identity: ChapterIdentity,
    val format: ChapterImageFormat = ChapterImageFormat.ORIGINAL_JPEG,
    val quality: Int = 95,
    val scalePercent: Int = 100,
    val includeMetadata: Boolean = true,
    val includeReadme: Boolean = true,
    val folder: String = "",
    /** Saves every page as a canvas project so it can be reopened in the 150-tool editor. */
    val saveProject: Boolean = true,
    val openInEditor: Boolean = false,
)

data class ChapterExportResult(
    val file: File,
    val uri: Uri,
    val pageCount: Int,
    val skipped: Int,
    val firstProjectPageId: String?,
)

/**
 * Converts the bridge's JPEG pages into the requested archive format, writes the ZIP and, when
 * asked, turns the pages into editable canvas projects. It never holds more than one decoded page
 * at a time.
 */
class ChapterZipExporter(
    private val context: Context,
    private val imageStore: ImageStore,
    private val projectStore: ProjectStore,
) {

    suspend fun export(
        pages: List<DraftPage>,
        options: ChapterExportOptions,
        settings: AppSettings,
    ): ChapterExportResult = withContext(Dispatchers.IO) {
        require(pages.isNotEmpty()) { "Chưa có trang nào để xuất" }
        val identity = options.identity
        val outputRoot = File(context.getExternalFilesDir(null) ?: context.cacheDir, "exports")
            .apply { mkdirs() }
        val zipFile = File(outputRoot, "${identity.fileStem}.zip")

        val archivePages = ArrayList<ChapterZipPage>(pages.size)
        val manifestPages = ArrayList<ManifestPage>(pages.size)
        var skipped = 0
        pages.forEachIndexed { position, draft ->
            val encoded = try {
                encode(draft, position, options)
            } catch (_: OutOfMemoryError) {
                null
            } catch (_: IOException) {
                null
            }
            if (encoded == null) {
                skipped++
            } else {
                archivePages += ChapterZipPage(encoded.name, encoded.bytes)
                manifestPages += encoded.manifest
            }
        }
        if (archivePages.isEmpty()) throw IOException("Không mã hoá được trang nào")

        val metadata = if (options.includeMetadata) metadata(identity, manifestPages, options) else null
        val readme = if (options.includeReadme) readme(identity, manifestPages.size, options) else null
        FileOutputStream(zipFile).use { stream ->
            ChapterZipWriter.write(
                output = stream,
                identity = identity,
                pages = archivePages,
                metadataJson = metadata,
                readme = readme,
                folder = options.folder,
            )
        }

        val firstProjectPageId = if (options.saveProject) {
            runCatching { saveProjects(pages, identity, settings) }.getOrNull()
        } else {
            null
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            zipFile,
        )
        ChapterExportResult(
            file = zipFile,
            uri = uri,
            pageCount = archivePages.size,
            skipped = skipped,
            firstProjectPageId = firstProjectPageId,
        )
    }

    private fun encode(draft: DraftPage, position: Int, options: ChapterExportOptions): EncodedPage? {
        val source = draft.file.readBytes()
        if (source.isEmpty()) return null
        val format = options.format
        val scale = options.scalePercent.coerceIn(25, 200)
        val identityName = "%03d.%s".format(position + 1, format.extension)
        if (format.keepsOriginal && scale == 100) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(source, 0, source.size, bounds)
            return EncodedPage(
                name = identityName,
                bytes = source,
                manifest = ManifestPage(identityName, draft.index, bounds.outWidth, bounds.outHeight),
            )
        }
        val bitmap = BitmapFactory.decodeByteArray(source, 0, source.size) ?: return null
        var scaled: Bitmap? = null
        return try {
            val target = if (scale == 100) {
                bitmap
            } else {
                val width = (bitmap.width * scale / 100f).toInt().coerceAtLeast(1)
                val height = (bitmap.height * scale / 100f).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(bitmap, width, height, true).also { scaled = it }
            }
            val bytes = ByteArrayOutputStream().use { out ->
                val ok = target.compress(format.compressFormat(), options.quality.coerceIn(1, 100), out)
                if (!ok) return null
                out.toByteArray()
            }
            EncodedPage(
                name = identityName,
                bytes = bytes,
                manifest = ManifestPage(identityName, draft.index, target.width, target.height),
            )
        } finally {
            scaled?.recycle()
            if (scaled !== bitmap) bitmap.recycle()
        }
    }

    private fun ChapterImageFormat.compressFormat(): Bitmap.CompressFormat = when (this) {
        ChapterImageFormat.PNG -> Bitmap.CompressFormat.PNG
        ChapterImageFormat.WEBP -> if (android.os.Build.VERSION.SDK_INT >= 30) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }
        else -> Bitmap.CompressFormat.JPEG
    }

    private suspend fun saveProjects(
        pages: List<DraftPage>,
        identity: ChapterIdentity,
        settings: AppSettings,
    ): String? {
        val groupId = UUID.randomUUID().toString()
        var first: String? = null
        pages.forEachIndexed { position, draft ->
            val bytes = draft.file.readBytes()
            val image = runCatching { imageStore.decodeBytes(bytes, settings.maxPagePixels) }.getOrNull()
                ?: return@forEachIndexed
            val saved = projectStore.save(
                source = image,
                cleaned = image,
                regions = emptyList(),
                translations = emptyList(),
                settings = settings,
                title = identity.displayName,
                groupId = groupId,
                pageIndex = position,
                pageCount = pages.size,
                durationMs = 0,
                warnings = emptyList(),
            )
            if (first == null) first = saved.id
        }
        return first
    }

    private fun metadata(
        identity: ChapterIdentity,
        pages: List<ManifestPage>,
        options: ChapterExportOptions,
    ): String = buildJsonObject {
        put("series", identity.series)
        put("chapter", identity.chapter)
        put("chapterTitle", identity.chapterTitle)
        put("name", identity.displayName)
        put("sourceUrl", identity.sourceUrl)
        put("exportedAt", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date()))
        put("format", options.format.name)
        put("quality", options.quality)
        put("scalePercent", options.scalePercent)
        put("folder", options.folder)
        put("pageCount", pages.size)
        put("pages", buildJsonArray {
            pages.forEach { page ->
                add(buildJsonObject {
                    put("file", page.file)
                    put("sourceIndex", page.sourceIndex)
                    put("width", page.width)
                    put("height", page.height)
                })
            }
        })
    }.toString()

    private fun readme(
        identity: ChapterIdentity,
        pageCount: Int,
        options: ChapterExportOptions,
    ): String = buildString {
        append(identity.displayName).append('\n')
        append("Số trang: ").append(pageCount).append('\n')
        if (identity.sourceUrl.isNotBlank()) append("Nguồn: ").append(identity.sourceUrl).append('\n')
        append("Định dạng: ").append(options.format.label).append('\n')
        if (options.scalePercent != 100) append("Tỉ lệ: ").append(options.scalePercent).append("%\n")
        append('\n')
        append("Các trang nằm trong thư mục ").append(if (options.folder.isBlank()) "gốc" else options.folder)
            .append(".\n")
        if (options.saveProject) {
            append("Các trang cũng đã được lưu vào mục Dự án của ứng dụng Manhwa Translate; ")
            append("mở một trang để chỉnh bằng bộ 150 công cụ canvas + AI.\n")
        } else {
            append("Bật tùy chọn lưu dự án khi xuất để có thể chỉnh lại từng trang trong ứng dụng.\n")
        }
    }

    private data class EncodedPage(
        val name: String,
        val bytes: ByteArray,
        val manifest: ManifestPage,
    )

    private data class ManifestPage(
        val file: String,
        val sourceIndex: Int,
        val width: Int,
        val height: Int,
    )
}
