package com.gc.castscreen.player

/**
 * 旋转 + 铺满裁剪的纯算数部分。无 Android 依赖,便于 JVM 单测。
 *
 * "铺满裁剪"语义:让视频(旋转后)的短边贴满屏幕对应边,长边溢出部分被裁掉,
 * 既不留黑边也不显示不全。
 */
object VideoMath {

    /** 把任意角度归一化到 [0, 360) */
    fun normalize(deg: Int): Int {
        val m = deg % 360
        return if (m < 0) m + 360 else m
    }

    /**
     * 计算"铺满裁剪"所需的整体缩放因子。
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
        return maxOf(scaleX, scaleY)
    }
}
