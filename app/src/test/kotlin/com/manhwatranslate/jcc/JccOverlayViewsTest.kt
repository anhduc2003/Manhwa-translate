package com.manhwatranslate.jcc

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import com.manhwatranslate.core.geometry.RectI
import java.time.Duration
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class JccOverlayViewsTest {

    private val comp = JccComp(
        id = "a",
        name = "6护卫",
        nameVi = "6 Vệ Sĩ",
        tier = "S",
        units = listOf(
            JccCompUnit("1", "萨勒芬妮", "Seraphine", iconAsset = "jcc/heroes/7553.png", row = 3, col = 0, isCarry = true),
            JccCompUnit("2", "内瑟斯", "Nasus", row = 0, col = 3),
        ),
        traits = listOf(JccName("护卫", "Vệ Sĩ")),
        augments = listOf(JccCompAugment("升级咯！", "Thăng Cấp!", 7.7, 1399)),
        tips = listOf(JccTip("Tổng quan", "以萨勒芬妮为主C", "Lấy Seraphine làm chủ lực")),
    )

    private val analysis = JccInMatchAnalysis(
        selectedComp = comp,
        detectedCompUnits = listOf(JccOcrMatch("萨勒芬妮", "Seraphine", RectI(100, 600, 220, 640), "萨勒芬妮")),
        augmentChoices = listOf(
            JccAugmentChoice("升级咯！", "Thăng Cấp!", RectI(20, 120, 100, 160), 0, JccPickLevel.FIRST, 1500.0, "Lõi ưu tiên"),
            JccAugmentChoice("投资+", "Đầu Tư+", RectI(130, 120, 210, 160), 1, JccPickLevel.GOOD, 1100.0, "Lõi ưu tiên"),
            JccAugmentChoice("四喜临门", "May Mắn Nhân Bốn", RectI(240, 120, 320, 160), 2, JccPickLevel.SITUATIONAL, 50.0, "Meta"),
        ),
    )

    @Test
    fun `bundled portrait assets decode from app assets`() {
        val context = RuntimeEnvironment.getApplication()
        val bitmap = context.assets.open("jcc/heroes/7553.png").use { BitmapFactory.decodeStream(it) }
        assertTrue("portrait asset should decode", bitmap != null && bitmap.width > 0 && bitmap.height > 0)
    }

    @Test
    fun `assistant overlay fades in pick badges above augment choices`() {
        val view = JccAssistantOverlayView(RuntimeEnvironment.getApplication())
        view.setAnalysis(analysis, 400, 800)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, 800, 1600)

        val start = Bitmap.createBitmap(800, 1600, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(start))
        var paintedAtStart = false
        for (y in 0 until 400) {
            for (x in 0 until 800) {
                if (Color.alpha(start.getPixel(x, y)) > 0) {
                    paintedAtStart = true
                    break
                }
            }
            if (paintedAtStart) break
        }
        assertTrue("badges should start transparent before fade-in", !paintedAtStart)

        ShadowSystemClock.advanceBy(Duration.ofMillis(300))
        val settled = Bitmap.createBitmap(800, 1600, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(settled))
        var painted = false
        for (y in 0 until 400) {
            for (x in 0 until 800) {
                if (Color.alpha(settled.getPixel(x, y)) > 0) {
                    painted = true
                    break
                }
            }
            if (painted) break
        }
        assertTrue("pick badges should paint after fade-in", painted)

    }

    @Test
    fun `assistant overlay outlines detected comp units outside augment choice screens`() {
        val view = JccAssistantOverlayView(RuntimeEnvironment.getApplication())
        view.setAnalysis(analysis.copy(augmentChoices = emptyList()), 400, 800)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, 800, 1600)
        val bitmap = Bitmap.createBitmap(800, 1600, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        var outlinePainted = false
        for (y in 1180 until 1320) {
            for (x in 180 until 470) {
                if (Color.alpha(bitmap.getPixel(x, y)) > 0) {
                    outlinePainted = true
                    break
                }
            }
            if (outlinePainted) break
        }
        assertTrue("comp unit outline should paint", outlinePainted)
    }

    @Test
    fun `assistant overlay paints MUA badge above a comp champion in shop`() {
        val shopAnalysis = analysis.copy(
            augmentChoices = emptyList(),
            detectedCompUnits = emptyList(),
            shopOffers = listOf(
                JccShopOffer("萨勒芬妮", "Seraphine", RectI(300, 300, 450, 340), slot = 1, isCarry = true, cost = 5),
            ),
            shopVisible = true,
            shopGold = 15,
        )
        val view = JccAssistantOverlayView(RuntimeEnvironment.getApplication())
        view.setAnalysis(shopAnalysis, 800, 1600)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, 800, 1600)
        val bitmap = Bitmap.createBitmap(800, 1600, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        var painted = false
        for (y in 180 until 300) {
            for (x in 280 until 480) {
                if (Color.alpha(bitmap.getPixel(x, y)) > 0) {
                    painted = true
                    break
                }
            }
            if (painted) break
        }
        assertTrue("MUA badge should paint above the shop champion", painted)
    }

    @Test
    fun `assistant panel binds comp and renders grid and advice`() {
        val view = JccAssistantPanelView(
            context = RuntimeEnvironment.getApplication(),
            onPrevComp = {},
            onNextComp = {},
            onTogglePause = {},
            onStop = {},
            onDragBy = { _, _ -> },
        )
        view.bind(
            comp,
            JccMetaSnapshot(comps = listOf(comp), augments = emptyList()),
            analysis.copy(
                shopOffers = listOf(
                    JccShopOffer("萨勒芬妮", "Seraphine", RectI(300, 300, 450, 340), slot = 1, isCarry = true, cost = 5),
                ),
                shopVisible = true,
                shopGold = 15,
            ),
            paused = false,
            autoRoll = true,
            autoStatus = "Đang tự roll lần 2",
        )
        view.measure(
            View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        assertTrue(view.measuredHeight > 100)
        val bitmap = Bitmap.createBitmap(view.measuredWidth, view.measuredHeight, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        var painted = false
        for (y in 0 until bitmap.height) {
            for (x in 0 until bitmap.width) {
                if (Color.alpha(bitmap.getPixel(x, y)) > 0) {
                    painted = true
                    break
                }
            }
            if (painted) break
        }
        assertTrue("panel should paint", painted)
    }
}
