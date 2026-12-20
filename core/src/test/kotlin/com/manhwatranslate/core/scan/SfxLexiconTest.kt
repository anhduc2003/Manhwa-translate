package com.manhwatranslate.core.scan

import com.manhwatranslate.core.model.ComicMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * The onomatopoeia lexicon: what it recognises as an effect drawn on the artwork, and what it
 * leaves to the dialogue path.
 */
class SfxLexiconTest {

    @Test
    fun `a repeated syllable is a sound effect in every source script`() {
        assertEquals("ワクワク", SfxLexicon.match("ワクワク", ComicMode.MANGA))
        assertEquals("ドキドキ", SfxLexicon.match("ドキドキ", ComicMode.MANGA))
        assertEquals("두근두근", SfxLexicon.match("두근두근", ComicMode.MANHWA))
        assertEquals("부들부들", SfxLexicon.match("부들부들", ComicMode.MANHWA))
        assertEquals("砰砰", SfxLexicon.match("砰砰", ComicMode.MANHWA))
    }

    @Test
    fun `a medium sized hangul effect is recognised without being display type`() {
        // Manhwa paints these across a panel at ordinary letter size; the size test alone reads
        // them as a caption.
        assertEquals("으르렁", SfxLexicon.match("으르렁", ComicMode.MANHWA))
        assertEquals("철컥", SfxLexicon.match("철컥", ComicMode.MANHWA))
        assertEquals("우당탕", SfxLexicon.match("우당탕", ComicMode.MANHWA))
    }

    @Test
    fun `a sentence is never an onomatopoeia`() {
        assertNull(SfxLexicon.match("I never thought it would end", ComicMode.MANHWA))
        assertNull(SfxLexicon.match("그 사람이 내일 온다고 했어", ComicMode.MANHWA))
        assertNull(SfxLexicon.match("저게 뭐야?", ComicMode.MANHWA))
    }

    @Test
    fun `punctuation takes a run out of the effect test`() {
        assertNull(SfxLexicon.match("CRASH!", ComicMode.MANHWA))
        assertNull(SfxLexicon.match("쾅!", ComicMode.MANHWA))
    }

    @Test
    fun `ordinary two syllable words are not effects`() {
        assertNull(SfxLexicon.match("오늘", ComicMode.MANHWA))
        assertNull(SfxLexicon.match("사랑", ComicMode.MANHWA))
        assertNull(SfxLexicon.match("HELLO", ComicMode.MANHWA))
    }
}
