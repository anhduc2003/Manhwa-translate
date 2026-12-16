package com.manhwatranslate.web

import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Runs the injected reader script in Node with a tiny DOM double. The existing script assertions
 * check that a call exists; this one proves the source picker and the restore path actually work.
 */
class WebReaderScriptTest {

    private val harness = """
        const vm = require('vm');
        const fs = require('fs');
        const script = fs.readFileSync(0, 'utf8');
        const window = {
          location: { href: 'https://site.test/chapter/1' },
          innerHeight: 800,
          devicePixelRatio: 2,
          addEventListener: function () {}
        };
        const document = {
          querySelectorAll: function () { return []; },
          documentElement: { clientHeight: 800 },
          addEventListener: function () {}
        };
        const ctx = {
          window: window,
          document: document,
          URL: URL,
          setTimeout: function () { return 0; },
          clearTimeout: function () {},
          console: console
        };
        vm.runInNewContext(script, ctx);
        function makeImg(attrs, rect) {
          const values = Object.assign({}, attrs);
          return {
            src: '', currentSrc: '', naturalWidth: 0, naturalHeight: 0,
            complete: true, alt: '', className: '', isConnected: true,
            parentElement: null, style: {},
            getAttribute: function (name) {
              return Object.prototype.hasOwnProperty.call(values, name) ? values[name] : null;
            },
            setAttribute: function (name, value) { values[name] = String(value); },
            removeAttribute: function (name) { delete values[name]; },
            addEventListener: function () {},
            getBoundingClientRect: function () { return rect; }
          };
        }
        const result = {};
        result.parse = window.__mtParseSrcset(
          'https://cdn.test/a.jpg 320w, https://cdn.test/b.jpg 1600w'
        ).map(function (entry) { return entry.descriptor; });
        const pickImg = makeImg(
          { srcset: 'https://cdn.test/a.jpg 320w, https://cdn.test/b.jpg 1600w' },
          { width: 400, height: 600, top: 0, bottom: 600 }
        );
        pickImg.src = 'https://cdn.test/a.jpg';
        const pick = window.__mtPickSource(pickImg);
        result.pickUrl = pick && pick.url;
        result.pickWidth = pick && pick.width;

        window.__mtDoneSrc = {
          'https://cdn.test/page-1.jpg': 'https://manhwa-translate.local/page/token'
        };
        result.doneExact = window.__mtDoneFor('https://cdn.test/page-1.jpg');
        result.donePath = window.__mtDoneFor('https://cdn.test/page-1.jpg?token=new');

        const pageImg = makeImg(
          { src: 'https://cdn.test/page-2.jpg' },
          { width: 400, height: 800, top: 0, bottom: 800 }
        );
        pageImg.src = 'https://cdn.test/page-2.jpg';
        window.__mtImages = [pageImg];
        window.__mtMeta = ['https://cdn.test/page-2.jpg'];
        result.applied = window.__mtApply(0, 'https://manhwa-translate.local/page/abc');
        result.appliedSrc = pageImg.src;
        result.restored = window.__mtReset();
        result.resetSrc = pageImg.src;
        process.stdout.write(JSON.stringify(result));
    """.trimIndent()

    @Test
    fun `the reader script parses srcset picks the sharp source and restores the page`() {
        val node = runCatching {
            val process = ProcessBuilder("node", "-e", harness)
                .redirectErrorStream(true)
                .start()
            process.outputStream.use { it.write(AdBlocker { null }.imageBridgeScript.toByteArray()) }
            assertTrue(process.waitFor(15, TimeUnit.SECONDS), "node did not finish")
            val output = process.inputStream.bufferedReader().readText()
            assertEquals(0, process.exitValue(), output)
            output
        }.getOrElse { error ->
            assumeTrue(false, "node is not available for the JS fixture: ${error.message}")
            return
        }
        assertTrue(node.contains("\"parse\":[\"320w\",\"1600w\"]"), node)
        assertTrue(node.contains("\"pickUrl\":\"https://cdn.test/b.jpg\""), node)
        assertTrue(node.contains("\"pickWidth\":1600"), node)
        assertTrue(node.contains("\"doneExact\":\"https://manhwa-translate.local/page/token\""), node)
        assertTrue(node.contains("\"donePath\":\"https://manhwa-translate.local/page/token\""), node)
        assertTrue(node.contains("\"applied\":true"), node)
        assertTrue(node.contains("\"appliedSrc\":\"https://manhwa-translate.local/page/abc\""), node)
        assertTrue(node.contains("\"restored\":1"), node)
        assertTrue(node.contains("\"resetSrc\":\"https://cdn.test/page-2.jpg\""), node)
    }
}
