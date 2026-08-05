package com.gc.castscreen.player

import android.graphics.Matrix
import android.view.TextureView

/**
 * 把 [VideoMath] 的纯算数结果应用到 [TextureView]。
 *
 * TextureView 默认行为:把视频 buffer 拉伸成 view 尺寸(viewW x viewH),
 * 当视频宽高比 ≠ view 宽高比时会变形。setTransform(M) 在 view 坐标空间施加
 * 额外变换:view 像素 P_final 显示 M^-1(P_final) 处的默认内容。
 *
 * 因此 M 必须是 view→view 变换(不能是 video→video)。构造思路:
 *   M = T(viewCenter) · R(r) · S(scale) · T(-videoCenter) · D^-1
 *
 * 这里用 [VideoMath.mapCorner] 算出 view 4 个角点经 M 后的位置,再用
 * [Matrix.setPolyToPoly] 拟合仿射矩阵,保证"纯算数"与"应用到 TextureView"
 * 走同一条数学路径,互相回归。
 */
object VideoTransformer {

    fun apply(textureView: TextureView, rotationDeg: Int, videoW: Float, videoH: Float) {
        if (videoW <= 0f || videoH <= 0f) return
        val viewW = textureView.width.toFloat()
        val viewH = textureView.height.toFloat()
        if (viewW <= 0f || viewH <= 0f) return

        val src = floatArrayOf(
            0f, 0f,
            viewW, 0f,
            viewW, viewH,
            0f, viewH
        )
        val dst = FloatArray(8)
        for (i in 0 until 4) {
            val (mx, my) = VideoMath.mapCorner(
                rotation = rotationDeg,
                videoW = videoW, videoH = videoH,
                viewW = viewW, viewH = viewH,
                px = src[i * 2], py = src[i * 2 + 1]
            )
            dst[i * 2] = mx
            dst[i * 2 + 1] = my
        }
        val matrix = Matrix()
        matrix.setPolyToPoly(src, 0, dst, 0, 4)
        textureView.setTransform(matrix)
    }
}
