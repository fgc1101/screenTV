package com.gc.castscreen.player

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoMathTest {

    // ---------- normalize ----------

    @Test fun normalize_zero_stays_zero() {
        assertEquals(0, VideoMath.normalize(0))
    }

    @Test fun normalize_90_stays_90() {
        assertEquals(90, VideoMath.normalize(90))
    }

    @Test fun normalize_360_becomes_zero() {
        assertEquals(0, VideoMath.normalize(360))
    }

    @Test fun normalize_negative_90_becomes_270() {
        assertEquals(270, VideoMath.normalize(-90))
    }

    @Test fun normalize_450_becomes_90() {
        assertEquals(90, VideoMath.normalize(450))
    }

    @Test fun normalize_negative_270_becomes_90() {
        assertEquals(90, VideoMath.normalize(-270))
    }

    // ---------- computeScale(contain:短边贴满,长边方向留黑边) ----------

    @Test fun scale_rotation0_video16x9_screen16x9_isOne() {
        // 视频与 view 同比例,contain 也是 1(完全铺满)
        val s = VideoMath.computeScale(rotation = 0, videoW = 16f, videoH = 9f, viewW = 16f, viewH = 9f)
        assertEquals(1f, s, 0.001f)
    }

    @Test fun scale_rotation0_video4x3_screen16x9_fitsTall() {
        // 视频 4x3 比 view 16x9 "瘦"(高/宽比更大):scale 取小者 = 9/3 = 3
        // 缩放后视频 = 12x9,水平方向留 (16-12)/2 = 2 黑边,垂直刚好
        val s = VideoMath.computeScale(rotation = 0, videoW = 4f, videoH = 3f, viewW = 16f, viewH = 9f)
        assertEquals(3f, s, 0.001f)
    }

    @Test fun scale_rotation0_video16x9_screen4x3_fitsWide() {
        // 视频 16x9 比 view 4x3 "胖":scale 取小者 = 4/16 = 0.25
        // 缩放后视频 = 4x2.25,水平刚好,垂直方向留 (3-2.25)/2 = 0.375 黑边
        val s = VideoMath.computeScale(rotation = 0, videoW = 16f, videoH = 9f, viewW = 4f, viewH = 3f)
        assertEquals(0.25f, s, 0.001f)
    }

    @Test fun scale_rotation90_video16x9_screen16x9_fitsWithSidePadding() {
        // 旋转后逻辑宽=videoH=9,逻辑高=videoW=16
        // contain: scale = min(16/9, 9/16) = 9/16
        // 旋转+缩放后水平方向 9*(9/16)=5.0625 留黑边,垂直方向 16*(9/16)=9 刚好
        val s = VideoMath.computeScale(rotation = 90, videoW = 16f, videoH = 9f, viewW = 16f, viewH = 9f)
        assertEquals(9f / 16f, s, 0.001f)
    }

    @Test fun scale_rotation270_same_as_90() {
        val s90 = VideoMath.computeScale(rotation = 90, videoW = 16f, videoH = 9f, viewW = 16f, viewH = 9f)
        val s270 = VideoMath.computeScale(rotation = 270, videoW = 16f, videoH = 9f, viewW = 16f, viewH = 9f)
        assertEquals(s90, s270, 0.001f)
    }

    @Test fun scale_rotation180_same_as_0() {
        val s0 = VideoMath.computeScale(rotation = 0, videoW = 16f, videoH = 9f, viewW = 16f, viewH = 9f)
        val s180 = VideoMath.computeScale(rotation = 180, videoW = 16f, videoH = 9f, viewW = 16f, viewH = 9f)
        assertEquals(s0, s180, 0.001f)
    }

    @Test fun scale_contain_never_overflows() {
        // 不变性:contain 模式下,缩放后视频旋转 bounding 的两个边都 ≤ view 对应边
        // 用一组实际值验证:视频 1920x1080,view 1920x1080,rotation=90
        val s = VideoMath.computeScale(rotation = 90, videoW = 1920f, videoH = 1080f, viewW = 1920f, viewH = 1080f)
        // 旋转后 logicalW=1080, logicalH=1920
        // s = min(1920/1080, 1080/1920) = 1080/1920 = 9/16 = 0.5625
        assertEquals(9f / 16f, s, 0.001f)
        // 旋转+缩放后 bounding:水平 = 1080 * 9/16 = 607.5 ≤ 1920 ✓;垂直 = 1920 * 9/16 = 1080 = viewH ✓
    }

    // ---------- mapCorner(view 空间角点映射) ----------
    //
    // 验证 VideoTransformer 通过 setPolyToPoly 构造的矩阵 M 满足
    //   M·p = viewCenter + R(r) · S(scale) · (D^-1(p) − videoCenter)
    // 其中 D 是 TextureView 默认拉伸。期望值按 contain 语义(scale = min)手算。

    private fun assertPointEquals(
        expectedX: Float, expectedY: Float,
        actual: Pair<Float, Float>,
        eps: Float = 0.01f
    ) {
        assertEquals(expectedX, actual.first, eps)
        assertEquals(expectedY, actual.second, eps)
    }

    // Case A:rotation=0,视频与 view 同尺寸同比例 → 恒等
    @Test fun mapCorner_rotation0_same_size_is_identity() {
        assertPointEquals(0f, 0f, VideoMath.mapCorner(0, 16f, 9f, 16f, 9f, 0f, 0f))
        assertPointEquals(16f, 0f, VideoMath.mapCorner(0, 16f, 9f, 16f, 9f, 16f, 0f))
        assertPointEquals(16f, 9f, VideoMath.mapCorner(0, 16f, 9f, 16f, 9f, 16f, 9f))
        assertPointEquals(0f, 9f, VideoMath.mapCorner(0, 16f, 9f, 16f, 9f, 0f, 9f))
    }

    // Case B:rotation=0,视频 4x3,view 16x9 → contain scale=3,缩放后 12x9 居中,左右各 2 黑边
    // view 4 角映射到 (2,0)-(14,9) 矩形
    @Test fun mapCorner_rotation0_4x3_in_16x9_centers_with_side_padding() {
        assertPointEquals(2f, 0f, VideoMath.mapCorner(0, 4f, 3f, 16f, 9f, 0f, 0f))
        assertPointEquals(14f, 0f, VideoMath.mapCorner(0, 4f, 3f, 16f, 9f, 16f, 0f))
        assertPointEquals(14f, 9f, VideoMath.mapCorner(0, 4f, 3f, 16f, 9f, 16f, 9f))
        assertPointEquals(2f, 9f, VideoMath.mapCorner(0, 4f, 3f, 16f, 9f, 0f, 9f))
        // view 中心不动
        assertPointEquals(8f, 4.5f, VideoMath.mapCorner(0, 4f, 3f, 16f, 9f, 8f, 4.5f))
    }

    // Case C:rotation=90,16x9 in 16x9,scale=9/16,旋转后视频 9x5.0625,垂直贴满,水平居中
    // view 4 角映射到 (5.46875,0)-(10.53125,9) 矩形
    @Test fun mapCorner_rotation90_centers_with_side_padding() {
        assertPointEquals(5.46875f, 9f, VideoMath.mapCorner(90, 16f, 9f, 16f, 9f, 0f, 0f))
        assertPointEquals(5.46875f, 0f, VideoMath.mapCorner(90, 16f, 9f, 16f, 9f, 16f, 0f))
        assertPointEquals(10.53125f, 0f, VideoMath.mapCorner(90, 16f, 9f, 16f, 9f, 16f, 9f))
        assertPointEquals(10.53125f, 9f, VideoMath.mapCorner(90, 16f, 9f, 16f, 9f, 0f, 9f))
        // view 中心映射到自身
        assertPointEquals(8f, 4.5f, VideoMath.mapCorner(90, 16f, 9f, 16f, 9f, 8f, 4.5f))
    }

    // Case D:rotation=180,view 4 角对中心点对称翻转
    @Test fun mapCorner_rotation180_swaps_diagonal_corners() {
        assertPointEquals(16f, 9f, VideoMath.mapCorner(180, 16f, 9f, 16f, 9f, 0f, 0f))
        assertPointEquals(0f, 9f, VideoMath.mapCorner(180, 16f, 9f, 16f, 9f, 16f, 0f))
        assertPointEquals(0f, 0f, VideoMath.mapCorner(180, 16f, 9f, 16f, 9f, 16f, 9f))
        assertPointEquals(16f, 0f, VideoMath.mapCorner(180, 16f, 9f, 16f, 9f, 0f, 9f))
    }

    // Case E:rotation=270 与 rotation=90 把 4 角映射到同一个外接矩形
    @Test fun mapCorner_rotation270_same_bbox_as_90() {
        val corners = listOf(0f to 0f, 16f to 0f, 16f to 9f, 0f to 9f)
        val b90 = corners.map { VideoMath.mapCorner(90, 16f, 9f, 16f, 9f, it.first, it.second) }
        val b270 = corners.map { VideoMath.mapCorner(270, 16f, 9f, 16f, 9f, it.first, it.second) }
        val xs90 = b90.map { it.first }.sorted(); val ys90 = b90.map { it.second }.sorted()
        val xs270 = b270.map { it.first }.sorted(); val ys270 = b270.map { it.second }.sorted()
        for (i in 0 until 4) {
            assertEquals(xs90[i], xs270[i], 0.01f)
            assertEquals(ys90[i], ys270[i], 0.01f)
        }
        assertPointEquals(8f, 4.5f, VideoMath.mapCorner(270, 16f, 9f, 16f, 9f, 8f, 4.5f))
    }
}
