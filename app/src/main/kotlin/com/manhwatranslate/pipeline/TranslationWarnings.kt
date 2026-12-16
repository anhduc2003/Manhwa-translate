package com.manhwatranslate.pipeline

/**
 * Per-region erase measurements are useful in diagnostics, but they are not what a finished
 * translation should tell the reader. A long chapter can produce hundreds of these lines, so the
 * completion summary and the web reader keep them out of the user-facing warnings.
 */
object TranslationWarnings {

    private val qualityDiagnosticPrefixes = listOf(
        "Kiểm tra mask vùng",
        "Chất lượng xoá vùng",
        "Dò chữ bổ sung:",
    )

    fun isQualityDiagnostic(warning: String): Boolean =
        qualityDiagnosticPrefixes.any { warning.startsWith(it) }

    fun userFacing(warnings: Collection<String>): List<String> =
        warnings.filterNot(::isQualityDiagnostic)
}
