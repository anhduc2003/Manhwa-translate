package com.manhwatranslate.data

import android.content.Context
import android.graphics.BitmapFactory
import com.manhwatranslate.core.model.RegionTranslation
import com.manhwatranslate.core.model.TextRegion
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** Width of the library card image; 720 px covers a half-screen card on a 3x phone. */
private const val THUMB_WIDTH = 720

/** Aspect ratio of the library card the thumbnail is cropped for. */
private const val CARD_ASPECT = 0.74f

@Serializable
data class SavedPage(
    val id: String,
    val groupId: String,
    val pageIndex: Int,
    val pageCount: Int,
    val createdAt: Long,
    val title: String,
    val width: Int,
    val height: Int,
    val regions: List<TextRegion>,
    val translations: List<RegionTranslation>,
    val targetLanguage: String,
    val providerName: String,
    val durationMs: Long,
    val warnings: List<String> = emptyList(),
    val skippedCount: Int = 0,
    val edited: Boolean = false,
) {
    val fileNameSource: String get() = "source.jpg"
    val fileNameCleaned: String get() = "cleaned.png"
    val fileNameThumb: String get() = "thumb.jpg"
}

/**
 * The name the library shows for a group of pages. A translated image used to become "its own
 * group" only because its `groupId` happened to be unique, which left no place to keep a name, no
 * way to move a page into it and no way to merge two of them. The record fixes that: the group is
 * a thing the user owns, not a side effect of how the pages arrived.
 *
 * [userNamed] is what keeps a group of one page from being read as an old auto-made group: a group
 * the user created or renamed keeps existing even when it holds a single image, while the records
 * written by an import still follow the page count. Records written before the flag existed decode
 * as true, so an upgrade never dissolves a group someone made.
 */
@Serializable
data class PageGroup(
    val id: String,
    val title: String,
    val createdAt: Long = 0L,
    val userNamed: Boolean = true,
)

/**
 * Every processed page lives in its own folder: the source image, the erased plate the text is
 * redrawn on, a thumbnail, and the page record with all region boxes and translations.
 */
class ProjectStore(private val context: Context, private val imageStore: ImageStore) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    private val root: File by lazy {
        File(context.filesDir, "pages").apply { mkdirs() }
    }

    private val indexFile: File by lazy { File(root, "index.json") }
    private val groupsFile: File by lazy { File(root, "groups.json") }
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val storeMutex = Mutex()
    private val indexReady = CompletableDeferred<Unit>()

    private val _pages = MutableStateFlow<List<SavedPage>>(emptyList())
    val pages: StateFlow<List<SavedPage>> = _pages.asStateFlow()

    private val _groups = MutableStateFlow<List<PageGroup>>(emptyList())
    val groups: StateFlow<List<PageGroup>> = _groups.asStateFlow()

    init {
        ioScope.launch {
            val loaded = loadIndex()
            storeMutex.withLock {
                if (_pages.value.isEmpty()) {
                    _pages.value = loaded
                } else {
                    val existingIds = _pages.value.mapTo(HashSet()) { it.id }
                    _pages.value = _pages.value + loaded.filterNot { it.id in existingIds }
                }
                _groups.value = reconcileGroupRecords(loadGroups(), _pages.value)
                persistGroups(_groups.value)
                loosenSingleImageGroups(loadGroups())
            }
            indexReady.complete(Unit)
            refreshThumbnails()
        }
    }

    private suspend fun awaitIndexLoaded() {
        if (!indexReady.isCompleted) indexReady.await()
    }

    suspend fun save(
        source: com.manhwatranslate.core.image.ArgbImage,
        cleaned: com.manhwatranslate.core.image.ArgbImage,
        regions: List<TextRegion>,
        translations: List<RegionTranslation>,
        settings: AppSettings,
        title: String,
        groupId: String,
        pageIndex: Int,
        pageCount: Int,
        durationMs: Long,
        warnings: List<String>,
        skippedCount: Int = 0,
    ): SavedPage = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val dir = directoryOf(id)
        dir.mkdirs()

        val page = SavedPage(
            id = id,
            groupId = groupId,
            pageIndex = pageIndex,
            pageCount = pageCount,
            createdAt = System.currentTimeMillis(),
            title = title,
            width = cleaned.width,
            height = cleaned.height,
            regions = regions,
            translations = translations,
            targetLanguage = settings.target.code,
            providerName = settings.provider.label,
            durationMs = durationMs,
            warnings = warnings,
            skippedCount = skippedCount,
        )

        try {
            coroutineScope {
                awaitAll(
                    async { imageStore.encodeJpeg(source, File(dir, page.fileNameSource), quality = 92) },
                    async { imageStore.encodePng(cleaned, File(dir, page.fileNameCleaned)) },
                    async { writeThumbnail(cleaned, File(dir, page.fileNameThumb)) },
                    async { writeRecord(page) },
                )
            }
        } catch (error: Throwable) {
            // A page whose images could not be written is not a page: remove the folder so the
            // library never shows a record whose files are half there.
            dir.deleteRecursively()
            throw error
        }

        awaitIndexLoaded()
        storeMutex.withLock {
            val updated = listOf(page) + _pages.value.filterNot { it.id == id }
            persistIndex(updated)
            _pages.value = updated
            // A single translated image is a loose page, not a group of one.
            val group = _groups.value.firstOrNull { it.id == groupId }
            if (group == null && groupId.isNotBlank()) {
                _groups.value = _groups.value + PageGroup(
                    id = groupId,
                    title = defaultGroupTitle(updated.filter { it.groupId == groupId }),
                    createdAt = page.createdAt,
                    // Written by the import itself: if the group later falls to a single page it
                    // becomes a loose image again, exactly as it did before records existed.
                    userNamed = false,
                )
                persistGroups(_groups.value)
            }
            lastPrunedCount = pruneOldPages(updated)
        }
        page
    }

    suspend fun updatePage(
        page: SavedPage,
        cleaned: com.manhwatranslate.core.image.ArgbImage,
        preview: com.manhwatranslate.core.image.ArgbImage = cleaned,
        writeCleaned: Boolean = true,
    ) =
        withContext(Dispatchers.IO) {
            val dir = directoryOf(page.id)
            coroutineScope {
                val writes = mutableListOf<kotlinx.coroutines.Deferred<*>>()
                if (writeCleaned) {
                    writes += async { imageStore.encodePng(cleaned, File(dir, page.fileNameCleaned)) }
                }
                writes += async { writeThumbnail(preview, File(dir, page.fileNameThumb)) }
                writes += async { writeRecord(page) }
                awaitAll(*writes.toTypedArray())
            }
            awaitIndexLoaded()
            storeMutex.withLock {
                val updated = _pages.value.map { if (it.id == page.id) page else it }
                persistIndex(updated)
                _pages.value = updated
            }
        }

    // ---- Groups ----

    /**
     * A single translated image used to become a group of one. Those groups turn back into loose
     * images on the first start after the upgrade, so the library matches what a single image now
     * produces; a group the user renamed is left alone.
     */
    private fun loosenSingleImageGroups(stored: List<PageGroup>) {
        val loosen = groupsToLoosen(stored, _pages.value)
        if (loosen.isEmpty()) return
        val loosened = _pages.value.filter { it.groupId in loosen }.map { it.id }.toSet()
        val normalized = normalizePageOrder(
            _pages.value.map { page ->
                if (page.id in loosened) page.copy(groupId = "", pageIndex = 0, pageCount = 1) else page
            },
        )
        for (page in normalized) {
            if (page.id in loosened) writeRecord(page)
        }
        persistIndex(normalized)
        _pages.value = normalized
        _groups.value = _groups.value.filterNot { it.id in loosen }
        persistGroups(_groups.value)
    }

    private fun commit(newPages: List<SavedPage>, newGroups: List<PageGroup>) {
        val before = _pages.value.associateBy { it.id }
        newPages.forEach { page -> if (before[page.id] != page) writeRecord(page) }
        persistIndex(newPages)
        _pages.value = newPages
        _groups.value = newGroups
        persistGroups(newGroups)
    }

    suspend fun renameGroup(groupId: String, title: String) = withContext(Dispatchers.IO) {
        val clean = title.trim().take(80)
        if (clean.isBlank()) return@withContext
        awaitIndexLoaded()
        storeMutex.withLock {
            // A name the user typed is an explicit group, even when it happens to equal the name
            // the library would have invented from the page inside it.
            _groups.value = _groups.value.map {
                if (it.id == groupId) it.copy(title = clean, userNamed = true) else it
            }
            persistGroups(_groups.value)
        }
    }

    /**
     * Appends [pageIds] to [targetGroupId]. Moved pages land after the pages already there, and
     * every affected group is renumbered so reading order never has holes or duplicates.
     */
    suspend fun movePages(pageIds: Collection<String>, targetGroupId: String) = withContext(Dispatchers.IO) {
        if (pageIds.isEmpty()) return@withContext
        awaitIndexLoaded()
        val ids = pageIds.toSet()
        storeMutex.withLock {
            val current = _pages.value
            val moved = current.filter { it.id in ids }
                .sortedWith(compareBy({ it.pageIndex }, { it.createdAt }))
            if (moved.isEmpty()) return@withLock
            val appended = moved.withIndex().associate { (index, page) -> page.id to 10_000 + index }
            val stages = current.map { page ->
                when {
                    page.id in ids -> page.copy(groupId = targetGroupId, pageIndex = appended.getValue(page.id))
                    else -> page
                }
            }
            val normalized = normalizePageOrder(stages)
            val targetPages = normalized.filter { it.groupId == targetGroupId }
            val existingGroup = _groups.value.firstOrNull { it.id == targetGroupId }
            val groups = _groups.value.filterNot { it.id == targetGroupId } + PageGroup(
                id = targetGroupId,
                title = existingGroup?.title?.takeIf { it.isNotBlank() } ?: defaultGroupTitle(targetPages),
                createdAt = existingGroup?.createdAt ?: System.currentTimeMillis(),
                // Moving pages into a group is a decision that the group exists, whether or not the
                // library had a record for it.
                userNamed = existingGroup?.userNamed ?: true,
            )
            commit(normalized, groups.filter { group -> normalized.any { it.groupId == group.id } })
        }
    }

    /** Takes pages out of their group; they become the loose images the library shows on their own. */
    suspend fun detachPages(pageIds: Collection<String>) = withContext(Dispatchers.IO) {
        if (pageIds.isEmpty()) return@withContext
        awaitIndexLoaded()
        val ids = pageIds.toSet()
        storeMutex.withLock {
            val current = _pages.value
            if (current.none { it.id in ids }) return@withLock
            val detached = current.map { page ->
                if (page.id in ids) page.copy(groupId = "", pageIndex = 0, pageCount = 1) else page
            }
            val normalized = normalizePageOrder(detached)
            commit(normalized, _groups.value.filter { group -> normalized.any { it.groupId == group.id } })
        }
    }

    /** Renumbers every group; used after pages were appended one by one. */
    suspend fun reindexGroups() = withContext(Dispatchers.IO) {
        awaitIndexLoaded()
        storeMutex.withLock { commit(normalizePageOrder(_pages.value), _groups.value) }
    }

    /** Moves the pages of [sourceGroupId] into [targetGroupId] and forgets the empty source. */
    suspend fun mergeGroups(sourceGroupId: String, targetGroupId: String) {
        if (sourceGroupId == targetGroupId) return
        val ids = pages.value.filter { it.groupId == sourceGroupId }.map { it.id }
        if (ids.isEmpty()) return
        movePages(ids, targetGroupId)
    }

    suspend fun deletePages(pageIds: Collection<String>) = withContext(Dispatchers.IO) {
        if (pageIds.isEmpty()) return@withContext
        awaitIndexLoaded()
        val ids = pageIds.toSet()
        storeMutex.withLock {
            _pages.value.filter { it.id in ids }.forEach { page ->
                directoryOf(page.id).deleteRecursively()
            }
            val remaining = _pages.value.filterNot { it.id in ids }
            commit(remaining, _groups.value.filter { group -> remaining.any { it.groupId == group.id } })
        }
    }

    fun load(id: String): SavedPage? = _pages.value.firstOrNull { it.id == id }

    fun groupOf(groupId: String): List<SavedPage> =
        _pages.value.filter { it.groupId == groupId }.sortedBy { it.pageIndex }

    fun loadImage(
        page: SavedPage,
        kind: PageImage,
        maxPixels: Int = com.manhwatranslate.data.ImageStore.DEFAULT_MAX_PIXELS,
    ): com.manhwatranslate.core.image.ArgbImage {
        val file = when (kind) {
            PageImage.SOURCE -> File(directoryOf(page.id), page.fileNameSource)
            PageImage.CLEANED -> File(directoryOf(page.id), page.fileNameCleaned)
            PageImage.THUMBNAIL -> File(directoryOf(page.id), page.fileNameThumb)
        }
        return imageStore.decodeFile(file, maxPixels)
    }

    fun thumbnailFile(page: SavedPage): File = File(directoryOf(page.id), page.fileNameThumb)

    /** Free bytes on the volume the pages live on, for an honest message when a page cannot be read. */
    fun freeSpaceBytes(): Long = runCatching { root.usableSpace }.getOrDefault(0L)

    /** Pages the last save removed because the library reached its limit; 0 on every other save. */
    var lastPrunedCount: Int = 0
        private set

    /** True when the page still has a file on disk for this image; an interrupted write is not. */
    fun hasImage(page: SavedPage, kind: PageImage): Boolean {
        val file = when (kind) {
            PageImage.SOURCE -> File(directoryOf(page.id), page.fileNameSource)
            PageImage.CLEANED -> File(directoryOf(page.id), page.fileNameCleaned)
            PageImage.THUMBNAIL -> File(directoryOf(page.id), page.fileNameThumb)
        }
        return file.isFile && file.length() > 0L
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        awaitIndexLoaded()
        directoryOf(id).deleteRecursively()
        storeMutex.withLock {
            val updated = _pages.value.filterNot { it.id == id }
            commit(updated, _groups.value.filter { group -> updated.any { it.groupId == group.id } })
        }
    }

    suspend fun deleteGroup(groupId: String) = withContext(Dispatchers.IO) {
        awaitIndexLoaded()
        storeMutex.withLock {
            _pages.value.filter { it.groupId == groupId }.forEach { page ->
                directoryOf(page.id).deleteRecursively()
            }
            val updated = _pages.value.filterNot { it.groupId == groupId }
            commit(updated, _groups.value.filterNot { it.id == groupId })
        }
    }

    private fun directoryOf(id: String): File = File(root, id)

    private fun writeRecord(page: SavedPage) {
        val dir = directoryOf(page.id)
        File(dir, "page.json").writeText(json.encodeToString(SavedPage.serializer(), page))
    }

    private fun writeThumbnail(image: com.manhwatranslate.core.image.ArgbImage, file: File) {
        // A card is half the screen wide on a 3x phone, so 720 px keeps it sharp instead of
        // stretched from a 360 px copy; the box filter keeps hair lines from turning into steps.
        // The card crops with ContentScale.Crop, so only the centre band of the page is ever
        // visible; storing that band keeps a 720x15917 strip from becoming an 11 MP thumbnail.
        val targetWidth = minOf(image.width, THUMB_WIDTH)
        val targetHeight = (targetWidth / CARD_ASPECT).toInt().coerceAtLeast(1)
        val scaledHeight = (image.height.toLong() * targetWidth / image.width).toInt().coerceAtLeast(1)
        // Crop the card band in source pixels first: a 720x15917 page shrinks a 720x973 band
        // instead of box-filtering all 11.5 MP on every canvas save.
        val thumb = if (scaledHeight > targetHeight) {
            val bandHeight = (targetHeight.toLong() * image.width / targetWidth).toInt().coerceIn(1, image.height)
            val top = (image.height - bandHeight) / 2
            val band = image.crop(
                com.manhwatranslate.core.geometry.RectI(0, top, image.width, top + bandHeight),
            )
            if (band.width == targetWidth && band.height == targetHeight) {
                band
            } else {
                com.manhwatranslate.core.image.ImageResampler.resize(band, targetWidth, targetHeight)
            }
        } else if (image.width == targetWidth) {
            image
        } else {
            com.manhwatranslate.core.image.ImageResampler.resize(image, targetWidth, scaledHeight)
        }
        imageStore.encodeJpeg(thumb, file, quality = 82)
    }

    /**
     * Rewrites the thumbnails written before [THUMB_WIDTH] existed. Runs once per library after
     * the index is up: old 360 px thumbs made every card soft, and a card cannot be sharper than
     * the file behind it. Decoding stops at 8 MP because only 720 px of width is needed.
     */
    private suspend fun refreshThumbnails() = withContext(Dispatchers.IO) {
        val marker = File(root, "thumbs-${THUMB_WIDTH}.done")
        if (marker.exists()) return@withContext
        for (page in _pages.value) {
            val dir = directoryOf(page.id)
            val file = File(dir, page.fileNameThumb)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            if (file.isFile) BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth >= THUMB_WIDTH - 20) continue
            val kind = when {
                File(dir, page.fileNameCleaned).isFile -> PageImage.CLEANED
                File(dir, page.fileNameSource).isFile -> PageImage.SOURCE
                else -> continue
            }
            val sourceFile = when (kind) {
                PageImage.CLEANED -> File(dir, page.fileNameCleaned)
                PageImage.SOURCE -> File(dir, page.fileNameSource)
                PageImage.THUMBNAIL -> File(dir, page.fileNameThumb)
            }
            val cover = runCatching {
                imageStore.decodeFileCover(sourceFile, THUMB_WIDTH, CARD_ASPECT)
            }.getOrNull() ?: continue
            runCatching { imageStore.encodeJpeg(cover, file, quality = 82) }
        }
        runCatching { marker.writeText("1") }
    }

    private fun loadIndex(): List<SavedPage> {
        if (!indexFile.exists()) return emptyList()
        return runCatching {
            json.decodeFromString(
                kotlinx.serialization.builtins.ListSerializer(SavedPage.serializer()),
                indexFile.readText(),
            )
        }.getOrDefault(emptyList())
    }

    private fun loadGroups(): List<PageGroup> {
        if (!groupsFile.exists()) return emptyList()
        return runCatching {
            json.decodeFromString(
                kotlinx.serialization.builtins.ListSerializer(PageGroup.serializer()),
                groupsFile.readText(),
            )
        }.getOrDefault(emptyList())
    }

    private fun persistGroups(groups: List<PageGroup>) {
        runCatching {
            groupsFile.writeText(
                json.encodeToString(
                    kotlinx.serialization.builtins.ListSerializer(PageGroup.serializer()),
                    groups,
                ),
            )
        }
    }

    private fun persistIndex(pages: List<SavedPage>) {
        runCatching {
            indexFile.writeText(
                json.encodeToString(
                    kotlinx.serialization.builtins.ListSerializer(SavedPage.serializer()),
                    pages,
                ),
            )
        }
    }

    /**
     * Keeps the library inside its page limit by removing the oldest pages.
     *
     * The count is reported to the caller so the translation summary can say how many pages left
     * the library; deleting them silently is what made a page "disappear" with no explanation.
     */
    private fun pruneOldPages(pages: List<SavedPage>): Int {
        val limit = 120
        if (pages.size <= limit) return 0
        val removed = pages.drop(limit)
        removed.forEach { directoryOf(it.id).deleteRecursively() }
        val kept = pages.take(limit)
        persistIndex(kept)
        _pages.value = kept
        return removed.size
    }
}

enum class PageImage { SOURCE, CLEANED, THUMBNAIL }
