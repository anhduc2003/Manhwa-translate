package com.manhwatranslate.ui

import com.manhwatranslate.core.layout.FontLibrary
import com.manhwatranslate.core.layout.FontMode
import com.manhwatranslate.data.AppSettings

/**
 * The face the current settings actually put on the page, in a few words.
 *
 * A translated page looks the same whether the app chose the face or a reader did, so a screenshot
 * of a page with the wrong lettering says nothing about which of the two happened. Naming the face
 * in the page's own header makes that visible where the page is read, without a debug build.
 */
internal fun faceLabelFor(settings: AppSettings): String = when (settings.fontMode) {
    FontMode.AUTO -> "chữ tự động"
    FontMode.SANS -> "Thoại"
    FontMode.SERIF -> "Kể chuyện"
    FontMode.CONDENSED -> "Hét"
    FontMode.MONOSPACE -> "Máy chữ"
    FontMode.CUSTOM -> {
        val picked = FontLibrary.face(settings.bundledFont)
        val name = picked?.displayName
            ?: settings.customFontName.takeIf { it.isNotBlank() }
            ?: "font của bạn"
        if (picked?.italic == true) "$name · nghiêng" else name
    }
}
