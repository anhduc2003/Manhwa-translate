package com.manhwatranslate.core.export

import java.io.Closeable
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Streams one encoded page at a time into a ZIP. The chapter exporter uses this so a long PNG
 * chapter never has to keep every encoded page in memory before the archive is written.
 */
class ChapterZipStream(
    output: OutputStream,
    folder: String = "",
    compressionLevel: Int = Deflater.DEFAULT_COMPRESSION,
) : Closeable {

    private val root = ChapterNaming.sanitize(folder).trim('/', ' ')
    private val zip = ZipOutputStream(output).apply {
        setLevel(compressionLevel.coerceIn(Deflater.NO_COMPRESSION, Deflater.BEST_COMPRESSION))
    }
    private var closed = false

    fun addPage(name: String, bytes: ByteArray) = add(name, bytes)

    fun addText(name: String, text: String) = add(name, text.toByteArray(Charsets.UTF_8))

    private fun add(name: String, bytes: ByteArray) {
        if (closed) throw IllegalStateException("ZIP đã đóng")
        val safe = ChapterNaming.sanitize(name).trim('/', ' ').ifBlank { "page" }
        zip.putNextEntry(ZipEntry(entryPath(safe)))
        zip.write(bytes)
        zip.closeEntry()
    }

    private fun entryPath(name: String): String =
        if (root.isBlank()) name else "$root/$name"

    override fun close() {
        if (closed) return
        closed = true
        zip.close()
    }
}
