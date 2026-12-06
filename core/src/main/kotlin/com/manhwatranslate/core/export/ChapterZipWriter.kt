package com.manhwatranslate.core.export

import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** One already-encoded page inside the archive; the caller chooses the extension. */
data class ChapterZipPage(
    val name: String,
    val bytes: ByteArray,
)

/**
 * Packs an exported chapter into a ZIP without touching Android bitmaps, so the naming and
 * archive layout can be tested on the JVM. The app layer converts/scales images before calling
 * this writer.
 */
object ChapterZipWriter {

    fun write(
        output: OutputStream,
        identity: ChapterIdentity,
        pages: List<ChapterZipPage>,
        metadataJson: String? = null,
        readme: String? = null,
        folder: String = "",
        compressionLevel: Int = Deflater.DEFAULT_COMPRESSION,
    ) {
        val root = ChapterNaming.sanitize(folder).trim('/', ' ')
        val zip = ZipOutputStream(output)
        zip.setLevel(compressionLevel.coerceIn(Deflater.NO_COMPRESSION, Deflater.BEST_COMPRESSION))
        try {
            pages.forEachIndexed { index, page ->
                val name = pageName(root, page.name, index)
                zip.putNextEntry(ZipEntry(name))
                zip.write(page.bytes)
                zip.closeEntry()
            }
            if (metadataJson != null) {
                zip.putNextEntry(ZipEntry(entryPath(root, "metadata.json")))
                zip.write(metadataJson.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            if (readme != null) {
                zip.putNextEntry(ZipEntry(entryPath(root, "README.txt")))
                zip.write(readme.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        } finally {
            zip.finish()
        }
    }

    private fun pageName(root: String, raw: String, index: Int): String {
        val safe = ChapterNaming.sanitize(raw).trim('/', ' ').ifBlank {
            "%03d.jpg".format(index + 1)
        }
        return entryPath(root, safe)
    }

    private fun entryPath(root: String, name: String): String =
        if (root.isBlank()) name else "$root/$name"
}
