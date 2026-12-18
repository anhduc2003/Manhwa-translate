package com.manhwatranslate.data

import com.manhwatranslate.core.model.ThemeMode
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AppSettingsThemeTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    @Test
    fun `a fresh install stays on the dark palette`() {
        assertEquals(ThemeMode.DARK, AppSettings().themeMode)
        assertTrue(AppSettings().themeMode.isDark(isSystemDark = false))
    }

    @Test
    fun `a settings blob written before the option existed decodes to dark`() {
        // The field did not exist in 2.6.38, so old installs must not fail to read their settings.
        val old = """{"comicMode":"MANHWA","target":"VIETNAMESE"}"""
        val decoded = json.decodeFromString(AppSettings.serializer(), old)
        assertEquals(ThemeMode.DARK, decoded.themeMode)
    }

    @Test
    fun `follow the system only when that is the choice`() {
        assertTrue(ThemeMode.SYSTEM.isDark(isSystemDark = true))
        assertFalse(ThemeMode.SYSTEM.isDark(isSystemDark = false))
        assertFalse(ThemeMode.LIGHT.isDark(isSystemDark = true))
        assertTrue(ThemeMode.DARK.isDark(isSystemDark = false))
    }

    @Test
    fun `the choice survives a round trip through the settings blob`() {
        val saved = AppSettings(themeMode = ThemeMode.LIGHT)
        val raw = json.encodeToString(AppSettings.serializer(), saved)
        assertEquals(ThemeMode.LIGHT, json.decodeFromString(AppSettings.serializer(), raw).themeMode)
    }
}
