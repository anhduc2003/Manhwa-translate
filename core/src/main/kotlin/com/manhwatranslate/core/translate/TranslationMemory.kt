package com.manhwatranslate.core.translate

import java.util.Collections

/**
 * Remembers finished lines for the life of the app.
 *
 * A webtoon repeats itself: the same shout, the same sound effect and the same line of dialogue
 * turn up page after page and chapter after chapter. Without a memory every one of those is a
 * fresh round trip — quota, latency and a chance for the model to answer differently for the same
 * bubble. With one, the second page of a chapter costs a fraction of the first.
 *
 * The key carries a variant string (backend, target, prompt and glossary fingerprint) so switching
 * the backend or editing the prompt never serves a line translated under the old settings.
 */
class TranslationMemory(
    private val capacity: Int = 2000,
) {
    private data class Key(val variant: String, val script: String, val source: String)

    private val entries: MutableMap<Key, String> = Collections.synchronizedMap(
        object : LinkedHashMap<Key, String>(capacity.coerceAtLeast(16), 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, String>): Boolean =
                size > capacity
        },
    )

    private var hits = 0
    private var misses = 0

    fun get(variant: String, script: String, source: String): String? {
        val value = entries[Key(variant, script, source)]
        if (value != null) hits++ else misses++
        return value
    }

    fun put(variant: String, script: String, source: String, translated: String) {
        if (translated.isBlank()) return
        entries[Key(variant, script, source)] = translated
    }

    fun size(): Int = entries.size

    /** Hit and miss counts since the app started, for the settings screen. */
    fun stats(): Stats = Stats(hits = hits, misses = misses)

    fun clear() {
        entries.clear()
        hits = 0
        misses = 0
    }

    data class Stats(val hits: Int, val misses: Int) {
        val saved: Int get() = hits
    }
}
