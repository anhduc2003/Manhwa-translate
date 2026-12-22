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
          // A stored page may have been served with a signed query that changes between visits;
          // the path without query/fragment is the stable key.
          window.__mtDoneFor = function (url) {
            if (!url || !window.__mtDoneSrc) return null;
            var exact = window.__mtDoneSrc[url];
            if (exact) return exact;
            var path = String(url).split('#')[0].split('?')[0];
            return window.__mtDoneSrc[path] || null;
          };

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

          /**
           * One srcset entry list. A URL may itself contain a comma, so the string is walked
           * instead of split on every comma: a URL ends at whitespace and its descriptor ends at
           * the next comma. This is what lets the picker see the 1600w entry that the old
           * split(',')[0] threw away.
           */
          function mtParseSrcset(value) {
            var text = String(value || '');
            var out = [];
            var i = 0;
            while (i < text.length) {
              while (i < text.length && /[\s,]/.test(text.charAt(i))) i++;
              var urlStart = i;
              while (i < text.length && !/\s/.test(text.charAt(i))) i++;
              var url = text.slice(urlStart, i).replace(/,$/, '');
              while (i < text.length && /\s/.test(text.charAt(i))) i++;
              var descriptorStart = i;
              while (i < text.length && text.charAt(i) !== ',') i++;
              var descriptor = text.slice(descriptorStart, i).trim();
              var resolved = mtResolveUrl(url);
              if (resolved) out.push({ url: resolved, descriptor: descriptor });
              if (i < text.length && text.charAt(i) === ',') i++;
            }
            return out;
          }

          function mtDescriptorWidth(descriptor, img) {
            if (!descriptor) return 0;
            var value = parseFloat(descriptor);
            if (!isFinite(value) || value <= 0) return 0;
            if (/x$/i.test(descriptor)) {
              var base = img.naturalWidth || img.width || 0;
              return base > 0 ? Math.round(base * value) : 0;
            }
            return Math.round(value);
          }

          /**
           * Whether a <picture> source applies to this screen. The browser only considers the
           * first source whose media query matches and whose type it can decode, so taking every
           * source at once can pick a desktop crop for a phone (or an AVIF the WebView cannot
           * decode) and replace the image the browser had already chosen.
           */
          function mtSourceApplies(source) {
            var media = source.getAttribute('media');
            if (media) {
              try {
                if (window.matchMedia && !window.matchMedia(media).matches) return false;
              } catch (error) {
                return false;
              }
            }
            var type = source.getAttribute('type');
            return !type || /^image\/(jpeg|jpg|png|gif|webp|avif|bmp)$/i.test(type);
          }

          /**
           * The URLs an image can be downloaded from, parsed once per image.
           *
           * The scan runs every second and on every scroll, and parsing srcset and resolving
           * every URL for every image on the page was the bulk of that work. The candidates only
           * change when the image's attributes or the viewport do, so they are cached on the node
           * and the layout-dependent choice is made fresh on each call.
           */
          function mtPickCandidates(img, lazyRescue) {
            var picture = img.parentElement && img.parentElement.tagName === 'PICTURE' ? img.parentElement : null;
            var sources = picture ? picture.querySelectorAll('source') : [];
            var setAttrs = ['data-srcset', 'srcset'];
            var lazyAttrs = ['data-src', 'data-original', 'data-lazy-src', 'data-url', 'data-cfsrc'];
            var parts = [
              lazyRescue ? '1' : '0',
              img.currentSrc || '',
              img.src || '',
              img.naturalWidth || 0,
              window.innerWidth || 0
            ];
            for (var a = 0; a < setAttrs.length; a++) parts.push(img.getAttribute(setAttrs[a]) || '');
            for (var k = 0; k < lazyAttrs.length; k++) parts.push(img.getAttribute(lazyAttrs[k]) || '');
            for (var s = 0; s < sources.length; s++) {
              parts.push(
                sources[s].getAttribute('media') || '',
                sources[s].getAttribute('type') || '',
                sources[s].getAttribute('data-srcset') || '',
                sources[s].getAttribute('srcset') || ''
              );
            }
            var key = parts.join('\u0001');
            var cached = img.__mtPickCache;
            if (cached && cached.key === key) return cached;

            var lazy = [];
            var known = [];
            var seen = {};

            function entryFor(url, width) {
              var resolved = mtResolveUrl(url);
              if (!resolved || mtIsPlaceholder(resolved)) return null;
              var entry = seen[resolved];
              if (!entry) {
                entry = { url: resolved, width: width || 0 };
                seen[resolved] = entry;
              } else if ((width || 0) > entry.width) {
                entry.width = width || 0;
              }
              return entry;
            }

            function addLazy(url) {
              var entry = entryFor(url, 0);
              if (!entry) return;
              entry.lazy = true;
              if (lazy.indexOf(entry) < 0) lazy.push(entry);
            }

            function addKnown(url, width) {
              var entry = entryFor(url, width);
              if (entry && known.indexOf(entry) < 0) known.push(entry);
            }

            var current = mtResolveUrl(img.currentSrc || img.src || '');
            var currentWidth = img.naturalWidth || 0;

            if (lazyRescue) {
              var pictureMatched = false;
              if (picture) {
                for (var s2 = 0; s2 < sources.length && !pictureMatched; s2++) {
                  if (!mtSourceApplies(sources[s2])) continue;
                  var sourceSet = sources[s2].getAttribute('data-srcset') || sources[s2].getAttribute('srcset') || '';
                  if (!sourceSet) continue;
                  var parsed = mtParseSrcset(sourceSet);
                  var before = known.length;
                  for (var p = 0; p < parsed.length; p++) {
                    addKnown(parsed[p].url, mtDescriptorWidth(parsed[p].descriptor, img));
                  }
                  pictureMatched = known.length > before;
                }
              }
              // The img's own srcset only applies when no picture source is selected.
              if (!pictureMatched) {
                for (var a2 = 0; a2 < setAttrs.length; a2++) {
                  var entries = mtParseSrcset(img.getAttribute(setAttrs[a2]) || '');
                  for (var e = 0; e < entries.length; e++) {
                    addKnown(entries[e].url, mtDescriptorWidth(entries[e].descriptor, img));
                  }
                }
              }
              for (var k2 = 0; k2 < lazyAttrs.length; k2++) addLazy(img.getAttribute(lazyAttrs[k2]));
            }

            if (current) addKnown(current, currentWidth);
            if (!current) addKnown(img.src, 0);

            var cache = { key: key, known: known, lazy: lazy };
            img.__mtPickCache = cache;
            return cache;
          }

          /**
           * The URL the pipeline should download. A lazy chapter usually has a small thumbnail in
           * src/currentSrc and the real strip in data-src, srcset or a <picture> source; keeping
           * the first URL found was why translated pages came back soft and then got stretched
           * over the reading column.
           */
          function mtPickSource(img) {
            var cfg = window.__mtAutoConfig || {};
            var lazyRescue = cfg.lazyRescue !== false;
            var rect = img.getBoundingClientRect();
            var parentRect = img.parentElement ? img.parentElement.getBoundingClientRect() : rect;
            var cssWidth = rect.width > 0 ? rect.width : (parentRect.width || 0);
            var dpr = window.devicePixelRatio || 1;
            // The physical pixels the column shows are the sharpness floor: below that the
            // browser upscales and the page goes soft, above it the extra bytes buy nothing at
            // the normal reading zoom.
            var needed = cssWidth > 0 ? Math.round(cssWidth * dpr) : 0;
            var current = mtResolveUrl(img.currentSrc || img.src || '');
            var currentWidth = img.naturalWidth || 0;
            // The browser already evaluated the <picture> media/type rules and any srcset when
            // it chose currentSrc. If that image is at least as wide as the column, it is the
            // right artwork and re-picking another source can only replace it with a different
            // crop (the desktop variant of a <picture>, for example).
            if (current && currentWidth > 0 && needed > 0 && currentWidth >= needed) {
              return { url: current, width: currentWidth };
            }

            var candidates = mtPickCandidates(img, lazyRescue);
            var known = candidates.known;
            var lazy = candidates.lazy;

            var covered = known.filter(function (c) { return needed > 0 && c.width >= needed; })
              .sort(function (a, b) { return a.width - b.width; })[0];
            if (covered) return covered;
            var bestKnown = known.filter(function (c) { return c.width > 0; })
              .sort(function (a, b) { return b.width - a.width; })[0] || null;
            // data-src/cfsrc is the real strip on every lazy theme. Take it when the declared
            // URLs cannot cover the column, but keep the largest declared one when it almost can.
            if (lazy.length > 0 && (!bestKnown || !needed || bestKnown.width < needed * 0.85)) {
              return lazy[0];
            }
            if (bestKnown) return bestKnown;
            if (known.length > 0) return known[0];
            return null;
          }

          /** The picked URL only; kept for the apply fallback and for the script's own tests. */
          function mtBestSrc(img) {
            var pick = mtPickSource(img);
            return pick ? pick.url : '';
          }

          /**
           * A chapter page is a strip of artwork; the site's logo, flat ad banners and the
           * reaction GIFs in the comments are not. Wide first/intro panels (e.g. 800x550) on
           * narrow phone viewports are still real chapter pages and must never be skipped.
           */
          function mtWorthTranslating(img, pick) {
            if (!pick || /\.(gif|svg)(\?|$)/i.test(pick.url)) return false;
            var cfg = window.__mtAutoConfig || {};
            // The policy the app sends carries the thresholds; the fallbacks keep the script
            // working on a page where the config was not injected.
            var minCol = cfg.minColWidth > 0 ? cfg.minColWidth : 220;
            var minArea = cfg.minArea > 0 ? cfg.minArea : 55000;
            var rect = img.getBoundingClientRect();
            var parentRect = img.parentElement ? img.parentElement.getBoundingClientRect() : rect;
            var colWidth = Math.max(rect.width || 0, parentRect.width || 0);
            var hintText = (img.alt || '') + ' ' + (img.className || '') + ' ' + pick.url;
            var isUiAsset = /(^|[^a-z])(logo|avatar|icon|badge|emoji)([^a-z]|$)/i.test(hintText);
            // A hidden logo has no layout box but still reports its natural size, so the size
            // checks below would accept it as a page. The name is the only signal it is chrome;
            // a visible chapter image whose URL happens to contain "icon" must still be read.
            if (isUiAsset && rect.width === 0) return false;
            if (rect.width > 0 && rect.height > 0 && rect.width < 150 && rect.height < 150) return false;
            var nw = img.naturalWidth || 0;
            var nh = img.naturalHeight || 0;
            // A small current image is a page when the URL we picked for it is larger: that is
            // exactly what a lazy thumbnail over a full-resolution data-src looks like.
            var chosenWidth = pick.width || 0;
            if (nw > 0 && nh > 0) {
              var rescued = chosenWidth >= 480 || pick.lazy === true;
              if ((nw < 240 || nh < 180) && !rescued) return false;
              if (nw >= nh * 2.6 && nh <= 280) return false;
              if (rect.width > 0 && rect.height > 0 && rect.width * rect.height < minArea) return false;
              return true;
            }
            if (img.complete && nw === 0) {
              return colWidth >= minCol && !isUiAsset;
            }
            // Lazy images inside object-contain / w-full wrappers can report rect.width === 0 before
            // entering the viewport while their wrapper already spans the reading column.
            if (rect.width >= minCol) return true;
            var looksLikeChapter = img.getAttribute('loading') === 'lazy' ||
              /(object-contain|w-full|chapter|page|comic|manga|manhwa)/i.test(hintText);
            return looksLikeChapter && colWidth >= minCol && !isUiAsset;
          }

          function mtRememberAttribute(img, name) {
            if (!img.__mtAttrs) img.__mtAttrs = {};
            if (!(name in img.__mtAttrs)) img.__mtAttrs[name] = img.getAttribute(name);
          }

          function mtRestoreAttributes(img) {
            var saved = img.__mtAttrs;
            if (!saved) return;
            for (var name in saved) {
              if (!Object.prototype.hasOwnProperty.call(saved, name)) continue;
              if (saved[name] === null) img.removeAttribute(name);
              else img.setAttribute(name, saved[name]);
            }
            img.__mtAttrs = null;
          }

          /**
           * A <picture> keeps serving its <source> srcsets over the img src, so dropping only the
           * img's srcset leaves the site's own artwork on screen. The sources are restored when
           * the reader clears the translation.
           */
          function mtReleasePicture(img) {
            var picture = img.parentElement && img.parentElement.tagName === 'PICTURE' ? img.parentElement : null;
            if (!picture || img.__mtPictureSources) return;
            var saved = [];
            var sources = picture.querySelectorAll('source');
            for (var s = 0; s < sources.length; s++) {
              var el = sources[s];
              saved.push({
                el: el,
                srcset: el.getAttribute('srcset'),
                dataSrcset: el.getAttribute('data-srcset'),
                media: el.getAttribute('media'),
                type: el.getAttribute('type')
              });
              el.removeAttribute('srcset');
              el.removeAttribute('data-srcset');
              el.removeAttribute('media');
              el.removeAttribute('type');
            }
            img.__mtPictureSources = saved;
          }

          function mtRestorePicture(img) {
            var saved = img.__mtPictureSources;
            if (!saved) return;
            for (var s = 0; s < saved.length; s++) {
              var entry = saved[s];
              if (!entry.el) continue;
              if (entry.srcset === null) entry.el.removeAttribute('srcset');
              else entry.el.setAttribute('srcset', entry.srcset);
              if (entry.dataSrcset === null) entry.el.removeAttribute('data-srcset');
              else entry.el.setAttribute('data-srcset', entry.dataSrcset);
              if (entry.media === null) entry.el.removeAttribute('media');
              else entry.el.setAttribute('media', entry.media);
              if (entry.type === null) entry.el.removeAttribute('type');
              else entry.el.setAttribute('type', entry.type);
            }
            img.__mtPictureSources = null;
          }

          function mtSwap(img, origSrc, url) {
            if (img.__mtOriginal === undefined) img.__mtOriginal = origSrc || img.currentSrc || img.src;
            var wiped = ['srcset', 'sizes', 'data-src', 'data-srcset', 'data-original',
              'data-lazy-src', 'data-url', 'data-cfsrc', 'loading'];
            for (var w = 0; w < wiped.length; w++) {
              mtRememberAttribute(img, wiped[w]);
              img.removeAttribute(wiped[w]);
            }
            mtReleasePicture(img);
            img.setAttribute('loading', 'eager');
            img.loading = 'eager';
            img.style.transition = 'opacity .2s ease';
            img.style.opacity = '0.65';
            var revealed = false;
            var reveal = function () {
              if (revealed) return;
              revealed = true;
              img.style.opacity = '1';
            };
            img.addEventListener('load', reveal, { once: true });
            img.addEventListener('load', function () {
              // Only a successful translated load clears the fail count. The error handler
              // restores the original src, whose load must not forgive the failed attempt.
              if (img.src === url) img.__mtFails = 0;
            }, { once: true });
            // A page whose bytes are gone must not leave a broken or half-faded frame: put the
            // site's own image back and let the next press try again.
            img.addEventListener('error', function () {
              revealed = true;
              if (img.__mtOriginal) {
                img.src = img.__mtOriginal;
                // The bytes are gone or the local request failed. Forget the mapping so the
                // reapply observer cannot swap the same broken URL in a loop. The mapping is
                // filed under the exact URL and under the path without its query, so both have
                // to go: forgetting only the exact one left the path key to hand the broken URL
                // back on the next mutation.
                if (window.__mtDoneSrc) {
                  delete window.__mtDoneSrc[img.__mtOriginal];
                  delete window.__mtDoneSrc[String(img.__mtOriginal).split('#')[0].split('?')[0]];
                }
              }
              img.__mtTranslated = false;
              img.__mtQueued = false;
              img.__mtKeep = null;
              img.__mtFails = (img.__mtFails || 0) + 1;
              img.style.opacity = '1';
            }, { once: true });
            var revealMs = (window.__mtAutoConfig && window.__mtAutoConfig.revealDelayMs) || 600;
            setTimeout(reveal, revealMs);
            img.src = url;
            img.__mtKeep = url;
            img.__mtTranslated = true;
            img.__mtQueued = true;
          }

          window.__mtPickSource = mtPickSource;
          window.__mtParseSrcset = mtParseSrcset;
          window.__mtWorthTranslating = mtWorthTranslating;
          window.__mtReleasePicture = mtReleasePicture;
          window.__mtRestorePicture = mtRestorePicture;

          // retryFailed is set by the reader's own button: the auto scan gives up on an image
          // after MT_MAX_ATTEMPTS so a dead one cannot be re-read every second, and a press asks
          // for them again.
          window.__mtScan = function (retryFailed) {
            var found = [];
            var images = document.querySelectorAll('img');
            var viewportHeight = window.innerHeight ||
              (document.documentElement && document.documentElement.clientHeight) || 0;
            for (var i = 0; i < images.length; i++) {
              var img = images[i];
              if (img.__mtTranslated || img.__mtQueued) continue;
              // A page the reader already failed twice is left exactly as the site served it: the
              // scan runs every second while the chapter is open, and offering a dead image again
              // on every pass keeps a decode that ran out of memory running until the app is killed.
              if (!retryFailed && (img.__mtFails || 0) >= MT_MAX_ATTEMPTS) continue;
              var pick = mtPickSource(img);
              if (!pick) continue;
              if (!mtWorthTranslating(img, pick)) continue;
              var done = window.__mtDoneFor ? window.__mtDoneFor(pick.url) : null;
              if (done) {
                mtSwap(img, pick.url, done);
                continue;
              }
              var box = img.getBoundingClientRect();
              found.push({
                i: window.__mtImages.length,
                src: pick.url,
                w: Math.round(box.width),
                h: Math.round(box.height),
                y: Math.round(box.top),
                v: box.bottom > 0 && box.top < viewportHeight,
                // The strip is painted at w * dpr device pixels; the app keeps the translated
                // page at least that wide so the browser never has to stretch it.
                dpr: window.devicePixelRatio || 1
              });
              img.__mtQueued = true;
              window.__mtImages.push(img);
              window.__mtMeta.push(pick.url);
            }
            return JSON.stringify(found);
          };
          // The page's own "next chapter" links, gathered for the app to pick from. Text, rel and
          // class are kept because many sites number chapters in the URL but label the control
          // only as "Next" or an arrow.
          window.__mtLinks = function () {
            var found = [];
            var anchors = document.querySelectorAll('a[href]');
            for (var i = 0; i < anchors.length && i < 400; i++) {
              var a = anchors[i];
              if (!a.href || a.href.indexOf('http') !== 0) continue;
              found.push({
                u: a.href,
                t: (a.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 80),
                r: a.rel || '',
                c: typeof a.className === 'string' ? a.className.slice(0, 80) : '',
                i: a.id || ''
              });
            }
            return JSON.stringify(found);
          };
          // The page image nearest the middle of the viewport that still needs work. The reader
          // calls this on scroll so the strip being looked at is queued, and promoted, at once.
          window.__mtFocusImage = function () {
            var best = '';
            var bestScore = Infinity;
            var vh = window.innerHeight ||
              (document.documentElement && document.documentElement.clientHeight) || 0;
            var images = document.querySelectorAll('img');
            for (var i = 0; i < images.length; i++) {
              var img = images[i];
              if (img.__mtTranslated) continue;
              // A strip the scan has already given up on is not what the reader is waiting for:
              // focusing it would push the strip beside it behind the rest of the chapter.
              if ((img.__mtFails || 0) >= MT_MAX_ATTEMPTS) continue;
              var pick = mtPickSource(img);
              if (!pick) continue;
              if (window.__mtDoneFor && window.__mtDoneFor(pick.url)) continue;
              if (!mtWorthTranslating(img, pick)) continue;
              var box = img.getBoundingClientRect();
              if (box.bottom <= 0 || box.top >= vh) continue;
              var score = Math.abs((box.top + box.bottom) / 2 - vh / 2);
              if (score < bestScore) {
                bestScore = score;
                best = pick.url;
              }
            }
            return best;
          };
          // A site can replace a lazy image node or rewrite its src after the swap. Waiting for
          // the next full scan made the translated page appear seconds later; reassert completed
          // translations against both the old node and any replacement that has the same source.
          window.__mtReapply = function () {
            if (!window.__mtDoneSrc || !Object.keys(window.__mtDoneSrc).length) return;
            var images = document.querySelectorAll('img');
            for (var i = 0; i < images.length; i++) {
              var img = images[i];
              if (!img.isConnected) continue;
              // A page whose bytes are gone has already been put back to the site's own image;
              // swapping it back on every mutation would loop until the scan gives up on it.
              if ((img.__mtFails || 0) >= MT_MAX_ATTEMPTS) continue;
              var original = img.__mtOriginal || mtBestSrc(img);
              if (!original) continue;
              var translated = window.__mtDoneFor ? window.__mtDoneFor(original) : window.__mtDoneSrc[original];
              if (!translated) continue;
              var current = img.src || '';
              if (current !== translated && current !== original) continue;
              if (current !== translated) mtSwap(img, original, translated);
            }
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
              mtRestorePicture(img);
              mtRestoreAttributes(img);
              if (img.__mtOriginal) {
                img.src = img.__mtOriginal;
                restored++;
              }
              img.__mtTranslated = false;
              img.__mtQueued = false;
              img.__mtKeep = null;
              img.__mtFails = 0;
              img.style.opacity = '1';
            }
            window.__mtImages = [];
            window.__mtMeta = [];
            window.__mtDoneSrc = {};
            return restored;
          };

          // A WebView's own scroll callback is not guaranteed to see the page scroll, so the
          // script watches the DOM scroll and tells the app which strip is in view. The app only
          // uses it to promote that strip; the page never receives anything back.
          window.__mtWatchScroll = function () {
            if (window.__mtScrollBound) return;
            window.__mtScrollBound = true;
            var timer = 0;
            function scheduleFocus() {
              clearTimeout(timer);
              timer = setTimeout(function () {
                try {
                  if (window.MTFocus && window.__mtFocusImage) {
                    var src = window.__mtFocusImage();
                    if (src) window.MTFocus.focus(src);
                  }
                } catch (e) {}
              }, 120);
            }
            // The window scrolls on most sites; a reader that puts the chapter in an inner
            // scroll container only reports the event to document in the capture phase.
            window.addEventListener('scroll', scheduleFocus, { passive: true });
            document.addEventListener('scroll', scheduleFocus, true);
          };

          if (typeof MutationObserver === 'function' && !window.__mtReapplyObserver) {
            var reapplyScheduled = false;
            window.__mtReapplyObserver = new MutationObserver(function () {
              if (reapplyScheduled) return;
              reapplyScheduled = true;
              setTimeout(function () {
                reapplyScheduled = false;
                window.__mtReapply();
              }, 40);
            });
            window.__mtReapplyObserver.observe(document.documentElement, {
              childList: true,
              subtree: true,
              attributes: true,
              attributeFilter: ['src']
            });
          }
        })();
    """.trimIndent()

    private val COOKIE_SELECTORS =
        "[class*=\"cookie-consent\"], [id*=\"cookie-consent\"], [class*=\"cookie-banner\"], " +
            "[id*=\"cookie-banner\"], [class*=\"cookie-notice\"], .cc-window, .fc-consent-root, " +
            "[class*=\"gdpr\"], [id*=\"gdpr\"]"
}
