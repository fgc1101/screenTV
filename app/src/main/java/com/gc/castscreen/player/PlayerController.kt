package com.gc.castscreen.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Surface
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import com.gc.castscreen.service.RendererStateMachine
import com.gc.castscreen.service.RendererStateMachine.TransportState
import com.gc.castscreen.util.Logger

/**
 * ExoPlayer 封装。把播放器事件回灌到 [RendererStateMachine],
 * SOAP 入口(stateMachine.setAvTransportUri/play/pause/seek/stop)经状态机 dispatch 到
 * PlayerActivity.PlayerCommands,再转到这里。
 *
 * 进度心跳 500ms 一次,仅供 GetPositionInfo 轮询读;不触发 GENA 事件(避免洪流)。
 */
class PlayerController(
    context: Context,
    private val stateMachine: RendererStateMachine
) {

    interface UiListener {
        fun onBuffering(visible: Boolean)
        fun onError(message: String)
        fun onVideoSizeChanged(size: VideoSize)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val player = ExoPlayer.Builder(context).build()

    @Volatile
    var uiListener: UiListener? = null

    @Volatile
    private var currentUri: String? = null

    val videoSize: VideoSize? get() = player.videoSize.takeIf { it.width > 0 }

    private val progressRunnable = object : Runnable {
        override fun run() {
            val pos = player.currentPosition.coerceAtLeast(0L)
            // ExoPlayer.duration 在未知时返回 C.TIME_UNSET(== Long.MIN_VALUE),
            // 直接用 `> 0` 判断最稳;未知时按 0 上报,GetPositionInfo 端会回 "0:00:00"
            val dur = player.duration
            stateMachine.updateProgress(pos, if (dur > 0) dur else 0L)
            mainHandler.postDelayed(this, PROGRESS_INTERVAL_MS)
        }
    }

    init {
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> uiListener?.onBuffering(true)
                    Player.STATE_READY -> {
                        uiListener?.onBuffering(false)
                        // READY 时按 playWhenSync 决定状态
                        val target = if (player.playWhenReady) TransportState.PLAYING else TransportState.PAUSED_PLAYBACK
                        stateMachine.updateFromPlayer(target)
                    }
                    Player.STATE_ENDED -> {
                        uiListener?.onBuffering(false)
                        stateMachine.onPlaybackEnded()
                    }
                    Player.STATE_IDLE -> {
                        uiListener?.onBuffering(false)
                        // 不主动改状态:IDLE 可能是 setSource 中间态,真正状态由 play/pause 调用驱动
                    }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                // 双保险:状态机以 READY 时的最终值为准,这里仅在 READY 之外校正暂停/恢复
                if (player.playbackState == Player.STATE_READY) {
                    val target = if (isPlaying) TransportState.PLAYING else TransportState.PAUSED_PLAYBACK
                    stateMachine.updateFromPlayer(target)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                Logger.e("player error", error)
                uiListener?.onError(error.message ?: "playback error")
                stateMachine.updateFromPlayer(TransportState.STOPPED)
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                uiListener?.onVideoSizeChanged(videoSize)
            }
        })
    }

    fun setSource(uri: String) {
        val sameUri = uri == currentUri && player.mediaItemCount > 0
        val canResume = player.playbackState == Player.STATE_READY
            || player.playbackState == Player.STATE_BUFFERING
        if (sameUri && canResume) {
            // 同源且仍可恢复(READY/BUFFERING)→ 不重置,直接 play。
            // 若已 STATE_ENDED(自然播完)或 STATE_IDLE(从未起播),即便同 URI 也必须
            // 重新 setMediaItem + prepare,否则 controller.play() 会作用在已耗尽的 item 上。
            return
        }
        currentUri = uri
        Logger.i("controller setSource: $uri")
        player.setMediaItem(MediaItem.Builder().setUri(uri).build())
        player.prepare()
        startProgressHeartbeat()
    }

    fun play() {
        player.play()
        if (player.playbackState == Player.STATE_READY) {
            stateMachine.updateFromPlayer(TransportState.PLAYING)
        }
    }

    fun pause() {
        player.pause()
        if (player.playbackState == Player.STATE_READY) {
            stateMachine.updateFromPlayer(TransportState.PAUSED_PLAYBACK)
        }
    }

    fun seekTo(ms: Long) {
        if (ms >= 0) player.seekTo(ms)
    }

    fun stop() {
        player.stop()
        stopProgressHeartbeat()
        currentUri = null
    }

    fun setSurface(surface: Surface?) {
        player.setVideoSurface(surface)
    }

    fun isPlaying(): Boolean = player.isPlaying

    fun release() {
        stopProgressHeartbeat()
        player.release()
    }

    private fun startProgressHeartbeat() {
        mainHandler.removeCallbacks(progressRunnable)
        mainHandler.postDelayed(progressRunnable, PROGRESS_INTERVAL_MS)
    }

    private fun stopProgressHeartbeat() {
        mainHandler.removeCallbacks(progressRunnable)
    }

    companion object {
        private const val PROGRESS_INTERVAL_MS = 500L
    }
}
