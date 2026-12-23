package com.manhwatranslate.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "manhwa_settings")

class SettingsRepository(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        // A backend that no longer exists (the on-device LLM and ONNX NMT were removed) has to
        // fall back to its default instead of failing the whole settings blob and losing the rest.
        coerceInputValues = true
    }

    val settings: Flow<AppSettings> = context.settingsDataStore.data.map { preferences ->
        preferences[SETTINGS_KEY]?.let(::decode) ?: AppSettings()
    }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.settingsDataStore.edit { preferences ->
            val current = preferences[SETTINGS_KEY]?.let(::decode) ?: AppSettings()
            preferences[SETTINGS_KEY] = json.encodeToString(AppSettings.serializer(), transform(current))
        }
    }

    /**
     * Older builds stored the removed OCR providers and pack ids. Rewrite those values before
     * decoding so a reader who had the old on-device/server OCR selected lands on the new EasyOCR
     * engine instead of silently falling back to ML Kit, and keep the rest of their settings intact.
     */
    private fun decode(raw: String): AppSettings? {
        val migrated = raw
            .replace("\"PADDLE_ONNX\"", "\"EASY_OCR\"")
            .replace("\"PADDLE_OCR\"", "\"EASY_OCR\"")
        val parsed = runCatching {
            json.decodeFromString(AppSettings.serializer(), migrated)
        }.getOrNull() ?: return null
        return parsed.copy(onnxOcrPackId = migratePackId(parsed.onnxOcrPackId))
    }

    private fun migratePackId(id: String): String = when (id) {
        "small", "bundled_tiny" -> "latin"
        "ch_v4" -> "chinese"
        "latin", "english", "korean", "japanese", "chinese" -> id
        else -> "latin"
    }

    suspend fun current(): AppSettings = settings.first()

    private companion object {
        val SETTINGS_KEY = stringPreferencesKey("app_settings_v1")
    }
}
