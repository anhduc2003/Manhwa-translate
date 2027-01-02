package com.manhwatranslate.live

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.vision.awaitTask
import java.io.Closeable

/**
 * On-device ML Kit OCR for live frames. Clients are created lazily because most sessions only
 * need one writing system; Auto mode falls back to the Latin model unless the app has a script
 * hint, which keeps the first frame fast while still reading Korean/Chinese/Japanese when picked.
 */
class LiveScreenOcr : Closeable {

    private var latin: TextRecognizer? = null
    private var korean: TextRecognizer? = null
    private var chinese: TextRecognizer? = null
    private var japanese: TextRecognizer? = null

    suspend fun recognize(bitmap: Bitmap, script: SourceScript): List<LiveOcrBlock> {
        val client = clientFor(script)
        val result = client.process(InputImage.fromBitmap(bitmap, 0)).awaitTask()
        val blocks = ArrayList<LiveOcrBlock>(result.textBlocks.size * 2)
        for (block in result.textBlocks) {
            // Read individual lines so a title and its smaller subtitle keep their own boxes;
            // wrapped lines of the same sentence are merged again by LiveScreenText.
            if (block.lines.isNotEmpty()) {
                for (line in block.lines) {
                    val rect = line.boundingBox ?: continue
                    val text = LiveScreenText.clean(line.text)
                    if (text.isEmpty()) continue
                    blocks += LiveOcrBlock(
                        text = text,
                        box = RectI(rect.left, rect.top, rect.right, rect.bottom),
                    )
                }
            } else {
                val rect = block.boundingBox ?: continue
                val text = LiveScreenText.clean(block.text)
                if (text.isEmpty()) continue
                blocks += LiveOcrBlock(
                    text = text,
                    box = RectI(rect.left, rect.top, rect.right, rect.bottom),
                )
            }
        }
        return blocks
    }

    @Synchronized
    private fun clientFor(script: SourceScript): TextRecognizer = when (script) {
        SourceScript.KOREAN -> korean ?: TextRecognition
            .getClient(KoreanTextRecognizerOptions.Builder().build())
            .also { korean = it }
        SourceScript.CHINESE -> chinese ?: TextRecognition
            .getClient(ChineseTextRecognizerOptions.Builder().build())
            .also { chinese = it }
        SourceScript.JAPANESE -> japanese ?: TextRecognition
            .getClient(JapaneseTextRecognizerOptions.Builder().build())
            .also { japanese = it }
        SourceScript.LATIN, SourceScript.AUTO -> latin ?: TextRecognition
            .getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            .also { latin = it }
    }

    @Synchronized
    override fun close() {
        listOfNotNull(latin, korean, chinese, japanese).forEach { client ->
            runCatching { client.close() }
        }
        latin = null
        korean = null
        chinese = null
        japanese = null
    }
}
