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
}
