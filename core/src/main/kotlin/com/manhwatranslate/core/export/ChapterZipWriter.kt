package com.manhwatranslate.core.export

import java.io.OutputStream
import java.util.zip.Deflater

/** One already-encoded page inside the archive; the caller chooses the extension. */
data class ChapterZipPage(
    val name: String,
    val bytes: ByteArray,
)

/**
 * Packs an exported chapter into a ZIP without touching Android bitmaps, so the naming and
 * archive layout can be tested on the JVM. The app layer converts/scales images before calling
 * this writer; long exports use [ChapterZipStream] directly to avoid retaining every page.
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
        ChapterZipStream(output, folder, compressionLevel).use { zip ->
            pages.forEachIndexed { index, page ->
                zip.addPage(pageName(page.name, index), page.bytes)
            }
            if (metadataJson != null) zip.addText("metadata.json", metadataJson)
            if (readme != null) zip.addText("README.txt", readme)
        }
    }

    private fun pageName(raw: String, index: Int): String =
        ChapterNaming.sanitize(raw).trim('/', ' ').ifBlank { "%03d.jpg".format(index + 1) }
}
