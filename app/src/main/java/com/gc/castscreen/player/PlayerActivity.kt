package com.gc.castscreen.player

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.KeyEvent
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.gc.castscreen.R
import com.gc.castscreen.service.DlnaService
import com.gc.castscreen.service.RendererStateMachine
import com.gc.castscreen.util.Logger

/**
 * 投屏播放页。生命周期内:绑定 DlnaService → 注册 PlayerCommands → 从 snapshot 起播 →
 * 用户离开(Back/Home)时 onPlayerDetached 让状态机置 STOPPED,GENA 通知手机端。
 *
 * 旋转:D-pad 上=+90°,下=-90°;始终铺满裁剪(VideoTransformer 算法)。
 */
class PlayerActivity : Activity() {

    private lateinit var textureView: TextureView
    private lateinit var tvTitle: TextView
    private lateinit var progressBuffering: ProgressBar
    private lateinit var tvOsd: TextView

    private val mainHandler = Handler(Looper.getMainLooper())
    private val hideOsdRunnable = Runnable { tvOsd.visibility = View.GONE }

    private var service: DlnaService? = null
    private var controller: PlayerController? = null

    @Volatile
    private var rotationDeg = 0

    @Volatile
    private var videoW = 0f

    @Volatile
    private var videoH = 0f

    private val commands = object : RendererStateMachine.PlayerCommands {
        override fun onSetSource(uri: String, title: String?, mimeHint: String?) {
            controller?.setSource(uri)
            if (!title.isNullOrEmpty()) {
                tvTitle.text = title
                tvTitle.visibility = View.VISIBLE
                mainHandler.postDelayed({ tvTitle.visibility = View.GONE }, TITLE_TIMEOUT_MS)
            }
        }

        override fun onPlay() {
            controller?.play()
        }

        override fun onPause() {
            controller?.pause()
        }

        override fun onStop() {
            // 手机端关闭投屏(发 Stop)→ 退出播放页,回待机页;不再停在最后一帧
            controller?.stop()
            if (!isFinishing) finish()
        }

        override fun onSeekTo(positionMs: Long) {
            controller?.seekTo(positionMs)
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val s = (binder as? DlnaService.LocalBinder)?.service() ?: return
            service = s
            val sm = s.stateMachine
            controller = PlayerController(applicationContext, sm).apply {
                uiListener = object : PlayerController.UiListener {
                    override fun onBuffering(visible: Boolean) {
                        progressBuffering.visibility = if (visible) View.VISIBLE else View.GONE
                    }

                    override fun onError(message: String) {
                        tvOsd.text = message
                        tvOsd.visibility = View.VISIBLE
                        mainHandler.removeCallbacks(hideOsdRunnable)
                        mainHandler.postDelayed(hideOsdRunnable, OSD_TIMEOUT_MS)
                    }

                    override fun onVideoSizeChanged(size: androidx.media3.common.VideoSize) {
                        videoW = size.width.toFloat()
                        videoH = size.height.toFloat()
                        applyTransform()
                    }
                }
            }
            sm.onPlayerAttached(commands)

            // Surface 就绪后挂到 controller
            textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, w: Int, h: Int) {
                    controller?.setSurface(Surface(st))
                    applyTransform()
                }
                override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, w: Int, h: Int) {
                    applyTransform()
                }
                override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture): Boolean {
                    controller?.setSurface(null)
                    return true
                }
                override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) {}
            }
            if (textureView.isAvailable) {
                controller?.setSurface(Surface(textureView.surfaceTexture!!))
            }

            // 从 snapshot 起播当前 URI(状态机 dispatchToPlayer 不会重放排队的命令)
            val snap = sm.snapshot()
            if (snap.uri.isNotEmpty()) {
                commands.onSetSource(snap.uri, snap.title.ifEmpty { null }, null)
                // 状态已是 TRANSITIONING/PLAYING,显式触发播放
                controller?.play()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service?.stateMachine?.onPlayerDetached(commands)
            service = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)

        textureView = findViewById(R.id.textureView)
        tvTitle = findViewById(R.id.tvTitle)
        progressBuffering = findViewById(R.id.progressBuffering)
        tvOsd = findViewById(R.id.tvOsd)

        val intent = Intent(this, DlnaService::class.java)
        ContextCompat.startForegroundService(this, intent)
        bindService(intent, connection, Context.BIND_AUTO_CREATE)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> {
                rotationDeg += 90
                showRotationOsd()
                applyTransform()
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                rotationDeg -= 90
                showRotationOsd()
                applyTransform()
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (controller?.isPlaying() == true) controller?.pause() else controller?.play()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun showRotationOsd() {
        val normalized = ((rotationDeg % 360) + 360) % 360
        tvOsd.text = getString(R.string.rotated_fmt, normalized)
        tvOsd.visibility = View.VISIBLE
        mainHandler.removeCallbacks(hideOsdRunnable)
        mainHandler.postDelayed(hideOsdRunnable, OSD_TIMEOUT_MS)
    }

    private fun applyTransform() {
        if (videoW > 0f && videoH > 0f) {
            VideoTransformer.apply(textureView, rotationDeg, videoW, videoH)
        }
    }

    override fun onStop() {
        super.onStop()
        // 用户离开(Back/Home):释放播放器,通知状态机 STOPPED → 手机端按钮变"继续播放"
        controller?.release()
        controller = null
        service?.stateMachine?.onPlayerDetached(commands)
        try {
            unbindService(connection)
        } catch (e: Exception) {
            Logger.w("unbind failed", e)
        }
        finish()
    }

    companion object {
        private const val OSD_TIMEOUT_MS = 2000L
        private const val TITLE_TIMEOUT_MS = 4000L
    }
}
