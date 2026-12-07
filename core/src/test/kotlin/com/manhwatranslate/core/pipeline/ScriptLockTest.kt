package com.manhwatranslate.core.pipeline

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ScriptLockTest {

    private fun region(id: Int, text: String, script: SourceScript): TextRegion {
        val box = RectI(0, id * 60, 300, id * 60 + 50)
        return TextRegion(
            id = id,
            box = box,
            lines = listOf(TextLine(box, text)),
            text = text,
            script = script,
        )
    }

    @Test
    fun `a page of one writing system locks it`() {
        val regions = listOf(
            region(0, "그가 검을 들었다 그리고 그는 떠났다", SourceScript.KOREAN),
            region(1, "너는 살 수 없다 라고 그가 말했다", SourceScript.KOREAN),
        )
        assertEquals(SourceScript.KOREAN, ScriptLock.dominant(regions))
    }

    /**
     * The case that kept a chapter in automatic mode: the page's dialogue is Korean and the site
     * stamped a Latin credit on it, so requiring one script for every block never locked and every
     * tile of every strip ran all four OCR models.
     */
    @Test
    fun `a credit line in another script does not stop the dialogue from locking`() {
        val regions = listOf(
            region(0, "그가 검을 들었다 그리고 그는 떠났다", SourceScript.KOREAN),
            region(1, "너는 살 수 없다 라고 그가 말했다", SourceScript.KOREAN),
            region(2, "Chapter 12", SourceScript.LATIN),
        )
        assertEquals(SourceScript.KOREAN, ScriptLock.dominant(regions))
    }

    @Test
    fun `a page with nothing but a watermark stays unlocked`() {
        val regions = listOf(region(0, "M", SourceScript.LATIN))
        assertNull(ScriptLock.dominant(regions), "a single letter is not evidence of a language")
    }

    @Test
    fun `a page split between two scripts stays unlocked`() {
        val regions = listOf(
            region(0, "그가 검을 들었다 그리고 그는 떠났다", SourceScript.KOREAN),
            region(1, "HE GOT UP AND LEFT", SourceScript.LATIN),
        )
        assertNull(ScriptLock.dominant(regions), "half and half is not a dominant script")
    }

    @Test
    fun `regions whose script is still automatic are ignored`() {
        val regions = listOf(
            region(0, "그가 검을 들었다 그리고 그는 떠났다", SourceScript.KOREAN),
            region(1, "", SourceScript.AUTO),
        )
        assertEquals(SourceScript.KOREAN, ScriptLock.dominant(regions))
    }
}
