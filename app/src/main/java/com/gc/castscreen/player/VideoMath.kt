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

    /**
     * 把视频坐标系下的点 [pointX],[pointY] 经"旋转 + 铺满裁剪"后映射到视频纹理坐标系。
     * 与 [android.graphics.Matrix] 的语义一致,可在纯 JVM 下测试。
     *
     * 这与 [VideoTransformer.apply] 构造的矩阵 `T(+c) · R · S · T(-c)` 逐点等价:
     * `M·p = c + R(r) · S(s) · (p - c)`,即"绕视频中心 c 先缩放再旋转"。返回点仍在
     * 视频纹理坐标系(TextureView 通过自身 layout 把纹理贴到 view 区域)。
     *
     * 注:[android.graphics.Matrix.postRotate] 在 y 轴向下的屏幕坐标里是顺时针旋转,
     * 数学上等价 `(x,y) → (x·cosθ + y·sinθ, -x·sinθ + y·cosθ)`。
     */
    fun mapPoint(
        rotation: Int,
        videoW: Float, videoH: Float,
        viewW: Float, viewH: Float,
        pointX: Float, pointY: Float
    ): Pair<Float, Float> {
        val r = normalize(rotation)
        val s = computeScale(r, videoW, videoH, viewW, viewH)
        val cx = videoW / 2f
        val cy = videoH / 2f
        // M·p = c + R(r) · S(s) · (p - c)
        val dx = (pointX - cx) * s
        val dy = (pointY - cy) * s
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
        // Android Matrix postRotate uses clockwise rotation in screen coords (y-down),
        // which is mathematically: (x,y) → (x·cos + y·sin, -x·sin + y·cos)
        val rx = dx * cosR + dy * sinR
        val ry = -dx * sinR + dy * cosR
        return (cx + rx) to (cy + ry)
    }
}
