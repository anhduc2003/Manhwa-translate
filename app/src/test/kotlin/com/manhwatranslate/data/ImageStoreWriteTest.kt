package com.manhwatranslate.data

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.io.IOException

/**
 * A page image is written through a `.part` file and renamed: a full disk must not leave a
 * truncated file that still looks like a page, which is what made the canvas answer "tệp ảnh bị
 * hỏng hoặc đã mất" for a page whose translations were still in the library.
 */
@RunWith(RobolectricTestRunner::class)
class ImageStoreWriteTest {

    private val context = RuntimeEnvironment.getApplication()
    private val store = ImageStore(context)
    private val color = Colors.opaque(16, 32, 48)

    @Test
    fun `a finished write is the whole image and leaves no part file`() {
        val dir = File(context.cacheDir, "write-ok").apply { mkdirs() }
        val file = File(dir, "cleaned.png")

        store.encodePng(ArgbImage.filled(7, 5, color), file)

        assertTrue(file.isFile)
        assertTrue(file.length() > 0)
        assertFalse(File(dir, "cleaned.png.part").exists())
        val back = store.decodeFile(file)
        assertEquals(7, back.width)
        assertEquals(5, back.height)
        assertEquals(0f, Colors.distance(color, back.get(3, 2)), 0f)
    }

    @Test
    fun `a write that cannot happen leaves neither the target nor a part file`() {
        val dir = File(context.cacheDir, "write-fail").apply { mkdirs() }
        val blocker = File(dir, "not-a-directory").apply { writeText("x") }
        val file = File(blocker, "source.jpg")

        val failure = runCatching { store.encodeJpeg(ArgbImage.filled(4, 4, color), file) }.exceptionOrNull()

        assertTrue("expected an IO error, got $failure", failure is IOException)
        assertFalse(file.exists())
        assertFalse(File(blocker, "source.jpg.part").exists())
    }
    @Test
    fun `a second write replaces the first and leaves no part file behind`() {
        val dir = File(context.cacheDir, "write-twice").apply { mkdirs() }
        val file = File(dir, "cleaned.png")
        val second = Colors.opaque(200, 100, 50)

        store.encodePng(ArgbImage.filled(6, 4, Colors.opaque(10, 20, 30)), file)
        store.encodePng(ArgbImage.filled(6, 4, second), file)

        val back = store.decodeFile(file)
        assertEquals(0f, Colors.distance(second, back.get(1, 1)), 0f)
        val leftovers = dir.listFiles().orEmpty().filter { it.name.endsWith(".part") }
        assertTrue("left behind $leftovers", leftovers.isEmpty())
    }
}
