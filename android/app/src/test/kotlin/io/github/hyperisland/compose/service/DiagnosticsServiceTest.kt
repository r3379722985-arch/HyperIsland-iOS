package io.github.hyperisland.compose.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsServiceTest {

    @Test
    fun reportPlainTextKeepsSectionsAndLines() {
        val report = DiagnosticsReport(
            listOf(
                DiagnosticsSection("应用", listOf("版本: 3.3.9-ios.8 (2026122711)")),
                DiagnosticsSection("LSPosed / 模块", listOf("模块激活: 是", "作用域: com.android.systemui")),
            ),
        )
        val text = report.toPlainText()
        assertTrue(text.startsWith("HyperIsland 诊断自检（只读）"))
        assertTrue(text.contains("[应用]\n版本: 3.3.9-ios.8 (2026122711)"))
        assertTrue(text.contains("[LSPosed / 模块]\n模块激活: 是\n作用域: com.android.systemui"))
    }

    @Test
    fun glassContrastAtSixtyPercentPassesWhiteBackground() {
        // 裁决值：#101014 @ 60% 叠纯白底，白字主标题应 ≥ 4.5:1（实算约 4.97:1）。
        val estimate = GlassContrastEstimate.whiteTextOnWhiteBackground("#101014", 60)
        assertNotNull(estimate)
        assertEquals(4.97, estimate!!.titleRatio, 0.05)
        assertTrue(estimate.titleRatio >= 4.5)
        // 58% 是刚过 4.5 的下限附近，57% 不过线——60% 留的余量是必要的。
        assertTrue(
            GlassContrastEstimate.whiteTextOnWhiteBackground("#101014", 58)!!.titleRatio >= 4.5,
        )
        assertTrue(
            GlassContrastEstimate.whiteTextOnWhiteBackground("#101014", 57)!!.titleRatio < 4.5,
        )
    }

    @Test
    fun glassContrastSubtitleOpacityMatters() {
        val estimate = GlassContrastEstimate.whiteTextOnWhiteBackground("#101014", 60)!!
        // 副标题 85% 约 4.11:1、90% 约 4.39:1，都低于主标题；
        // 这正是副标题不透明度下限取 85–90% 的原因，低于此明显发灰。
        assertEquals(4.11, estimate.subtitleRatio(0.85), 0.05)
        assertEquals(4.39, estimate.subtitleRatio(0.90), 0.05)
        assertTrue(estimate.subtitleRatio(0.65) < estimate.subtitleRatio(0.85))
        assertTrue(estimate.subtitleRatio(1.0) == estimate.titleRatio)
    }

    @Test
    fun glassContrastFallbackAndOldPreset() {
        // 模糊不可用时兜底 85%：对比度远超 4.5。
        val fallback = GlassContrastEstimate.whiteTextOnWhiteBackground("#101014", 85)!!
        assertTrue(fallback.titleRatio > 10.0)
        // 旧预设 #FFE7DE @ 3%：白字压白底约 1.0:1，就是看不清的根源。
        val old = GlassContrastEstimate.whiteTextOnWhiteBackground("#FFE7DE", 3)!!
        assertEquals(1.0, old.titleRatio, 0.05)
        // 不透明度越界被 clamp，不崩。
        assertEquals(
            GlassContrastEstimate.whiteTextOnWhiteBackground("#101014", 100)!!.titleRatio,
            GlassContrastEstimate.whiteTextOnWhiteBackground("#101014", 250)!!.titleRatio,
            0.0,
        )
    }

    @Test
    fun glassContrastRejectsUnparseableColor() {
        assertNull(GlassContrastEstimate.whiteTextOnWhiteBackground("", 60))
        assertNull(GlassContrastEstimate.whiteTextOnWhiteBackground("#12", 60))
        assertNull(GlassContrastEstimate.whiteTextOnWhiteBackground("not-a-color", 60))
        // #AARRGGBB 取 RGB 部分，与 #RRGGBB 等价。
        assertEquals(
            GlassContrastEstimate.whiteTextOnWhiteBackground("#101014", 60)!!.titleRatio,
            GlassContrastEstimate.whiteTextOnWhiteBackground("#FF101014", 60)!!.titleRatio,
            0.0,
        )
    }
}
