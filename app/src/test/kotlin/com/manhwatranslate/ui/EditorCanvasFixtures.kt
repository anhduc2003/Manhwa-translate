package com.manhwatranslate.ui

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.RegionTranslation
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationStatus
import com.manhwatranslate.data.SavedPage

/** A four-bubble page and a matching lavender canvas shared by the editor canvas tests. */
internal fun testRegion(id: Int, box: RectI, text: String = "Lời thoại $id"): TextRegion = TextRegion(
    id = id,
    box = box,
    lines = listOf(TextLine(box, text)),
    text = text,
)

internal fun testPage(): SavedPage = SavedPage(
    id = "page-1",
    groupId = "group-1",
    pageIndex = 0,
    pageCount = 1,
    createdAt = 0L,
    title = "Trang thử",
    width = 800,
    height = 800,
    regions = listOf(
        testRegion(0, RectI(60, 60, 260, 200), "Chào cậu"),
        testRegion(1, RectI(340, 60, 540, 200), "Đi đâu thế?"),
        testRegion(2, RectI(60, 400, 260, 540), "Đợi tôi!"),
        testRegion(3, RectI(340, 400, 540, 540), "Nhanh lên"),
    ),
    translations = listOf(
        RegionTranslation(0, "안녕", "Chào cậu", TranslationStatus.DONE),
        RegionTranslation(1, "어디 가?", "Đi đâu thế?", TranslationStatus.DONE),
        RegionTranslation(2, "기다려!", "Đợi tôi!", TranslationStatus.DONE),
        RegionTranslation(3, "빨리", "Nhanh lên", TranslationStatus.DONE),
    ),
    targetLanguage = "vi",
    providerName = "test",
    durationMs = 0L,
)

internal fun testBitmap(): ImageBitmap {
    val bitmap = Bitmap.createBitmap(800, 800, Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(android.graphics.Color.rgb(248, 246, 252))
    val canvas = android.graphics.Canvas(bitmap)
    val paint = android.graphics.Paint().apply {
        color = android.graphics.Color.rgb(60, 52, 90)
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = 6f
    }
    canvas.drawOval(40f, 40f, 560f, 220f, paint)
    canvas.drawOval(320f, 380f, 570f, 560f, paint)
    return bitmap.asImageBitmap()
}
