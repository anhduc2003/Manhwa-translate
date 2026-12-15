package com.manhwatranslate.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.system.Os
import androidx.core.content.FileProvider
import com.manhwatranslate.core.export.ChapterIdentity
import com.manhwatranslate.core.export.ChapterZipStream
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

/** Pages linked out of the live draft, plus how many links failed and where they live. */
data class DraftSnapshot(
    val pages: List<DraftPage>,
    val failed: Int,
    val directory: File?,
)

/**
 * Stores translated pages on disk while a web chapter runs. Keeping them out of RAM matters:
 * a 20-strip chapter is roughly 100 MB of JPEG and the reader is also holding the next page.
 */
class ChapterDraftStore(context: Context) {

    data class DraftSession(val id: Int, val directory: File)

    private val root = File(context.cacheDir, "chapter-draft")
    private var sessionId = 0
    private var sessionDir = File(root, "0").apply { mkdirs() }

    /** Captured when a page arrives; a stale write is skipped if the chapter has changed. */
    @Synchronized
    fun session(): DraftSession = DraftSession(sessionId, sessionDir)

    @Synchronized
    fun savePage(index: Int, bytes: ByteArray, session: DraftSession) {
        if (session.id != sessionId) return
        val dir = session.directory
        dir.mkdirs()
        val target = File(dir, "%04d.jpg".format(index + 1))
        val temp = File(dir, "${target.name}.tmp")
        temp.writeBytes(bytes)
        if (target.exists()) target.delete()
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
    }

    /** Restores a chapter's stored pages into a fresh draft when the reader reopens it. */
    @Synchronized
    fun seed(files: List<DraftPage>) {
        files.forEach { page ->
            val target = File(sessionDir, "%04d.jpg".format(page.index + 1))
            if (target.isFile && target.length() > 0) return@forEach
            runCatching {
                Os.link(page.file.absolutePath, target.absolutePath)
            }.recoverCatching {
                page.file.copyTo(target, overwrite = true)
            }
        }
    }

    fun reset() {
        val previous: File
        synchronized(this) {
            previous = sessionDir
            sessionId++
            sessionDir = File(root, sessionId.toString()).apply { mkdirs() }
        }
        cleanup.execute { previous.deleteRecursively() }
    }

    @Synchronized
    fun pages(): List<DraftPage> = sessionDir.listFiles()
        .orEmpty()
        .filter { it.isFile && it.extension.equals("jpg", ignoreCase = true) }
        .mapNotNull { file ->
            file.nameWithoutExtension.toIntOrNull()?.let { DraftPage(it - 1, file) }
        }
        .sortedBy { it.index }

    fun clear() {
        val previous: File
        synchronized(this) {
            previous = sessionDir
            sessionId++
            sessionDir = File(root, sessionId.toString()).apply { mkdirs() }
        }
        cleanup.execute { previous.deleteRecursively() }
    }

    /**
     * Hard-links the live pages into an export directory. A link is O(1) per page and keeps
     * the bytes alive independently of the live draft, so a failed export can be retried and
     * the reader keeps a usable draft after a successful one. Filesystems without hard links
     * fall back to a copy.
     */
    @Synchronized
    fun snapshot(): DraftSnapshot {
        val current = pages()
        if (current.isEmpty()) return DraftSnapshot(emptyList(), 0, null)
        val dir = File(root.parentFile, "chapter-export-${UUID.randomUUID()}").apply { mkdirs() }
        var failed = 0
        val linked = current.mapNotNull { page ->
            val target = File(dir, page.file.name)
            val ok = runCatching {
                Os.link(page.file.absolutePath, target.absolutePath)
            }.isSuccess || runCatching {
                page.file.copyTo(target, overwrite = true)
                true
            }.getOrDefault(false)
            if (ok) DraftPage(page.index, target) else {
                failed++
                null
            }
        }
        if (linked.isEmpty()) {
            dir.deleteRecursively()
            return DraftSnapshot(emptyList(), failed, null)
        }
        return DraftSnapshot(pages = linked, failed = failed, directory = dir)
    }

    fun discard(snapshot: DraftSnapshot) {
        snapshot.directory?.let { dir -> cleanup.execute { dir.deleteRecursively() } }
    }

    private companion object {
        /** One daemon cleanup thread for every reader, instead of one leaked thread per store. */
        val cleanup: java.util.concurrent.ExecutorService =
            java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "chapter-draft-cleanup").apply { isDaemon = true }
            }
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
    val projectSaved: Int = 0,
    val projectFailed: Int = 0,
    val projectError: String? = null,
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

        val manifestPages = ArrayList<ManifestPage>(pages.size)
        var skipped = 0
        var encodedCount = 0
        val readmeText = if (options.includeReadme) readme(identity, options) else null
        try {
            FileOutputStream(zipFile).use { stream ->
                ChapterZipStream(stream, options.folder).use { zip ->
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
                            zip.addPage(encoded.name, encoded.bytes)
                            manifestPages += encoded.manifest
                            encodedCount++
                        }
                    }
                    if (encodedCount == 0) throw IOException("Không mã hoá được trang nào")
                    if (options.includeMetadata) {
                        zip.addText("metadata.json", metadata(identity, manifestPages, options))
                    }
                    if (readmeText != null) zip.addText("README.txt", readmeText)
                }
            }
        } catch (error: Throwable) {
            zipFile.delete()
            throw error
        }

        val project = if (options.saveProject || options.openInEditor) {
            saveProjects(pages, identity, settings)
        } else {
            ProjectOutcome()
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            zipFile,
        )
        ChapterExportResult(
            file = zipFile,
            uri = uri,
            pageCount = encodedCount,
            skipped = skipped,
            firstProjectPageId = project.firstPageId,
            projectSaved = project.saved,
            projectFailed = project.failed,
            projectError = project.error,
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
    ): ProjectOutcome {
        val groupId = UUID.randomUUID().toString()
        var first: String? = null
        var savedCount = 0
        var failedCount = 0
        var lastError: String? = null
        pages.forEachIndexed { position, draft ->
            try {
                val bytes = draft.file.readBytes()
                val image = imageStore.decodeBytes(bytes, settings.maxPagePixels)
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
                savedCount++
                if (first == null) first = saved.id
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Throwable) {
                failedCount++
                lastError = error.message ?: error.javaClass.simpleName
            }
        }
        return ProjectOutcome(first, savedCount, failedCount, lastError)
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
        options: ChapterExportOptions,
    ): String = buildString {
        append(identity.displayName).append('\n')
        if (identity.sourceUrl.isNotBlank()) append("Nguồn: ").append(identity.sourceUrl).append('\n')
        append("Định dạng: ").append(options.format.label).append('\n')
        if (options.scalePercent != 100) append("Tỉ lệ: ").append(options.scalePercent).append("%\n")
        append('\n')
        append("Các trang nằm trong thư mục ").append(if (options.folder.isBlank()) "gốc" else options.folder)
            .append(".\n")
        if (options.saveProject || options.openInEditor) {
            append("Ứng dụng Manhwa Translate cũng lưu các trang thành dự án canvas để chỉnh bằng bộ 150 công cụ + AI; ")
            append("nếu lưu dự án thất bại, thông báo trong ứng dụng sẽ ghi rõ.\n")
        } else {
            append("Bật tùy chọn lưu dự án khi xuất để có thể chỉnh lại từng trang trong ứng dụng.\n")
        }
    }

    private data class ProjectOutcome(
        val firstPageId: String? = null,
        val saved: Int = 0,
        val failed: Int = 0,
        val error: String? = null,
    )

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
