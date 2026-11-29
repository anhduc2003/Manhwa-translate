package com.manhwatranslate.core.scan

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DictionaryFitTest {

    @Test
    fun `a table one or two entries short of the classes is the model's own`() {
        // The bundled recorders: blank only, so the table is one entry short.
        assertTrue(PaddleOnnxCodec.dictionaryFits(dictSize = 18709, classes = 18710))
        assertTrue(PaddleOnnxCodec.dictionaryFits(dictSize = 6905, classes = 6906))
        // A model trained with use_space_char: blank and space, so two short.
        assertTrue(PaddleOnnxCodec.dictionaryFits(dictSize = 11945, classes = 11947))
        assertTrue(PaddleOnnxCodec.dictionaryFits(dictSize = 502, classes = 504))
        assertTrue(PaddleOnnxCodec.dictionaryFits(dictSize = 436, classes = 438))
        assertTrue(PaddleOnnxCodec.dictionaryFits(dictSize = 6623, classes = 6625))
    }

    @Test
    fun `a Chinese table driving a Latin model does not fit`() {
        // The case that makes a downloaded pack look installed and read nothing: 6623 entries
        // against a 504-class head, and the other way round.
        assertFalse(PaddleOnnxCodec.dictionaryFits(dictSize = 6623, classes = 504))
        assertFalse(PaddleOnnxCodec.dictionaryFits(dictSize = 502, classes = 6625))
        assertFalse(PaddleOnnxCodec.dictionaryFits(dictSize = 0, classes = 18710))
    }

    @Test
    fun `a model that reports no class count is not judged`() {
        assertTrue(PaddleOnnxCodec.dictionaryFits(dictSize = 12, classes = 0))
    }
}
