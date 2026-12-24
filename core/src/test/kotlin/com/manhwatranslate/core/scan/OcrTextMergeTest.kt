package com.manhwatranslate.core.scan

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OcrTextMergeTest {

    @Test
    fun `a fragment that starts inside the line is merged once`() {
        assertEquals("Did you like it yesterday?", OcrTextMerge.merge("Did", "id you like it yesterday?"))
        assertEquals("Did you like it yesterday?", OcrTextMerge.merge("id you like it yesterday?", "Did"))
    }

    @Test
    fun `a fragment that ends inside the line is merged once`() {
        assertEquals("Tell us your thoughts", OcrTextMerge.merge("Tell us your thoug", "thoughts"))
        assertEquals("Tell us your thoughts", OcrTextMerge.merge("thoughts", "Tell us your thoug"))
    }

    @Test
    fun `a duplicate reading is not repeated`() {
        assertEquals("Kim Sujin", OcrTextMerge.merge("Kim Sujin", "Kim Sujin"))
        assertEquals("Kim Sujin", OcrTextMerge.merge("Kim Suji", "Kim Sujin"))
    }

    @Test
    fun `a short extra word from a second reading is treated as noise`() {
        assertEquals("THIS CRAZY BITCH", OcrTextMerge.merge("THIS CRAZY BITCH", "THIS CRAZY BITCH ZY"))
    }

    @Test
    fun `unrelated lines are kept apart`() {
        assertEquals("Are you coming? Yeah", OcrTextMerge.merge("Are you coming?", "Yeah"))
        assertFalse(OcrTextMerge.compatible("Are you coming?", "Yeah"))
        assertTrue(OcrTextMerge.compatible("Did", "id you like it yesterday?"))
    }
}
