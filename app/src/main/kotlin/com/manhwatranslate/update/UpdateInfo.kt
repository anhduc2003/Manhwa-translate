package com.manhwatranslate.update

/** One published release that is newer than the installed app. */
data class UpdateInfo(
    val versionName: String,
    val tagName: String,
    val title: String,
    val notes: String,
    val publishedAt: String,
    val apkName: String,
    val apkUrl: String,
    val apkSize: Long,
    val sha256Url: String?,
    val htmlUrl: String,
    val abiLabel: String,
)

/** A line of the release notes, already stripped of markdown. */
data class UpdateNote(val text: String)

object UpdateVersions {

    /** Compares dotted version names numerically: 2.6.50 > 2.6.49, 2.7 > 2.6.99. */
    fun isNewer(candidate: String, current: String): Boolean {
        val a = parse(candidate)
        val b = parse(current)
        val size = maxOf(a.size, b.size)
        for (i in 0 until size) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    fun parse(version: String): List<Int> =
        version.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
            .split('.')
            .map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }

    /** Picks the APK that matches the phone's ABI, falling back to the universal build. */
    fun chooseApk(names: List<String>, abis: List<String>): String? {
        val wanted = listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        for (abi in abis) {
            if (abi !in wanted) continue
            names.firstOrNull { it.contains("-$abi-") }?.let { return it }
        }
        return names.firstOrNull { it.contains("-universal-") } ?: names.firstOrNull()
    }

    /**
     * The notes shown in the update dialog: the "What's Changed" list when the release has one,
     * otherwise the first lines of the body. The release body also carries install instructions
     * for the APK (certificate, vivo workarounds) that belong on the release page, not in a
     * one-tap update dialog.
     */
    fun notes(body: String): List<UpdateNote> {
        val lines = body.lines().map { it.trim() }
        val start = lines.indexOfFirst { it.startsWith("## What's Changed", ignoreCase = true) }
        val source = if (start >= 0) {
            lines.drop(start + 1).takeWhile { line ->
                !line.startsWith("**Full Changelog**", ignoreCase = true) && !line.startsWith("## ")
            }
        } else {
            lines
        }
        return source.mapNotNull { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("<!--") || line.startsWith("```")) return@mapNotNull null
            val text = clean(line.removePrefix("* ").removePrefix("- "))
            if (text.isBlank()) null else UpdateNote(text)
        }.take(14)
    }

    private fun clean(text: String): String {
        var t = text
        // "* title by @user in https://github.com/..." -> "title"
        val byIndex = t.lastIndexOf(" by @")
        if (byIndex > 0 && t.contains(" in http")) t = t.substring(0, byIndex)
        t = t.replace("**", "").replace("__", "").replace("`", "")
        t = t.replace(Regex("\\[([^]]+)]\\([^)]+\\)"), "$1")
        return t.trim()
    }
}
