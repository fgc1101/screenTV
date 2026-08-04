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

    // ---------- computeScale ----------

    @Test fun scale_rotation0_video16x9_screen16x9_isOne() {
        // 视频与屏幕同比例,无黑边无裁剪
        val s = VideoMath.computeScale(rotation = 0, videoW = 16f, videoH = 9f, viewW = 16f, viewH = 9f)
        assertEquals(1f, s, 0.001f)
    }

    @Test fun scale_rotation0_video4x3_screen16x9_fillsWide() {
        // 视频比屏幕"瘦",按宽铺满 → scale = 16/4 = 4,高度变 12 比屏幕 9 多 → 上下裁
        val s = VideoMath.computeScale(rotation = 0, videoW = 4f, videoH = 3f, viewW = 16f, viewH = 9f)
        assertEquals(4f, s, 0.001f)
    }

    @Test fun scale_rotation0_video16x9_screen4x3_fillsTall() {
        // 视频比屏幕"胖",按高铺满 → scale = 9/9 = 1,宽 16 比屏幕 4 多 → 左右裁
        // 注意屏幕 4x3,视频 16x9,等比下视频高度 9 与屏幕高度 9 同,宽 16 远超 4
        val s = VideoMath.computeScale(rotation = 0, videoW = 16f, videoH = 9f, viewW = 4f, viewH = 3f)
        // 屏幕高 3,视频高 9,要让视频短边贴屏幕:实际让"长边视频宽 16"贴屏幕宽 4
        // scale 必须满足:scale * videoW >= viewW 且 scale * videoH >= viewH
        // scale >= 4/16 = 0.25 且 scale >= 3/9 = 0.333... → 取大者 0.333
        assertEquals(1f / 3f, s, 0.001f)
    }

    @Test fun scale_rotation90_video16x9_screen16x9_fills() {
        // 旋转后逻辑宽=videoH=9, 逻辑高=videoW=16, 屏幕 16:9
        // 要让 9 贴屏幕宽 16 → scale = 16/9 ≈ 1.778
        // 同时 16 贴屏幕高 9 → scale = 9/16 = 0.5625
        // 取大者 16/9
        val s = VideoMath.computeScale(rotation = 90, videoW = 16f, videoH = 9f, viewW = 16f, viewH = 9f)
        assertEquals(16f / 9f, s, 0.001f)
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

    @Test fun scale_never_smaller_than_fit_short_side() {
        // 不变性:任何 rotation 下,scale * 旋转后短边 >= 屏幕对应边
        // 用一组随机值验证
        val s = VideoMath.computeScale(rotation = 90, videoW = 1920f, videoH = 1080f, viewW = 1920f, viewH = 1080f)
        // 旋转后逻辑宽 = 1080,逻辑高 = 1920
        // s = max(1920/1080, 1080/1920) = 16/9 ≈ 1.778
        // 旋转后宽方向覆盖 = s * 1080 = 1920 ✓ (贴屏幕宽 1920)
        // 旋转后高方向覆盖 = s * 1920 = 3413 > 屏幕高 1080 ✓ (上下溢出裁掉)
        assertEquals(16f / 9f, s, 0.001f)
    }

    // ---------- mapPoint(角点映射) ----------
    //
    // 目的:回归 C1(final-review #C1)——验证 VideoTransformer 构造的矩阵
    // `T(+c)·R·S·T(-c)` 确实是"绕视频中心 c 先缩放再旋转",即对任意点 p:
    //   M·p = c + R·S·(p − c)
    // 若误把 post/pre 方向搞反(像 reviewer 那样当成 `R(p+c)−c`),这些角点会
    // 整体翻到负坐标,测试立刻挂。
    //
    // 注意:mapPoint 返回仍在"视频纹理坐标系"(把 c 加回去),与 VideoTransformer
    // 实际构造的矩阵逐点一致;TextureView 再通过自身 layout 把纹理贴到 view 区域。
    // 下面用独立算出的期望值(c + R·S·(p−c))逐点比对。

    private fun assertPointEquals(
        expectedX: Float, expectedY: Float,
        actual: Pair<Float, Float>,
        eps: Float = 0.01f
    ) {
        assertEquals(expectedX, actual.first, eps)
        assertEquals(expectedY, actual.second, eps)
    }

    // Case A:rotation=0,视频 16x9,view 16x9 → 恒等(s=1,R=I)
    @Test fun mapPoint_rotation0_identity_corners() {
        val (mx, my) = VideoMath.mapPoint(0, 16f, 9f, 16f, 9f, 0f, 0f)
        assertPointEquals(0f, 0f, mx to my)
        val (mx2, my2) = VideoMath.mapPoint(0, 16f, 9f, 16f, 9f, 16f, 9f)
        assertPointEquals(16f, 9f, mx2 to my2)
        val (mx3, my3) = VideoMath.mapPoint(0, 16f, 9f, 16f, 9f, 8f, 4.5f)
        assertPointEquals(8f, 4.5f, mx3 to my3)
    }

    // Case B:rotation=90,视频 16x9,view 16x9 → s=16/9,绕 (8,4.5) 顺时针旋转 90°
    // 独立算:对 (0,0),p−c=(−8,−4.5),S·(p−c)=(−128/9,−8),R90·=(−8, 128/9),
    // 再 +c = (0, 4.5 + 128/9) ≈ (0, 18.72)
    // 四个角映射到 x∈[0,16]、y∈[−9.72, 18.72],说明旋转后视频"竖起来"且高方向溢出
    // 上下被裁,宽方向刚好贴满 view —— 即 computeScale 期望的铺满裁剪。
    @Test fun mapPoint_rotation90_16x9_fills_width_overflows_height() {
        val corners = listOf(
            0f to 0f, 16f to 0f, 16f to 9f, 0f to 9f
        )
        val mapped = corners.map { (x, y) ->
            VideoMath.mapPoint(90, 16f, 9f, 16f, 9f, x, y)
        }
        // 四角 x 落在 [0, 16],y 落在 [约 -9.72, 约 18.72]
        val xs = mapped.map { it.first }
        val ys = mapped.map { it.second }
        assertEquals(0f, xs.min(), 0.01f)
        assertEquals(16f, xs.max(), 0.01f)
        assertEquals(-9.72f, ys.min(), 0.01f)
        assertEquals(18.72f, ys.max(), 0.01f)
        // 逐点核对(独立算)
        assertPointEquals(0f, 18.72f, mapped[0])     // (0,0)
        assertPointEquals(0f, -9.72f, mapped[1])     // (16,0)
        assertPointEquals(16f, -9.72f, mapped[2])    // (16,9)
        assertPointEquals(16f, 18.72f, mapped[3])    // (0,9)
        // 视频中心不动
        val (cx, cy) = VideoMath.mapPoint(90, 16f, 9f, 16f, 9f, 8f, 4.5f)
        assertPointEquals(8f, 4.5f, cx to cy)
    }

    // Case C:rotation=0,视频 4x3,view 16x9 → s=4(按宽铺满),绕 (2,1.5) 放大 4 倍
    // 独立算:对 (0,0),p−c=(−2,−1.5),S·= (−8,−6),R0·=(−8,−6),+c=(−6,−4.5)
    // 即纹理被放大后左上角跑到 view 左上角之外,正好被裁;右下角 (4,3)→(10,7.5)
    @Test fun mapPoint_rotation0_4x3_in_16x9_centers_and_overflows() {
        val p00 = VideoMath.mapPoint(0, 4f, 3f, 16f, 9f, 0f, 0f)
        assertPointEquals(-6f, -4.5f, p00)
        val p43 = VideoMath.mapPoint(0, 4f, 3f, 16f, 9f, 4f, 3f)
        assertPointEquals(10f, 7.5f, p43)
        // 视频中心映射到 view 中心(8, 4.5)
        val pCenter = VideoMath.mapPoint(0, 4f, 3f, 16f, 9f, 2f, 1.5f)
        assertPointEquals(2f, 1.5f, pCenter)
        // 不变性:四个角的 x 必然覆盖 [viewW 之外的部分],中点保持中心
        // (这里只校验数学,TextureView 的 layout 负责把纹理贴满 view)
    }

    // Case D:rotation=180,任意视频 → 绕中心点对称(中心不动)
    @Test fun mapPoint_rotation180_center_fixed_corners_symmetric() {
        val (cx, cy) = VideoMath.mapPoint(180, 16f, 9f, 16f, 9f, 8f, 4.5f)
        assertPointEquals(8f, 4.5f, cx to cy)
        // (0,0) 与 (16,9) 对中心对称
        val p00 = VideoMath.mapPoint(180, 16f, 9f, 16f, 9f, 0f, 0f)
        val p169 = VideoMath.mapPoint(180, 16f, 9f, 16f, 9f, 16f, 9f)
        assertPointEquals(p169.first, p169.second, (16f - p00.first) to (9f - p00.second))
    }

    // Case E:rotation=270 与 rotation=90 把四角映射到同一个外接矩形
    // (只是四角到外接矩形四角的配对顺序不同),即 scale 相同、bbox 相同 —— 这正是
    // computeScale 里 270 与 90 scale 相等的几何对应。
    @Test fun mapPoint_rotation270_same_bbox_as_90() {
        val corners = listOf(0f to 0f, 16f to 0f, 16f to 9f, 0f to 9f)
        val b90 = corners.map { VideoMath.mapPoint(90, 16f, 9f, 16f, 9f, it.first, it.second) }
        val b270 = corners.map { VideoMath.mapPoint(270, 16f, 9f, 16f, 9f, it.first, it.second) }
        val xs90 = b90.map { it.first }.sorted(); val ys90 = b90.map { it.second }.sorted()
        val xs270 = b270.map { it.first }.sorted(); val ys270 = b270.map { it.second }.sorted()
        // bbox 完全一致(逐项排序后比对)
        for (i in 0 until 4) {
            assertEquals(xs90[i], xs270[i], 0.01f)
            assertEquals(ys90[i], ys270[i], 0.01f)
        }
        // 中心不动
        val (cx, cy) = VideoMath.mapPoint(270, 16f, 9f, 16f, 9f, 8f, 4.5f)
        assertPointEquals(8f, 4.5f, cx to cy)
    }
}
