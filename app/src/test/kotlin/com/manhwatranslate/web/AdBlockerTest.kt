package com.manhwatranslate.web

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AdBlockerTest {

    private val blocker = AdBlocker({ null })

    @Test
    fun `the built-in list blocks known ad hosts and their subdomains`() {
        assertTrue(blocker.builtinFilter.blocksHost("pagead2.googlesyndication.com"))
        assertTrue(blocker.builtinFilter.blocksHost("securepubads.g.doubleclick.net"))
        assertTrue(blocker.builtinFilter.blocksHost("cdn.taboola.com"))
        assertTrue(blocker.builtinFilter.blocksHost("s.adsterra.com"))
        assertTrue(blocker.builtinFilter.blocksHost("www.google-analytics.com"))
    }

    @Test
    fun `chapter images and ordinary assets pass`() {
        assertFalse(blocker.shouldBlock("https://cdn.mangasite.com/chapters/12/001.jpg"))
        assertFalse(blocker.shouldBlock("https://cdn.mangasite.com/assets/style.css"))
        assertFalse(blocker.shouldBlock("https://mangasite.com/chapter/12/"))
        assertFalse(blocker.shouldBlock("data:image/png;base64,AAAA"))
        assertFalse(blocker.shouldBlock("about:blank"))
    }

    @Test
    fun `blocking can be limited to the built-in list`() {
        blocker.setEnabledSources(setOf(AdBlocker.ID_BUILTIN))
        assertTrue(blocker.shouldBlock("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js"))
        blocker.setEnabledSources(emptySet())
        assertFalse(blocker.shouldBlock("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js"))
    }

    @Test
    fun `the injected stylesheet is a real rule, not a bare selector list`() {
        val css = blocker.cssFor("https://omegascans.org/series/sticky-rangers/chapter-1")

        assertTrue(css.endsWith("{display:none!important;}"), "a style element needs a declaration block")
        assertTrue(css.contains("[data-ad-whitelist]"))
        assertTrue(css.contains("[class*=\"ai-top-bar\"]"))
        assertTrue(css.contains("[class*=\"cookie-consent\"]"))
    }

    @Test
    fun `the cleaning script targets ads, cookie walls and hidden links`() {
        val script = AdBlocker({ null }).pageScript
        assertTrue(script.contains("adsbygoogle"))
        assertTrue(script.contains("cookie"))
        assertTrue(script.contains("MutationObserver"))
        assertTrue(script.contains("getBoundingClientRect"))
    }

    @Test
    fun `the image bridge exposes the calls the page needs`() {
        val script = AdBlocker({ null }).imageBridgeScript
        assertTrue(script.contains("__mtScan"))
        assertTrue(script.contains("__mtApply"))
        assertTrue(script.contains("__mtReset"))
        assertTrue(script.contains("__mtFocusImage"))
        assertTrue(script.contains("__mtWatchScroll"))
        assertTrue(script.contains("JSON.stringify"))
        assertFalse(script.contains("toDataURL"))
        assertFalse(script.contains("ManhwaTranslate.submit"))
    }

    @Test
    fun `every shipped source has a label and an id`() {
        assertTrue(AdBlocker.SOURCES.size >= 4)
        assertTrue(AdBlocker.SOURCES.all { it.label.isNotBlank() && it.id.isNotBlank() })
    }

    @Test
    fun `the bridge picks the sharpest lazy source instead of the first URL`() {
        val bridge = AdBlocker { null }.imageBridgeScript
        assertFalse(
            bridge.contains("srcset.split(',')[0]"),
            "the first srcset entry is usually the smallest and made pages soft",
        )
        assertTrue(bridge.contains("mtParseSrcset"), "srcset descriptors must be parsed")
        assertTrue(bridge.contains("mtPickSource"), "lazy/data-src/srcset candidates must be compared")
        assertTrue(bridge.contains("data-srcset"), "the lazy srcset must be considered")
        assertTrue(bridge.contains("devicePixelRatio"), "the picker should know how wide the column is")
        assertTrue(bridge.contains("__mtPictureSources"), "<picture> sources must be released on swap")
        assertTrue(bridge.contains("mtReleasePicture"), "<picture> sources must be restored on reset")
    }

    @Test
    fun `reader scripts do not discard wide first pages or scrolled containers`() {
        val cleaner = AdBlocker { null }.pageScript
        val bridge = AdBlocker { null }.imageBridgeScript
        assertFalse(cleaner.contains("rect.top < -50"), "scrolling past page 1 must not remove containers")
        assertFalse(bridge.contains("nh <= 700"), "wide short intro panels must not be dropped")
        assertTrue(bridge.contains("mtBestSrc"), "lazy/srcset/placeholder fallback should resolve page URLs")
        assertTrue(bridge.contains("setAttribute('loading', 'eager')"), "applied translated images should load eagerly")
        assertTrue(bridge.contains("__mtDoneSrc"), "re-rendered chapter nodes should keep translated artwork")
    }
}
