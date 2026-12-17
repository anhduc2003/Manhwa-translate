package com.manhwatranslate.data

import com.manhwatranslate.core.model.ComicMode
import com.manhwatranslate.core.model.ComicModePreference
import com.manhwatranslate.core.model.SourceLanguage
import com.manhwatranslate.core.model.SourceScript
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AppSettingsModeTest {

    @Test
    fun `switching modes keeps each mode's source choice`() {
        val manhwa = AppSettings().switchComicMode(ComicMode.MANHWA)
        assertEquals(SourceLanguage.AUTO, manhwa.sourceLanguage)

        val manga = manhwa.switchComicMode(ComicMode.MANGA)
        assertEquals(ComicMode.MANGA, manga.comicMode)
        assertEquals(SourceLanguage.JAPANESE, manga.sourceLanguage)
        assertEquals(SourceScript.JAPANESE, manga.sourceScript)

        val back = manga.switchComicMode(ComicMode.MANHWA)
        assertEquals(ComicMode.MANHWA, back.comicMode)
        assertEquals(SourceLanguage.AUTO, back.sourceLanguage)
    }

    @Test
    fun `a Spanish manhwa keeps its language when returning from manga`() {
        val spanish = AppSettings(
            sourceLanguage = SourceLanguage.SPANISH,
            sourceScript = SourceScript.LATIN,
        )
        val manga = spanish.switchComicMode(ComicMode.MANGA)
        val back = manga.switchComicMode(ComicMode.MANHWA)
        assertEquals(SourceLanguage.SPANISH, back.sourceLanguage)
        assertEquals(SourceScript.LATIN, back.sourceScript)
    }

    @Test
    fun `the pipeline and prompt both receive the selected mode`() {
        val manga = AppSettings().switchComicMode(ComicMode.MANGA)
        assertEquals(ComicMode.MANGA, manga.toPipelineOptions().comicMode)
        assertEquals(ComicMode.MANGA, manga.toTranslationTuning().comicMode)
        assertEquals(SourceScript.JAPANESE, manga.toPipelineOptions().script)
    }
}

class AppSettingsAutoModeTest {

    @Test
    fun `auto is the default for a fresh install`() {
        assertEquals(ComicModePreference.AUTO, AppSettings().comicModePreference)
    }

    @Test
    fun `picking a concrete mode pins it, and auto releases the pin`() {
        val manga = AppSettings().withComicModePreference(ComicModePreference.MANGA)
        assertEquals(ComicModePreference.MANGA, manga.comicModePreference)
        assertEquals(ComicMode.MANGA, manga.comicMode)
        assertEquals(SourceLanguage.JAPANESE, manga.sourceLanguage)

        val auto = manga.withComicModePreference(ComicModePreference.AUTO)
        assertEquals(ComicModePreference.AUTO, auto.comicModePreference)
        assertEquals(ComicMode.MANGA, auto.comicMode)
        assertEquals(SourceLanguage.AUTO, auto.sourceLanguage)
        assertEquals(SourceScript.AUTO, auto.toPipelineOptions().script)
    }

    @Test
    fun `the pipeline receives the preference and the manga colour policy`() {
        val settings = AppSettings().withComicModePreference(ComicModePreference.MANGA)
        val options = settings.toPipelineOptions()
        assertEquals(ComicModePreference.MANGA, options.comicModePreference)
        assertEquals(false, options.colorizeManga)
        assertEquals(ComicMode.MANGA, options.comicMode)
    }
}
