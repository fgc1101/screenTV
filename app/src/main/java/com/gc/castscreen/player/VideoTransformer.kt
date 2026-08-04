package com.gc.castscreen.player

import android.graphics.Matrix
import android.view.TextureView

/**
 * 把 [VideoMath] 的纯算数结果应用到 [TextureView]。
 *
 * 变换思路(对视频坐标系,原点在视频左上角):
 *   1. 平移使视频中心到原点
 *   2. 绕原点旋转 + 缩放(合成一步:`R · S · (p − c)`)
 *   3. 平移回视频中心
 *
 * 等价矩阵 `M = T(+c) · R · S · T(-c)`(`postXxx` 是右乘,故作用于点 p 时为
 * `M·p = c + R·S·(p − c)`,即绕视频中心 c 先缩放再旋转)。
 *
 * 这里用 [VideoMath.mapPoint] 算出 4 个角点的映射,再交给 [Matrix.setPolyToPoly]
 * 拟合仿射矩阵,保证"纯算数"与"应用到 TextureView"走同一条数学路径,互相回归。
 *
 * TextureView 的 setTransform 把这个矩阵作用于"视频纹理 → view"的映射,
 * view 自身尺寸保持 match_parent(== 屏幕尺寸),不修改 view layout。
 */
object VideoTransformer {

    fun apply(textureView: TextureView, rotationDeg: Int, videoW: Float, videoH: Float) {
        if (videoW <= 0f || videoH <= 0f) return
        val viewW = textureView.width.toFloat()
        val viewH = textureView.height.toFloat()
        if (viewW <= 0f || viewH <= 0f) return

        val src = floatArrayOf(
            0f, 0f,
            videoW, 0f,
            videoW, videoH,
            0f, videoH
        )
        val dst = FloatArray(8)
        for (i in 0 until 4) {
            val (mx, my) = VideoMath.mapPoint(
                rotation = rotationDeg,
                videoW = videoW, videoH = videoH,
                viewW = viewW, viewH = viewH,
                pointX = src[i * 2], pointY = src[i * 2 + 1]
            )
            dst[i * 2] = mx
            dst[i * 2 + 1] = my
        }
        val matrix = Matrix()
        matrix.setPolyToPoly(src, 0, dst, 0, 4)
        textureView.setTransform(matrix)
    }
}
