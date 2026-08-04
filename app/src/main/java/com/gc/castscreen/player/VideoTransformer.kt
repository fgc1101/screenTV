package com.gc.castscreen.player

import android.graphics.Matrix
import android.view.TextureView

/**
 * 把 [VideoMath] 的纯算数结果应用到 [TextureView]。
 *
 * 变换思路(对视频坐标系,原点在视频左上角):
 *   1. 平移使视频中心到原点
 *   2. 绕原点旋转
 *   3. 缩放
 *   4. 平移回视频左上角原点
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

        val rotation = VideoMath.normalize(rotationDeg)
        val scale = VideoMath.computeScale(rotation, videoW, videoH, viewW, viewH)

        val matrix = Matrix()
        matrix.setTranslate(videoW / 2f, videoH / 2f)
        matrix.postRotate(rotation.toFloat())
        matrix.postScale(scale, scale)
        matrix.postTranslate(-videoW / 2f, -videoH / 2f)
        textureView.setTransform(matrix)
    }
}
