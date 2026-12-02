package com.manhwatranslate.web

import android.content.Context
import com.manhwatranslate.core.filter.FilterSet
import com.manhwatranslate.core.filter.FilterListParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream

/**
 * Request blocking and page hygiene for manhwa sites. Three open-source lists ship inside the
 * APK, already distilled to hosts and CSS selectors by `tools/build_filters.py`:
 *
 * * EasyList — the main ad list, https://easylist.to (CC BY-SA 3.0).
 * * EasyPrivacy — trackers, https://easylist.to (CC BY-SA 3.0 / GPLv3).
 * * Peter Lowe's list — https://pgl.yoyo.org/adservers.
 *
 * The user can turn each one off in the reader's settings. A small built-in list covers the
 * reader sites' own ad slots and popups that the generic lists miss, and a script cleans ad
 * slots and cookie walls that load no request at all.
 */
class AdBlocker(private val assetReader: (String) -> String?) {

    companion object {
        const val ID_BUILTIN = "builtin"
        const val ID_EASYLIST = "easylist"
        const val ID_EASYPRIVACY = "easyprivacy"
        const val ID_PETER_LOWE = "peterlowe"

        /** Reads the bundled lists straight from the APK's assets, gzipped or not. */
        fun fromAssets(context: Context): AdBlocker = AdBlocker { path ->
            runCatching {
                context.assets.open(path).use { stream ->
                    val buffered = stream.buffered()
                    buffered.mark(2)
                    val magic = ByteArray(2)
                    val read = buffered.read(magic)
                    buffered.reset()
                    if (read == 2 && magic[0] == 0x1f.toByte() && magic[1] == 0x8b.toByte()) {
                        GZIPInputStream(buffered).bufferedReader(Charsets.UTF_8).readText()
                    } else {
                        buffered.reader(Charsets.UTF_8).readText()
                    }
                }
            }.getOrNull()
        }

        val SOURCES = listOf(
            SourceInfo(ID_BUILTIN, "Bộ lọc có sẵn", "Slot quảng cáo của các trang truyện phổ biến", 0),
            SourceInfo(ID_EASYLIST, "EasyList", "Bộ lọc quảng cáo lớn nhất, mã nguồn mở", 1),
            SourceInfo(ID_EASYPRIVACY, "EasyPrivacy", "Chặn mã theo dõi và phân tích", 2),
            SourceInfo(ID_PETER_LOWE, "Peter Lowe", "Danh sách máy chủ quảng cáo", 3),
        )
    }

    data class SourceInfo(val id: String, val label: String, val hint: String, val order: Int)

    private val builtinHosts = listOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
        "amazon-adsystem.com", "adnxs.com", "adsrvr.org", "adform.net", "adroll.com",
        "pubmatic.com", "rubiconproject.com", "openx.net", "criteo.com", "criteo.net",
        "taboola.com", "outbrain.com", "zedo.com", "popads.net", "popcash.net",
        "propellerads.com", "propellerads.net", "onclickads.net", "exoclick.com", "exosrv.com",
        "juicyads.com", "trafficjunky.net", "adsterra.com", "adcash.com", "mgid.com",
        "revcontent.com", "sharethrough.com", "smartadserver.com", "yieldmo.com", "moatads.com",
        "scorecardresearch.com", "quantserve.com", "hotjar.com", "mouseflow.com",
        "mc.yandex.ru", "connect.facebook.net", "bannerads.com", "adspyglass.com",
        "google-analytics.com", "googletagmanager.com", "googletagservices.com",
        "tsyndicate.com", "hilltopads.net", "clickadu.com", "adskeeper.com",
    )

    val builtinFilter = FilterSet(
        id = ID_BUILTIN,
        label = "Bộ lọc có sẵn",
        blockedHosts = builtinHosts.toSet(),
        selectors = listOf(
            "ins.adsbygoogle", ".adsbygoogle", "[id^=\"google_ads\"]", "[id^=\"div-gpt-ad\"]",
            "[class*=\"ad-slot\"]", "[class*=\"advert\"]", "[data-ad-slot]", "[id*=\"taboola\"]",
            "[id*=\"outbrain\"]", ".OUTBRAIN", "[class*=\"sponsored\"]",
            "[data-ad]", "[data-ad-whitelist]", "[data-ad-unit]", "[data-ad-client]",
            "[data-advertisement]", "[data-ads]", "[class*=\"ai-top-bar\"]",
            "iframe[src*=\"doubleclick\"]", "iframe[src*=\"googlesyndication\"]",
            "iframe[src*=\"adservice\"]",
        ),
    )

    private val loaded = ConcurrentHashMap<String, FilterSet>()
    private val loading = AtomicBoolean(false)

    @Volatile
    private var ready = false

    @Volatile
    private var enabledSources: Set<String> = SOURCES.map { it.id }.toSet()

    val isReady: Boolean get() = ready

    fun setEnabledSources(ids: Set<String>) {
        enabledSources = ids
    }

    fun sourceCounts(): Map<String, Int> = SOURCES.associate { source ->
        source.id to when (source.id) {
            ID_BUILTIN -> builtinFilter.domainCount
            else -> loaded[source.id]?.domainCount ?: 0
        }
    }

    /** Loads the bundled lists once in parallel off the UI thread. */
    suspend fun prepare() {
        if (ready || !loading.compareAndSet(false, true)) return
        withContext(Dispatchers.IO) {
            loaded[ID_BUILTIN] = builtinFilter
            coroutineScope {
                listOf(ID_EASYLIST, ID_EASYPRIVACY, ID_PETER_LOWE)
                    .map { id -> async { loadList(id) } }
                    .awaitAll()
            }
            ready = true
        }
    }

    private fun loadList(id: String) {
        val domains = assetReader("filters/$id.domains.bin") ?: return
        val selectors = assetReader("filters/$id.selectors.bin")
        val (plain, scoped) = if (selectors == null) {
            emptyList<String>() to emptyList<FilterSet.ScopedSelector>()
        } else {
            FilterListParser.parseSelectors(selectors.lineSequence())
        }
        loaded[id] = FilterSet(
            id = id,
            label = SOURCES.firstOrNull { it.id == id }?.label ?: id,
            blockedHosts = FilterListParser.parseDomains(domains.lineSequence()),
            selectors = plain,
            scopedSelectors = scoped,
        )
    }

    fun shouldBlock(url: String): Boolean {
        val lower = url.lowercase()
        if (lower.startsWith("data:") || lower.startsWith("about:")) return false
        val host = hostOf(lower) ?: return false
        for (source in activeSources()) {
            if (source.blocksHost(host)) return true
        }
        return false
    }

    /** CSS for this page: the generic lists' selectors plus the site's own slot rules. */
    fun cssFor(url: String): String {
        val host = hostOf(url.lowercase()).orEmpty()
        val parts = ArrayList<String>()
        activeSources().forEach { source ->
            val css = source.cssFor(host)
            if (css.isNotBlank()) parts += css
        }
        parts += COOKIE_SELECTORS
        val joined = parts.joinToString(",").trim()
        if (joined.isEmpty()) return ""
        // A style element needs a rule, not a bare selector list: without the declaration block
        // the browser drops the whole sheet and every selector above hides nothing.
        return "$joined{display:none!important;}"
    }

    private fun activeSources(): List<FilterSet> {
        if (!loaded.containsKey(ID_BUILTIN)) loaded[ID_BUILTIN] = builtinFilter
        return SOURCES.mapNotNull { if (it.id in enabledSources) loaded[it.id] else null }
    }

    private fun hostOf(url: String): String? {
        val start = url.indexOf("://")
        val withoutScheme = if (start >= 0) url.substring(start + 3) else url
        val end = withoutScheme.indexOfFirst { it == '/' || it == '?' || it == ':' }
        val host = if (end >= 0) withoutScheme.substring(0, end) else withoutScheme
        return host.takeIf { it.isNotBlank() && it.contains('.') }
    }

    /** Cleanup script: ad frames, cookie walls, invisible overlay links and popups. */
    val pageScript: String = """
        (function () {
          if (window.__mtCleaner) { window.__mtCleaner(); return; }
          var AD_SELECTORS = [
            'ins.adsbygoogle', '.adsbygoogle', '[id^="google_ads"]', '[id^="div-gpt-ad"]',
            '[class*="ad-slot"]', '[class*="advert"]', '[data-ad-slot]', '[id*="taboola"]',
            '[id*="outbrain"]', '.OUTBRAIN', '[class*="sponsored"]',
            '[data-ad]', '[data-ad-whitelist]', '[data-ad-unit]', '[data-ad-client]',
            '[data-advertisement]', '[data-ads]', '[class*="ai-top-bar"]',
            'iframe[src*="doubleclick"]', 'iframe[src*="googlesyndication"]',
            'iframe[src*="adservice"]'
          ];
          var COOKIE_TEXT = ['cookie', 'chấp nhận', 'đồng ý', 'accept all', 'consent'];
          var removed = 0;

          function visible(el) {
            var style = window.getComputedStyle(el);
            if (style.display === 'none' || style.visibility === 'hidden') return false;
            var rect = el.getBoundingClientRect();
            return rect.width > 1 && rect.height > 1;
          }

          function clean() {
            AD_SELECTORS.forEach(function (selector) {
              try {
                document.querySelectorAll(selector).forEach(function (el) {
                  el.style.setProperty('display', 'none', 'important');
                  removed++;
                });
              } catch (error) {}
            });

            document.querySelectorAll('a').forEach(function (anchor) {
              var style = window.getComputedStyle(anchor);
              var rect = anchor.getBoundingClientRect();
              var transparent = style.opacity === '0' || style.visibility === 'hidden';
              var offscreen = rect.right < -500 || (rect.width < 10 && rect.height < 10 && anchor.querySelectorAll('img').length === 0);
              var overlay = rect.width > 120 && rect.height > 120 && rect.left <= 2 && rect.top <= 2 && style.position === 'fixed';
              if ((transparent || offscreen) && anchor.querySelectorAll('img,div').length > 0) {
                anchor.remove();
                removed++;
              } else if (overlay && anchor.getAttribute('target') === '_blank') {
                anchor.remove();
                removed++;
              }
            });

            document.querySelectorAll('div,section,aside').forEach(function (el) {
              if (el.dataset.mtChecked) return;
              var text = (el.innerText || '').toLowerCase();
              if (text.length > 400) return;
              var hits = COOKIE_TEXT.filter(function (word) { return text.indexOf(word) >= 0; }).length;
              if (hits >= 2 && visible(el)) {
                el.style.setProperty('display', 'none', 'important');
                document.documentElement.style.setProperty('overflow', 'auto', 'important');
                el.dataset.mtChecked = '1';
                removed++;
              }
            });

            return removed;
          }

          window.__mtCleaner = function () {
            try { return clean(); } catch (error) { return 0; }
          };
          window.__mtCleaner();
          if (!window.__mtObserver) {
            window.__mtObserver = new MutationObserver(function () {
              if (window.__mtCleanTimer) return;
              var waitMs = (window.__mtAutoConfig && window.__mtAutoConfig.cleanerDebounceMs) || 240;
              window.__mtCleanTimer = setTimeout(function () {
                window.__mtCleanTimer = null;
                window.__mtCleaner();
              }, waitMs);
            });
            window.__mtObserver.observe(document.documentElement, { childList: true, subtree: true });
          }
        })();
    """.trimIndent()

    /**
     * Finds the chapter images on the page and swaps in the translated ones. The app reads the
     * list from `__mtScan`, downloads and translates each image itself, then calls `__mtApply`
     * with the local URL of the result. Images are fetched natively rather than read from a
     * canvas because a canvas holding a cross-origin image is tainted and `toDataURL` throws.
     */
    val imageBridgeScript: String = """
        (function () {
          if (window.__mtReader) return 0;
          window.__mtReader = true;
          var MT_MAX_ATTEMPTS = 2;
          window.__mtImages = [];
          window.__mtMeta = [];
          window.__mtDoneSrc = window.__mtDoneSrc || {};

          function mtResolveUrl(raw) {
            if (!raw) return '';
            raw = String(raw).trim();
            if (!raw || raw.indexOf('data:') === 0 || raw.indexOf('blob:') === 0) return '';
            try {
              var resolved = new URL(raw, window.location.href).href;
              return resolved.indexOf('http') === 0 ? resolved : '';
            } catch (e) {
              return raw.indexOf('http') === 0 ? raw : '';
            }
          }

          function mtIsPlaceholder(url) {
            if (!url) return true;
            if (/\.(gif|svg)(\?|$)/i.test(url)) return true;
            return /(placeholder|loading|spinner|blank|spacer|lazy-load)/i.test(url);
          }

          function mtBestSrc(img) {
            var cfg = window.__mtAutoConfig || {};
            var lazyRescue = cfg.lazyRescue !== false;
            var direct = mtResolveUrl(img.currentSrc || img.src || '');
            if (direct && !mtIsPlaceholder(direct)) return direct;
            if (lazyRescue) {
              var attrs = ['data-src', 'data-original', 'data-lazy-src', 'data-url', 'data-cfsrc'];
              for (var k = 0; k < attrs.length; k++) {
                var candidate = mtResolveUrl(img.getAttribute(attrs[k]));
                if (candidate && !mtIsPlaceholder(candidate)) return candidate;
              }
              var srcset = img.getAttribute('data-srcset') || img.getAttribute('srcset') || '';
              if (!srcset && img.parentElement && img.parentElement.tagName === 'PICTURE') {
                var sources = img.parentElement.querySelectorAll('source');
                for (var s = 0; s < sources.length; s++) {
                  srcset = sources[s].getAttribute('data-srcset') || sources[s].getAttribute('srcset') || '';
                  if (srcset) break;
                }
              }
              if (srcset) {
                var firstSet = srcset.split(',')[0].trim().split(/\s+/)[0];
                var fromSet = mtResolveUrl(firstSet);
                if (fromSet && !mtIsPlaceholder(fromSet)) return fromSet;
              }
            }
            return direct && !/\.(gif|svg)(\?|$)/i.test(direct) ? direct : '';
          }

          /**
           * A chapter page is a strip of artwork; the site's logo, flat ad banners and the
           * reaction GIFs in the comments are not. Wide first/intro panels (e.g. 800x550) on
           * narrow phone viewports are still real chapter pages and must never be skipped.
           */
          function mtWorthTranslating(img, src) {
            if (/\.(gif|svg)(\?|$)/i.test(src)) return false;
            var rect = img.getBoundingClientRect();
            var parentRect = img.parentElement ? img.parentElement.getBoundingClientRect() : rect;
            var colWidth = Math.max(rect.width || 0, parentRect.width || 0);
            var hintText = (img.alt || '') + ' ' + (img.className || '') + ' ' + src;
            var isUiAsset = /(^|[^a-z])(logo|avatar|icon|badge|emoji)([^a-z]|$)/i.test(hintText);
            if (rect.width > 0 && rect.height > 0 && rect.width < 150 && rect.height < 150) return false;
            var nw = img.naturalWidth || 0;
            var nh = img.naturalHeight || 0;
            if (nw > 0 && nh > 0) {
              if (nw < 240 || nh < 180) return false;
              if (nw >= nh * 2.6 && nh <= 280) return false;
              if (rect.width > 0 && rect.height > 0 && rect.width * rect.height < 55000) return false;
              return true;
            }
            if (img.complete && nw === 0) {
              return colWidth >= 220 && !isUiAsset;
            }
            // Lazy images inside object-contain / w-full wrappers can report rect.width === 0 before
            // entering the viewport while their wrapper already spans the reading column.
            if (rect.width >= 220) return true;
            var looksLikeChapter = img.getAttribute('loading') === 'lazy' ||
              /(object-contain|w-full|chapter|page|comic|manga|manhwa)/i.test(hintText);
            return looksLikeChapter && colWidth >= 220 && !isUiAsset;
          }

          function mtSwap(img, origSrc, url) {
            if (img.__mtOriginal === undefined) img.__mtOriginal = origSrc || img.currentSrc || img.src;
            img.removeAttribute('srcset');
            img.removeAttribute('sizes');
            img.setAttribute('loading', 'eager');
            img.loading = 'eager';
            img.removeAttribute('data-src');
            img.removeAttribute('data-srcset');
            img.removeAttribute('data-original');
            img.removeAttribute('data-lazy-src');
            img.removeAttribute('data-url');
            img.removeAttribute('data-cfsrc');
            img.style.transition = 'opacity .2s ease';
            img.style.opacity = '0.65';
            var revealed = false;
            var reveal = function () {
              if (revealed) return;
              revealed = true;
              img.style.opacity = '1';
            };
            img.addEventListener('load', reveal, { once: true });
            // A page whose bytes are gone must not leave a broken or half-faded frame: put the
            // site's own image back and let the next press try again.
            img.addEventListener('error', function () {
              revealed = true;
              if (img.__mtOriginal) img.src = img.__mtOriginal;
              img.__mtTranslated = false;
              img.__mtQueued = false;
              img.__mtFails = (img.__mtFails || 0) + 1;
              img.style.opacity = '1';
            }, { once: true });
            var revealMs = (window.__mtAutoConfig && window.__mtAutoConfig.revealDelayMs) || 600;
            setTimeout(reveal, revealMs);
            img.src = url;
            img.__mtTranslated = true;
            img.__mtQueued = true;
          }

          // retryFailed is set by the reader's own button: the auto scan gives up on an image
          // after MT_MAX_ATTEMPTS so a dead one cannot be re-read every second, and a press asks
          // for them again.
          window.__mtScan = function (retryFailed) {
            var found = [];
            var images = document.querySelectorAll('img');
            for (var i = 0; i < images.length; i++) {
              var img = images[i];
              if (img.__mtTranslated || img.__mtQueued) continue;
              // A page the reader already failed twice is left exactly as the site served it: the
              // scan runs every second while the chapter is open, and offering a dead image again
              // on every pass keeps a decode that ran out of memory running until the app is killed.
              if (!retryFailed && (img.__mtFails || 0) >= MT_MAX_ATTEMPTS) continue;
              var src = mtBestSrc(img);
              if (!src) continue;
              if (!mtWorthTranslating(img, src)) continue;
              if (window.__mtDoneSrc && window.__mtDoneSrc[src]) {
                mtSwap(img, src, window.__mtDoneSrc[src]);
                continue;
              }
              var box = img.getBoundingClientRect();
              found.push({
                i: window.__mtImages.length,
                src: src,
                w: Math.round(box.width),
                h: Math.round(box.height)
              });
              img.__mtQueued = true;
              window.__mtImages.push(img);
              window.__mtMeta.push(src);
            }
            return JSON.stringify(found);
          };
          window.__mtApply = function (index, url) {
            var img = window.__mtImages[index];
            var origSrc = window.__mtMeta[index];
            if ((!img || !img.isConnected) && origSrc) {
              var live = document.querySelectorAll('img');
              for (var k = 0; k < live.length; k++) {
                if (!live[k].__mtTranslated && mtBestSrc(live[k]) === origSrc) {
                  img = live[k];
                  window.__mtImages[index] = img;
                  break;
                }
              }
            }
            if (!img) return false;
            if (origSrc && window.__mtDoneSrc) window.__mtDoneSrc[origSrc] = url;
            mtSwap(img, origSrc, url);
            return true;
          };
          window.__mtFail = function (index) {
            var img = window.__mtImages[index];
            if (!img) return false;
            img.__mtQueued = false;
            img.__mtFails = (img.__mtFails || 0) + 1;
            return true;
          };
          window.__mtReset = function () {
            var restored = 0;
            for (var i = 0; i < window.__mtImages.length; i++) {
              var img = window.__mtImages[i];
              if (!img) continue;
              if (img.__mtOriginal) {
                img.src = img.__mtOriginal;
                restored++;
              }
              img.__mtTranslated = false;
              img.__mtQueued = false;
              img.__mtFails = 0;
              img.style.opacity = '1';
            }
            window.__mtImages = [];
            window.__mtMeta = [];
            window.__mtDoneSrc = {};
            return restored;
          };
        })();
    """.trimIndent()

    private val COOKIE_SELECTORS =
        "[class*=\"cookie-consent\"], [id*=\"cookie-consent\"], [class*=\"cookie-banner\"], " +
            "[id*=\"cookie-banner\"], [class*=\"cookie-notice\"], .cc-window, .fc-consent-root, " +
            "[class*=\"gdpr\"], [id*=\"gdpr\"]"
}
