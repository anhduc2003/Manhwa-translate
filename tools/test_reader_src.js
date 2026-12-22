#!/usr/bin/env node
/**
 * Exercises the source picker inside the WebView's image bridge without an Android device.
 *
 * The bridge is a Kotlin raw string, so this reads it from AdBlocker.kt and runs it against fake
 * <img> elements. That is enough to prove the part that decides which URL the app downloads: the
 * old code returned `srcset.split(',')[0]`, which is usually the smallest entry, and a thumbnail
 * stretched over the reading column is what made auto-translated pages look blurry.
 */
const fs = require('fs');
const path = require('path');

const sourcePath = path.join(
  __dirname,
  '..',
  'app',
  'src',
  'main',
  'kotlin',
  'com',
  'manhwatranslate',
  'web',
  'AdBlocker.kt',
);
const source = fs.readFileSync(sourcePath, 'utf8');
const marker = 'val imageBridgeScript: String = """';
const start = source.indexOf(marker) + marker.length;
const end = source.indexOf('""".trimIndent()', start);
if (start < marker.length || end < 0) {
  throw new Error('could not find imageBridgeScript in AdBlocker.kt');
}

global.window = {
  location: { href: 'https://site.test/chapter/1' },
  devicePixelRatio: 2,
  __mtAutoConfig: { lazyRescue: true },
  innerHeight: 800,
  matchMedia: (query) => {
    const min = /min-width:\s*(\d+)px/.exec(query);
    const max = /max-width:\s*(\d+)px/.exec(query);
    let matches = true;
    if (min) matches = matches && 400 >= Number(min[1]);
    if (max) matches = matches && 400 <= Number(max[1]);
    return { matches };
  },
};
global.document = { querySelectorAll: () => [], documentElement: { clientHeight: 800 } };

eval(source.slice(start, end));

function image(options) {
  const attrs = options.attrs || {};
  const rect = options.rect || { width: 400, height: 600, top: 0, bottom: 600 };
  const parent = options.parent || {
    tagName: 'DIV',
    getBoundingClientRect: () => rect,
    querySelectorAll: () => [],
  };
  const listeners = {};
  return {
    src: options.src || '',
    currentSrc: options.currentSrc === undefined ? options.src || '' : options.currentSrc,
    naturalWidth: options.naturalWidth || 0,
    naturalHeight: options.naturalHeight || 0,
    width: options.naturalWidth || 400,
    alt: options.alt || '',
    className: options.className || '',
    parentElement: parent,
    style: {},
    isConnected: true,
    getAttribute: (name) => (attrs[name] === undefined ? null : attrs[name]),
    setAttribute: (name, value) => {
      attrs[name] = String(value);
    },
    removeAttribute: (name) => {
      delete attrs[name];
    },
    addEventListener: (name, fn) => {
      listeners[name] = fn;
    },
    fire: (name) => {
      if (listeners[name]) listeners[name]();
    },
    getBoundingClientRect: () => rect,
  };
}

function fakeSource(attrs) {
  return {
    getAttribute: (name) => (Object.prototype.hasOwnProperty.call(attrs, name) ? attrs[name] : null),
  };
}

let failures = 0;
function check(name, actual, expected) {
  const ok = JSON.stringify(actual) === JSON.stringify(expected);
  console.log(`${ok ? 'ok  ' : 'FAIL'} - ${name}`);
  if (!ok) {
    console.log(`       expected ${JSON.stringify(expected)}, got ${JSON.stringify(actual)}`);
    failures++;
  }
}

let picked = window.__mtPickSource(
  image({
    src: 'https://cdn.test/thumb-200.jpg',
    attrs: { 'data-src': 'https://cdn.test/full-1600.jpg' },
    naturalWidth: 200,
    naturalHeight: 600,
  }),
);
check('lazy data-src beats the thumbnail in src', picked.url, 'https://cdn.test/full-1600.jpg');

const hiddenLogo = image({
  src: 'https://site.test/christmas/logo.webp',
  alt: 'Omega Scans Logo',
  naturalWidth: 256,
  naturalHeight: 256,
  rect: { width: 0, height: 0, top: 0, bottom: 0 },
});
check(
  'a hidden header logo is not treated as a chapter page',
  window.__mtWorthTranslating(hiddenLogo, { url: 'https://site.test/christmas/logo.webp', width: 256 }),
  false,
);
check(
  'a chapter strip whose URL mentions an icon is still a page',
  window.__mtWorthTranslating(
    image({
      src: 'https://cdn.test/chapter-icon-01.jpg',
      naturalWidth: 720,
      naturalHeight: 15960,
      rect: { width: 390, height: 8645, top: 150, bottom: 8795 },
    }),
    { url: 'https://cdn.test/chapter-icon-01.jpg', width: 720 },
  ),
  true,
);
check(
  'a native-width chapter strip is still a page',
  window.__mtWorthTranslating(
    image({
      src: 'https://cdn.test/01.jpg',
      naturalWidth: 720,
      naturalHeight: 15960,
      rect: { width: 390, height: 8645, top: 150, bottom: 8795 },
    }),
    { url: 'https://cdn.test/01.jpg', width: 720 },
  ),
  true,
);

picked = window.__mtPickSource(
  image({
    src: 'https://cdn.test/a-300.jpg',
    attrs: {
      srcset: 'https://cdn.test/a-300.jpg 300w, https://cdn.test/a-800.jpg 800w, https://cdn.test/a-1600.jpg 1600w',
    },
    naturalWidth: 300,
    naturalHeight: 600,
  }),
);
check('srcset picks the smallest candidate that covers the physical column', picked.url, 'https://cdn.test/a-800.jpg');
check('the declared width travels with the pick', picked.width, 800);

picked = window.__mtPickSource(
  image({
    src: 'https://cdn.test/a-300.jpg',
    attrs: { srcset: 'https://cdn.test/a-300.jpg 300w, https://cdn.test/a-800.jpg 800w' },
    naturalWidth: 300,
    naturalHeight: 600,
    rect: { width: 1200, height: 1800, top: 0, bottom: 1800 },
  }),
);
check('when nothing covers the column, the largest candidate wins', picked.url, 'https://cdn.test/a-800.jpg');

const pictureSource = {
  getAttribute: (name) => (name === 'srcset' ? 'https://cdn.test/p-1600.webp 1600w' : null),
};
picked = window.__mtPickSource(
  image({
    src: 'https://cdn.test/p-300.webp',
    parent: {
      tagName: 'PICTURE',
      getBoundingClientRect: () => ({ width: 400, height: 600 }),
      querySelectorAll: () => [pictureSource],
    },
    naturalWidth: 300,
    naturalHeight: 600,
  }),
);
check('a <picture> source is considered before the img fallback', picked.url, 'https://cdn.test/p-1600.webp');

const entries = window.__mtParseSrcset(
  'https://cdn.test/with,comma.jpg 800w, https://cdn.test/plain.jpg 1600w',
);
check('the srcset parser keeps a comma inside a URL', entries.length, 2);
check('the URL with a comma survives', entries[0].url, 'https://cdn.test/with,comma.jpg');
check('the second descriptor survives', entries[1].descriptor, '1600w');

picked = window.__mtPickSource(
  image({
    src: 'https://cdn.test/thumb-200.jpg',
    attrs: { 'data-srcset': 'https://cdn.test/2x.jpg 2x' },
    naturalWidth: 200,
    naturalHeight: 600,
  }),
);
check('a density descriptor becomes a pixel width', picked.width, 400);
check('the density candidate is used', picked.url, 'https://cdn.test/2x.jpg');

check('a gif is not a page', window.__mtPickSource(image({ src: 'https://cdn.test/anim.gif' })), null);

const thumb = image({
  src: 'https://cdn.test/thumb-200.jpg',
  attrs: { 'data-src': 'https://cdn.test/full-1600.jpg' },
  naturalWidth: 200,
  naturalHeight: 600,
});
check(
  'a lazy thumbnail over a real strip is worth translating',
  window.__mtWorthTranslating(thumb, window.__mtPickSource(thumb)),
  true,
);

const banner = image({
  src: 'https://cdn.test/banner-200x100.jpg',
  naturalWidth: 200,
  naturalHeight: 100,
  rect: { width: 400, height: 200, top: 0, bottom: 200 },
});
check(
  'a small banner without a lazy source is not a page',
  window.__mtWorthTranslating(banner, window.__mtPickSource(banner)),
  false,
);

// <picture> sources override the img src, so a swap must release them and a reset restore them.
const sourceAttributes = {
  srcset: 'https://cdn.test/p-1600.webp 1600w',
  'data-srcset': null,
  media: '(min-width: 600px)',
  type: 'image/webp',
};
const sourceElement = {
  getAttribute: (name) =>
    Object.prototype.hasOwnProperty.call(sourceAttributes, name) ? sourceAttributes[name] : null,
  setAttribute: (name, value) => {
    sourceAttributes[name] = value;
  },
  removeAttribute: (name) => {
    delete sourceAttributes[name];
  },
};
const pictureElement = {
  tagName: 'PICTURE',
  querySelectorAll: () => [sourceElement],
};
const pictureImage = { parentElement: pictureElement };
window.__mtReleasePicture(pictureImage);
check('<picture> srcset is released before the translated src is set', sourceAttributes.srcset, undefined);
check('<picture> media is released too', sourceAttributes.media, undefined);
window.__mtRestorePicture(pictureImage);
check('<picture> srcset is restored on reset', sourceAttributes.srcset, 'https://cdn.test/p-1600.webp 1600w');
check('<picture> media is restored on reset', sourceAttributes.media, '(min-width: 600px)');

const desktopSource = fakeSource({
  media: '(min-width: 900px)',
  srcset: 'https://cdn.test/desktop-800.jpg 800w',
});
const mobileSource = fakeSource({
  media: '(max-width: 899px)',
  srcset: 'https://cdn.test/mobile-1600.jpg 1600w',
});
picked = window.__mtPickSource(
  image({
    src: 'https://cdn.test/thumb-300.jpg',
    parent: {
      tagName: 'PICTURE',
      getBoundingClientRect: () => ({ width: 400, height: 600 }),
      querySelectorAll: () => [desktopSource, mobileSource],
    },
  }),
);
check(
  'picture media keeps the desktop crop off a phone',
  picked.url,
  'https://cdn.test/mobile-1600.jpg',
);

picked = window.__mtPickSource(
  image({
    src: 'https://cdn.test/thumb-300.jpg',
    currentSrc: 'https://cdn.test/mobile-1600.jpg',
    naturalWidth: 1600,
    naturalHeight: 2400,
    parent: {
      tagName: 'PICTURE',
      getBoundingClientRect: () => ({ width: 400, height: 600 }),
      querySelectorAll: () => [desktopSource, mobileSource],
    },
  }),
);
check(
  'the browser-selected image wins over a non-matching picture crop',
  picked.url,
  'https://cdn.test/mobile-1600.jpg',
);

const svgSource = fakeSource({
  type: 'image/svg+xml',
  srcset: 'https://cdn.test/art.svg 1600w',
});
const webpSource = fakeSource({
  type: 'image/webp',
  srcset: 'https://cdn.test/webp-1600.webp 1600w',
});
picked = window.__mtPickSource(
  image({
    src: 'https://cdn.test/thumb-300.jpg',
    parent: {
      tagName: 'PICTURE',
      getBoundingClientRect: () => ({ width: 400, height: 600 }),
      querySelectorAll: () => [svgSource, webpSource],
    },
  }),
);
check('an SVG picture source is skipped for the WebP one', picked.url, 'https://cdn.test/webp-1600.webp');

// The thresholds the app sends with the policy are the ones the page uses.
const midStrip = image({
  src: 'https://cdn.test/mid-400x200.jpg',
  naturalWidth: 720,
  naturalHeight: 360,
  rect: { width: 400, height: 200, top: 0, bottom: 200 },
});
check(
  'a 400x200 strip passes the default area threshold',
  window.__mtWorthTranslating(midStrip, window.__mtPickSource(midStrip)),
  true,
);
window.__mtAutoConfig = { lazyRescue: true, minArea: 100000 };
check(
  'a higher area threshold from the policy skips it',
  window.__mtWorthTranslating(midStrip, window.__mtPickSource(midStrip)),
  false,
);
window.__mtAutoConfig = { lazyRescue: true };

// The pick is cached on the node: the scan runs every second and on every scroll, and parsing
// srcset and resolving every URL for every image on the page was the bulk of that work.
const cacheImg = image({
  src: 'https://cdn.test/thumb-200.jpg',
  attrs: { 'data-src': 'https://cdn.test/full-1600.jpg' },
  naturalWidth: 200,
  naturalHeight: 600,
});
const firstPick = window.__mtPickSource(cacheImg);
const secondPick = window.__mtPickSource(cacheImg);
check('the source pick is cached on the node', secondPick === firstPick, true);
cacheImg.setAttribute('data-src', 'https://cdn.test/full-2400.jpg');
check(
  'a changed lazy attribute invalidates the pick',
  window.__mtPickSource(cacheImg).url,
  'https://cdn.test/full-2400.jpg',
);

// A translated page whose bytes are gone must not be swapped back in on every mutation: the
// mapping is filed under the exact URL and under the path without its query, and both have to go.
const brokenImg = image({
  src: 'https://cdn.test/page-9.jpg?token=abc',
  naturalWidth: 720,
  naturalHeight: 1600,
});
window.__mtImages = [brokenImg];
window.__mtMeta = ['https://cdn.test/page-9.jpg?token=abc'];
window.__mtDoneSrc = {
  'https://cdn.test/page-9.jpg?token=abc': 'https://manhwa-translate.local/page/broken',
  'https://cdn.test/page-9.jpg': 'https://manhwa-translate.local/page/broken',
};
check('the translated page is swapped in', window.__mtApply(0, 'https://manhwa-translate.local/page/broken'), true);
check('the translated src is set', brokenImg.src, 'https://manhwa-translate.local/page/broken');
brokenImg.fire('error');
check('a broken translated page is put back to the original', brokenImg.src, 'https://cdn.test/page-9.jpg?token=abc');
check('the exact mapping is forgotten', window.__mtDoneSrc['https://cdn.test/page-9.jpg?token=abc'], undefined);
check('the path mapping is forgotten too', window.__mtDoneSrc['https://cdn.test/page-9.jpg'], undefined);
check('the broken page is not handed back', window.__mtDoneFor('https://cdn.test/page-9.jpg?token=abc'), null);

window.__mtDoneSrc['https://cdn.test/page-9.jpg'] = 'https://manhwa-translate.local/page/broken';
brokenImg.__mtFails = 2;
global.document.querySelectorAll = () => [brokenImg];
window.__mtReapply();
check('a page that failed twice is not swapped back in', brokenImg.src, 'https://cdn.test/page-9.jpg?token=abc');

// The focus is the strip the reader is looking at: a logo or a strip the scan has given up on
// must not take the focus away from the real strip beside it.
const focusLogo = image({
  src: 'https://site.test/logo.png',
  alt: 'logo',
  naturalWidth: 256,
  naturalHeight: 256,
  rect: { width: 0, height: 0, top: 0, bottom: 0 },
});
const focusDead = image({
  src: 'https://cdn.test/dead.jpg',
  naturalWidth: 720,
  naturalHeight: 1600,
  rect: { width: 400, height: 900, top: 0, bottom: 900 },
});
focusDead.__mtFails = 2;
const focusReal = image({
  src: 'https://cdn.test/real.jpg',
  naturalWidth: 720,
  naturalHeight: 1600,
  rect: { width: 400, height: 900, top: 100, bottom: 1000 },
});
global.document.querySelectorAll = () => [focusLogo, focusDead, focusReal];
check('the focus skips a logo and a strip that failed twice', window.__mtFocusImage(), 'https://cdn.test/real.jpg');
global.document.querySelectorAll = () => [];

if (failures > 0) {
  console.error(`\n${failures} check(s) failed`);
  process.exit(1);
}
console.log('\nall reader source checks passed');
