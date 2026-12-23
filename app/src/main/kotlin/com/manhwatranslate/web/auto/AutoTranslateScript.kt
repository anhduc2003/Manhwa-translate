package com.manhwatranslate.web.auto

/**
 * The page-side half of the rewritten web auto-translate flow.
 *
 * It deliberately uses a new namespace (`__mtAuto`) and a new state model. The scanner identifies
 * chapter artwork by layout and semantics instead of accepting every visible image: logos, avatars,
 * comment images, reaction GIFs and ad slots are rejected before they can inflate the chapter total.
 * Results are keyed by the stable source URL, so a lazy loader that replaces an `<img>` node cannot
 * make a finished page look unfinished.
 */
object AutoTranslateScript {

    val script: String = """
        (function () {
          if (window.__mtAuto) return 0;
          var MAX_ATTEMPTS_DEFAULT = 2;
          var state = {
            images: [],
            meta: [],
            done: {},
            queued: {},
            failed: {}
          };
          window.__mtAutoState = state;

          function cfg() {
            return window.__mtAutoConfig || {};
          }

          function maxAttempts() {
            var value = cfg().maxAttempts;
            return value > 0 ? value : MAX_ATTEMPTS_DEFAULT;
          }

          function pathKey(url) {
            return String(url || '').split('#')[0].split('?')[0];
          }

          function resolveUrl(raw) {
            if (!raw) return '';
            raw = String(raw).trim();
            if (!raw || raw.indexOf('data:') === 0 || raw.indexOf('blob:') === 0) return '';
            try {
              var resolved = new URL(raw, window.location.href).href;
              return resolved.indexOf('http') === 0 ? resolved : '';
            } catch (error) {
              return raw.indexOf('http') === 0 ? raw : '';
            }
          }

          function isPlaceholder(url) {
            if (!url) return true;
            if (/\.(gif|svg)(\?|$)/i.test(url)) return true;
            return /(placeholder|loading|spinner|blank|spacer|lazy-load)/i.test(url);
          }

          function parseSrcset(value) {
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
              var resolved = resolveUrl(url);
              if (resolved) out.push({ url: resolved, descriptor: descriptor });
              if (i < text.length && text.charAt(i) === ',') i++;
            }
            return out;
          }

          function descriptorWidth(descriptor, img) {
            if (!descriptor) return 0;
            var value = parseFloat(descriptor);
            if (!isFinite(value) || value <= 0) return 0;
            if (/x$/i.test(descriptor)) {
              var base = img.naturalWidth || img.width || 0;
              return base > 0 ? Math.round(base * value) : 0;
            }
            return Math.round(value);
          }

          function sourceApplies(source) {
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

          function pickCandidates(img, lazyRescue) {
            var picture = img.parentElement && img.parentElement.tagName === 'PICTURE' ? img.parentElement : null;
            var sources = picture ? picture.querySelectorAll('source') : [];
            var setAttrs = ['data-srcset', 'srcset'];
            var lazyAttrs = [
              'data-src', 'data-original', 'data-lazy-src', 'data-url', 'data-cfsrc',
              'data-lazy', 'data-echo', 'data-src-large'
            ];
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
            var cacheKey = parts.join('\u0001');
            var cached = img.__mtAutoPickCache;
            if (cached && cached.key === cacheKey) return cached;

            var lazy = [];
            var known = [];
            var seen = {};

            function entryFor(url, width) {
              var resolved = resolveUrl(url);
              if (!resolved || isPlaceholder(resolved)) return null;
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

            var current = resolveUrl(img.currentSrc || img.src || '');
            var currentWidth = img.naturalWidth || 0;

            if (lazyRescue) {
              var pictureMatched = false;
              if (picture) {
                for (var s2 = 0; s2 < sources.length && !pictureMatched; s2++) {
                  if (!sourceApplies(sources[s2])) continue;
                  var sourceSet = sources[s2].getAttribute('data-srcset') || sources[s2].getAttribute('srcset') || '';
                  if (!sourceSet) continue;
                  var parsed = parseSrcset(sourceSet);
                  var before = known.length;
                  for (var p = 0; p < parsed.length; p++) {
                    addKnown(parsed[p].url, descriptorWidth(parsed[p].descriptor, img));
                  }
                  pictureMatched = known.length > before;
                }
              }
              if (!pictureMatched) {
                for (var a2 = 0; a2 < setAttrs.length; a2++) {
                  var entries = parseSrcset(img.getAttribute(setAttrs[a2]) || '');
                  for (var e = 0; e < entries.length; e++) {
                    addKnown(entries[e].url, descriptorWidth(entries[e].descriptor, img));
                  }
                }
              }
              for (var k2 = 0; k2 < lazyAttrs.length; k2++) addLazy(img.getAttribute(lazyAttrs[k2]));
            }

            if (current) addKnown(current, currentWidth);
            if (!current) addKnown(img.src, 0);

            var cache = { key: cacheKey, known: known, lazy: lazy };
            img.__mtAutoPickCache = cache;
            return cache;
          }

          function pickSource(img) {
            var lazyRescue = cfg().lazyRescue !== false;
            var rect = img.getBoundingClientRect();
            var parentRect = img.parentElement ? img.parentElement.getBoundingClientRect() : rect;
            var cssWidth = rect.width > 0 ? rect.width : (parentRect.width || 0);
            var dpr = window.devicePixelRatio || 1;
            var needed = cssWidth > 0 ? Math.round(cssWidth * dpr) : 0;
            var current = resolveUrl(img.currentSrc || img.src || '');
            var currentWidth = img.naturalWidth || 0;
            if (current && currentWidth > 0 && needed > 0 && currentWidth >= needed && !isPlaceholder(current)) {
              return { url: current, width: currentWidth };
            }

            var candidates = pickCandidates(img, lazyRescue);
            var known = candidates.known;
            var lazy = candidates.lazy;

            var covered = known.filter(function (c) { return needed > 0 && c.width >= needed; })
              .sort(function (a, b) { return a.width - b.width; })[0];
            if (covered) return covered;
            var bestKnown = known.filter(function (c) { return c.width > 0; })
              .sort(function (a, b) { return b.width - a.width; })[0] || null;
            if (lazy.length > 0 && (!bestKnown || !needed || bestKnown.width < needed * 0.85)) {
              return lazy[0];
            }
            if (bestKnown) return bestKnown;
            if (known.length > 0) return known[0];
            return null;
          }

          function classText(el) {
            var value = el.className;
            if (typeof value === 'string') return value;
            if (value && typeof value.baseVal === 'string') return value.baseVal;
            return '';
          }

          function isInChrome(img) {
            var selector = 'header,nav,footer,aside,[role="navigation"],[role="banner"],' +
              '[role="contentinfo"],.comments,#comments,[class*="comment"],[id*="comment"],' +
              '[class*="avatar"],[class*="logo"],[class*="sidebar"],[class*="widget"],' +
              '[class*="navbar"],[class*="menu"]';
            if (typeof img.closest === 'function') {
              try {
                if (img.closest(selector)) return true;
              } catch (error) {}
            }
            var node = img.parentElement;
            var depth = 0;
            while (node && depth < 10) {
              var tag = String(node.tagName || '').toLowerCase();
              var id = String(node.id || '').toLowerCase();
              var cls = classText(node).toLowerCase();
              if (tag === 'header' || tag === 'nav' || tag === 'footer' || tag === 'aside') return true;
              if (/(^|[-_ ])(comment|comments|avatar|logo|sidebar|widget|navbar|menu)([-_ ]|$)/.test(id + ' ' + cls)) {
                return true;
              }
              node = node.parentElement;
              depth++;
            }
            return false;
          }

          function isUiAsset(img, pick) {
            var alt = String(img.alt || img.getAttribute('alt') || '').trim();
            var altLower = alt.toLowerCase();
            if (/(logo|avatar|icon|badge|emoji|comment|reaction|advert|advertisement|sponsor|banner|button|nav|header|footer|sidebar|widget|profile|userpic)/i.test(altLower)) {
              return true;
            }
            var hint = altLower + ' ' + classText(img).toLowerCase() + ' ' +
              String(img.id || '').toLowerCase() + ' ' +
              String(img.getAttribute('aria-label') || '').toLowerCase() + ' ' +
              String(pick.url || '').toLowerCase();
            return /(^|[^a-z])(logo|avatar|icon|badge|emoji|comment|reaction|advert|advertisement|sponsor|banner|button|nav|header|footer|sidebar|widget|profile|userpic)([^a-z]|$)/i.test(hint);
          }

          function isChapterImage(img, pick) {
            if (!pick || isPlaceholder(pick.url)) return false;
            if (isInChrome(img)) return false;
            if (isUiAsset(img, pick)) return false;
            var rect = img.getBoundingClientRect();
            var parentRect = img.parentElement ? img.parentElement.getBoundingClientRect() : rect;
            var colWidth = Math.max(rect.width || 0, parentRect.width || 0);
            var minCol = cfg().minColWidth > 0 ? cfg().minColWidth : 180;
            var minArea = cfg().minArea > 0 ? cfg().minArea : 30000;
            var nw = img.naturalWidth || 0;
            var nh = img.naturalHeight || 0;
            if (nw > 0 && nh > 0) {
              if (nw < 300 || nh < 200) return false;
              if (nw >= nh * 2.6 && nh <= 280) return false;
              if (rect.width > 0 && rect.height > 0 && rect.width * rect.height < minArea) return false;
              if (rect.width > 0 && rect.width < minCol) return false;
              if (rect.width === 0 && colWidth < minCol) return false;
              return true;
            }
            if (img.complete && nw === 0) {
              return colWidth >= minCol && (pick.lazy === true ||
                img.getAttribute('loading') === 'lazy' || rect.width >= minCol);
            }
            return rect.width >= minCol || colWidth >= minCol;
          }

          function doneFor(url) {
            if (!url) return null;
            var exact = state.done[url];
            if (exact) return exact;
            return state.done[pathKey(url)] || null;
          }

          function rememberAttribute(img, name) {
            if (!img.__mtAutoAttrs) img.__mtAutoAttrs = {};
            if (!(name in img.__mtAutoAttrs)) img.__mtAutoAttrs[name] = img.getAttribute(name);
          }

          function restoreAttributes(img) {
            var saved = img.__mtAutoAttrs;
            if (!saved) return;
            for (var name in saved) {
              if (!Object.prototype.hasOwnProperty.call(saved, name)) continue;
              if (saved[name] === null) img.removeAttribute(name);
              else img.setAttribute(name, saved[name]);
            }
            img.__mtAutoAttrs = null;
          }

          function releasePicture(img) {
            var picture = img.parentElement && img.parentElement.tagName === 'PICTURE' ? img.parentElement : null;
            if (!picture || img.__mtAutoPictureSources) return;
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
            img.__mtAutoPictureSources = saved;
          }

          function restorePicture(img) {
            var saved = img.__mtAutoPictureSources;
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
            img.__mtAutoPictureSources = null;
          }

          function swap(img, origSrc, url) {
            if (img.__mtAutoOriginal === undefined) {
              img.__mtAutoOriginal = origSrc || img.currentSrc || img.src;
            }
            var wiped = [
              'srcset', 'sizes', 'data-src', 'data-srcset', 'data-original', 'data-lazy-src',
              'data-url', 'data-cfsrc', 'data-lazy', 'data-echo', 'data-src-large', 'loading'
            ];
            for (var w = 0; w < wiped.length; w++) {
              rememberAttribute(img, wiped[w]);
              img.removeAttribute(wiped[w]);
            }
            releasePicture(img);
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
              if (img.src === url) img.__mtAutoFails = 0;
            }, { once: true });
            img.addEventListener('error', function () {
              revealed = true;
              restorePicture(img);
              restoreAttributes(img);
              if (img.__mtAutoOriginal) img.src = img.__mtAutoOriginal;
              delete state.done[img.__mtAutoOriginal];
              delete state.done[pathKey(img.__mtAutoOriginal)];
              img.__mtAutoTranslated = false;
              img.__mtAutoQueued = false;
              img.__mtAutoKeep = null;
              img.__mtAutoFails = (img.__mtAutoFails || 0) + 1;
              img.style.opacity = '1';
            }, { once: true });
            var revealMs = cfg().revealDelayMs > 0 ? cfg().revealDelayMs : 600;
            setTimeout(reveal, revealMs);
            img.src = url;
            img.__mtAutoKeep = url;
            img.__mtAutoTranslated = true;
            img.__mtAutoQueued = true;
          }

          function scan(retryFailed) {
            var found = [];
            var images = document.querySelectorAll('img');
            var vh = window.innerHeight ||
              (document.documentElement && document.documentElement.clientHeight) || 0;
            for (var i = 0; i < images.length; i++) {
              var img = images[i];
              if (img.__mtAutoTranslated || img.__mtAutoQueued) continue;
              if (!retryFailed && (img.__mtAutoFails || 0) >= maxAttempts()) continue;
              var pick = pickSource(img);
              if (!pick) continue;
              if (!isChapterImage(img, pick)) continue;
              var done = doneFor(pick.url);
              if (done) {
                swap(img, pick.url, done);
                continue;
              }
              var box = img.getBoundingClientRect();
              var existingIndex = state.meta.indexOf(pick.url);
              var index = existingIndex >= 0 ? existingIndex : state.images.length;
              if (existingIndex >= 0) {
                state.images[existingIndex] = img;
              } else {
                state.images.push(img);
                state.meta.push(pick.url);
              }
              found.push({
                i: index,
                key: pick.url,
                src: pick.url,
                w: Math.round(box.width),
                h: Math.round(box.height),
                y: Math.round(box.top),
                v: box.bottom > 0 && box.top < vh,
                dpr: window.devicePixelRatio || 1
              });
              img.__mtAutoQueued = true;
            }
            return JSON.stringify(found);
          }

          function links() {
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
          }

          function focus() {
            var best = '';
            var bestScore = Infinity;
            var vh = window.innerHeight ||
              (document.documentElement && document.documentElement.clientHeight) || 0;
            var images = document.querySelectorAll('img');
            for (var i = 0; i < images.length; i++) {
              var img = images[i];
              if (img.__mtAutoTranslated) continue;
              if ((img.__mtAutoFails || 0) >= maxAttempts()) continue;
              var pick = pickSource(img);
              if (!pick) continue;
              if (doneFor(pick.url)) continue;
              if (!isChapterImage(img, pick)) continue;
              var box = img.getBoundingClientRect();
              if (box.bottom <= 0 || box.top >= vh) continue;
              var score = Math.abs((box.top + box.bottom) / 2 - vh / 2);
              if (score < bestScore) {
                bestScore = score;
                best = pick.url;
              }
            }
            return best;
          }

          function reapply() {
            var images = document.querySelectorAll('img');
            for (var i = 0; i < images.length; i++) {
              var img = images[i];
              if (img.isConnected === false) continue;
              var original = img.__mtAutoOriginal;
              if (!original) {
                var pick = pickSource(img);
                original = pick ? pick.url : '';
              }
              if (!original) continue;
              var translated = doneFor(original);
              if (!translated) continue;
              var current = img.src || '';
              if (current !== translated && current !== original) continue;
              if (current !== translated) {
                img.__mtAutoFails = 0;
                swap(img, original, translated);
              }
            }
          }

          function apply(index, url) {
            var img = state.images[index];
            var origSrc = state.meta[index];
            if ((!img || img.isConnected === false) && origSrc) {
              var live = document.querySelectorAll('img');
              for (var k = 0; k < live.length; k++) {
                if (live[k].__mtAutoTranslated) continue;
                var pick = pickSource(live[k]);
                if (pick && pick.url === origSrc) {
                  img = live[k];
                  state.images[index] = img;
                  break;
                }
              }
            }
            if (!img) return false;
            if (origSrc) {
              state.done[origSrc] = url;
              state.done[pathKey(origSrc)] = url;
            }
            swap(img, origSrc, url);
            return true;
          }

          function fail(index) {
            var img = state.images[index];
            if (!img) return false;
            img.__mtAutoQueued = false;
            img.__mtAutoFails = (img.__mtAutoFails || 0) + 1;
            return true;
          }

          function reset() {
            var restored = 0;
            for (var i = 0; i < state.images.length; i++) {
              var img = state.images[i];
              if (!img) continue;
              restorePicture(img);
              restoreAttributes(img);
              if (img.__mtAutoOriginal) {
                img.src = img.__mtAutoOriginal;
                img.__mtAutoOriginal = undefined;
                restored++;
              }
              img.__mtAutoTranslated = false;
              img.__mtAutoQueued = false;
              img.__mtAutoKeep = null;
              img.__mtAutoFails = 0;
              img.style.opacity = '1';
            }
            state.images = [];
            state.meta = [];
            state.done = {};
            state.queued = {};
            state.failed = {};
            return restored;
          }

          function prime(map) {
            if (!map || typeof map !== 'object') return 0;
            var count = 0;
            for (var key in map) {
              if (!Object.prototype.hasOwnProperty.call(map, key)) continue;
              state.done[key] = map[key];
              count++;
            }
            reapply();
            return count;
          }

          function watch() {
            if (window.__mtAutoScrollBound) return;
            window.__mtAutoScrollBound = true;
            var timer = 0;
            function scheduleFocus() {
              clearTimeout(timer);
              timer = setTimeout(function () {
                try {
                  if (window.MTFocus && typeof window.MTFocus.focus === 'function') {
                    var src = focus();
                    if (src) window.MTFocus.focus(src);
                  }
                } catch (error) {}
              }, 120);
            }
            window.addEventListener('scroll', scheduleFocus, { passive: true });
            document.addEventListener('scroll', scheduleFocus, true);
          }

          window.__mtAuto = {
            scan: scan,
            apply: apply,
            fail: fail,
            reset: reset,
            prime: prime,
            focus: focus,
            links: links,
            reapply: reapply,
            watch: watch,
            pickSource: pickSource,
            parseSrcset: parseSrcset,
            isChapterImage: isChapterImage,
            doneFor: doneFor,
            configure: function (next) {
              window.__mtAutoConfig = next || {};
              return true;
            }
          };

          if (typeof MutationObserver === 'function' && !window.__mtAutoObserver) {
            var reapplyScheduled = false;
            window.__mtAutoObserver = new MutationObserver(function () {
              if (reapplyScheduled) return;
              reapplyScheduled = true;
              setTimeout(function () {
                reapplyScheduled = false;
                reapply();
              }, 40);
            });
            window.__mtAutoObserver.observe(document.documentElement, {
              childList: true,
              subtree: true,
              attributes: true,
              attributeFilter: ['src']
            });
          }
        })();
    """.trimIndent()

    fun configScript(config: AutoTranslateConfig): String =
        "window.__mtAutoConfig = ${config.toJson()};" +
            "if(window.__mtAuto)window.__mtAuto.configure(window.__mtAutoConfig);"

    fun primeScript(map: Map<String, String>): String {
        val json = buildString {
            append('{')
            var first = true
            map.forEach { (key, value) ->
                if (!first) append(',')
                first = false
                append(quote(key)).append(':').append(quote(value))
            }
            append('}')
        }
        return "(function(){if(window.__mtAuto)window.__mtAuto.prime($json);})()"
    }

    fun applyScript(index: Int, url: String): String =
        "window.__mtAuto && window.__mtAuto.apply($index, ${quote(url)})"

    fun failScript(index: Int): String =
        "window.__mtAuto && window.__mtAuto.fail($index)"

    fun resetScript(): String =
        "window.__mtAuto && window.__mtAuto.reset()"

    fun scanScript(retryFailed: Boolean = false): String =
        "window.__mtAuto ? window.__mtAuto.scan(${if (retryFailed) "true" else "false"}) : '[]'"

    fun focusScript(): String =
        "window.__mtAuto ? window.__mtAuto.focus() : ''"

    fun linksScript(): String =
        "window.__mtAuto ? window.__mtAuto.links() : '[]'"

    fun watchScript(): String =
        "window.__mtAuto && window.__mtAuto.watch()"

    fun presentScript(): String =
        "typeof window.__mtAuto === 'object' && typeof window.__mtAuto.scan === 'function'"

    private fun quote(value: String): String = buildString {
        append('"')
        value.forEach { ch ->
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) append("\\u%04x".format(ch.code)) else append(ch)
            }
        }
        append('"')
    }
}
