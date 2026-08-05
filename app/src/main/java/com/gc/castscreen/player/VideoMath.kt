package com.gc.castscreen.player

/**
 * 旋转 + 等比适配(contain)的纯算数部分。无 Android 依赖,便于 JVM 单测。
 *
 * "等比适配"语义:让视频(旋转后)整体放入 view 内,短边贴满、长边方向留黑边,
 * 不裁剪、不变形。横屏 16:9 视频在 16:9 TV 上正好铺满;
 * 竖屏 9:16 视频在 16:9 TV 上居中显示,左右黑边。
 */
object VideoMath {

    /** 把任意角度归一化到 [0, 360) */
    fun normalize(deg: Int): Int {
        val m = deg % 360
        return if (m < 0) m + 360 else m
    }

    /**
     * 计算"等比适配 contain"所需的整体缩放因子:取两个方向的较小值,
     * 保证视频旋转后整体放入 view(短边贴满,长边方向留黑边)。
     *
     * @param rotation 已归一化到 [0, 360) 的角度;调用者应先过 [normalize]
     * @param videoW 视频原始宽
     * @param videoH 视频原始高
     * @param viewW TextureView 显示宽(== 屏幕宽)
     * @param viewH TextureView 显示高(== 屏幕高)
     * @return 缩放因子,VideoTransformer 据此构造 Matrix
     */
    fun computeScale(rotation: Int, videoW: Float, videoH: Float, viewW: Float, viewH: Float): Float {
        if (videoW <= 0f || videoH <= 0f || viewW <= 0f || viewH <= 0f) return 1f
        // 旋转 90/270 时,视频逻辑宽高互换
        val rotated = rotation == 90 || rotation == 270
        val logicalW = if (rotated) videoH else videoW
        val logicalH = if (rotated) videoW else videoH
        val scaleX = viewW / logicalW
        val scaleY = viewH / logicalH
        return minOf(scaleX, scaleY)
    }

    /**
     * 把 view 空间下的点 ([px], [py]) 经"撤销默认拉伸 + 缩放 + 旋转 + 中心对齐"
     * 后映射到 view 空间下的新位置。与 [android.graphics.Matrix.setPolyToPoly]
     * 在 VideoTransformer 中构造的矩阵逐点等价,用于纯 JVM 单测互相回归。
     *
     * 数学推导:
     *   - TextureView 默认行为 D:把视频 buffer 拉伸成 view 尺寸(viewW x viewH)
     *   - setTransform(M) 的渲染语义:view 像素 P_final 显示 M^-1(P_final) 处的默认内容
     *   - 期望的最终效果:视频经过"缩放 + 绕中心旋转 r + 平移到 view 中心"
     *   - 解出 M = T(viewCenter) · R(r) · S(scale) · T(-videoCenter) · D^-1
     *
     * 即对 view 点 p:
     *   M·p = viewCenter + R(r) · S(scale) · (D^-1(p) − videoCenter)
     *
     * 其中 D^-1(p) = (p.x · videoW/viewW, p.y · videoH/viewH)。
     */
    fun mapCorner(
        rotation: Int,
        videoW: Float, videoH: Float,
        viewW: Float, viewH: Float,
        px: Float, py: Float
    ): Pair<Float, Float> {
        val r = normalize(rotation)
        val s = computeScale(r, videoW, videoH, viewW, viewH)
        // 1. 撤销默认拉伸:view → video 像素
        var x = px * videoW / viewW
        var y = py * videoH / viewH
        // 2. 平移使视频中心到原点
        x -= videoW / 2f
        y -= videoH / 2f
        // 3. 缩放
        x *= s
        y *= s
        // 4. 旋转(绕原点;Matrix.postRotate 在 y 向下的屏幕坐标里是顺时针)
        val cosR: Float
        val sinR: Float
        when (r) {
            0 -> { cosR = 1f;  sinR = 0f }
            90 -> { cosR = 0f;  sinR = 1f }
            180 -> { cosR = -1f; sinR = 0f }
            270 -> { cosR = 0f;  sinR = -1f }
            else -> {
                val rad = Math.toRadians(r.toDouble())
                cosR = Math.cos(rad).toFloat()
                sinR = Math.sin(rad).toFloat()
            }
        }
        val rx = x * cosR + y * sinR
        val ry = -x * sinR + y * cosR
        // 5. 平移到 view 中心
        return (viewW / 2f + rx) to (viewH / 2f + ry)
    }
}
