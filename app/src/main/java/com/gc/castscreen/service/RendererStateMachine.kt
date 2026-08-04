package com.gc.castscreen.service

import android.os.Handler
import android.os.Looper
import com.gc.castscreen.util.Logger
import java.util.concurrent.CopyOnWriteArrayList

/**
 * DMR 唯一状态源。SOAP 处理线程写入命令,播放器在主线程执行;
 * 播放器事件回灌到这里,再驱动 GENA 事件通知手机端。
 */
class RendererStateMachine(
    /** 播放器 UI 未附着时,需要拉起 PlayerActivity(由 DlnaService 提供实现) */
    private val launchPlayerUi: () -> Unit
) {

    enum class TransportState(val upnpName: String) {
        NO_MEDIA_PRESENT("NO_MEDIA_PRESENT"),
        STOPPED("STOPPED"),
        TRANSITIONING("TRANSITIONING"),
        PLAYING("PLAYING"),
        PAUSED_PLAYBACK("PAUSED_PLAYBACK")
    }

    /** 由 PlayerActivity 实现,所有方法在主线程回调 */
    interface PlayerCommands {
        fun onSetSource(uri: String, title: String?, mimeHint: String?)
        fun onPlay()
        fun onPause()
        fun onStop()
        fun onSeekTo(positionMs: Long)
    }

    /** AVTransport 侧状态变化(GENA LastChange 用) */
    fun interface StateListener {
        fun onAvtStateChanged(snapshot: Snapshot)
    }

    data class Snapshot(
        val state: TransportState,
        val uri: String,
        val metadata: String,
        val title: String,
        val durationMs: Long,
        val positionMs: Long
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<StateListener>()

    @Volatile
    var playerCommands: PlayerCommands? = null

    // ---- 状态字段(读多写少,snapshot 时加锁保证一致性) ----
    @Volatile
    private var state = TransportState.NO_MEDIA_PRESENT

    @Volatile
    private var currentUri = ""

    @Volatile
    private var currentMetadata = ""

    @Volatile
    private var currentTitle = ""

    @Volatile
    private var durationMs = 0L

    @Volatile
    private var positionMs = 0L

    @Volatile
    private var nextUri = ""

    @Volatile
    private var nextMetadata = ""

    fun addListener(l: StateListener) = listeners.add(l)

    fun removeListener(l: StateListener) = listeners.remove(l)

    fun snapshot() = Snapshot(state, currentUri, currentMetadata, currentTitle, durationMs, positionMs)

    // ================= SOAP 侧入口(HTTP 线程调用) =================

    /**
     * 换源。手机端可能在播放中直接推新 URI(抖音快速切视频),播放器需支持热切换。
     * 不等 Play 到达就自动起播:B站/抖音等发完 SetAVTransportURI 后立刻 Play,
     * 而个别 App 只发 URI,自动起播对两类都成立。
     */
    fun setAvTransportUri(uri: String, metadata: String, title: String, durationHintMs: Long) {
        Logger.i("SetAVTransportURI: $title | $uri")
        synchronized(this) {
            currentUri = uri
            currentMetadata = metadata
            currentTitle = title
            durationMs = if (durationHintMs > 0) durationHintMs else 0L
            positionMs = 0L
            state = TransportState.TRANSITIONING
        }
        notifyChanged()
        dispatchToPlayer(startUiIfAbsent = true) { it.onSetSource(uri, title.ifEmpty { null }, null) }
    }

    fun setNextAvTransportUri(uri: String, metadata: String) {
        nextUri = uri
        nextMetadata = metadata
    }

    fun play() {
        Logger.i("Play (state=$state)")
        if (currentUri.isEmpty()) return
        dispatchToPlayer(startUiIfAbsent = true) { it.onPlay() }
    }

    fun pause() {
        Logger.i("Pause")
        dispatchToPlayer(startUiIfAbsent = false) { it.onPause() }
    }

    fun stop() {
        Logger.i("Stop")
        synchronized(this) {
            state = TransportState.STOPPED
        }
        notifyChanged()
        dispatchToPlayer(startUiIfAbsent = false) { it.onStop() }
    }

    fun seek(targetMs: Long) {
        Logger.i("Seek to ${targetMs}ms")
        if (targetMs >= 0) {
            positionMs = targetMs
            dispatchToPlayer(startUiIfAbsent = false) { it.onSeekTo(targetMs) }
        }
    }

    // ================= 播放器侧回灌(主线程调用) =================

    fun onPlayerAttached(commands: PlayerCommands) {
        playerCommands = commands
    }

    fun onPlayerDetached(commands: PlayerCommands) {
        if (playerCommands === commands) {
            playerCommands = null
            // 播放页退出(用户按返回/出错)视为停止,手机端据此更新按钮状态
            updateFromPlayer(TransportState.STOPPED)
        }
    }

    fun updateFromPlayer(newState: TransportState) {
        var changed = false
        synchronized(this) {
            if (state != newState) {
                state = newState
                changed = true
            }
        }
        if (changed) notifyChanged()
    }

    /** 播放器周期(约500ms)推送,供 GetPositionInfo 轮询读取;不触发 GENA */
    fun updateProgress(posMs: Long, durMs: Long) {
        positionMs = if (posMs > 0) posMs else 0
        if (durMs > 0) durationMs = durMs
    }

    /** 自然播完:置 STOPPED 通知手机端触发"自动下一集" */
    fun onPlaybackEnded() {
        Logger.i("playback ended")
        updateFromPlayer(TransportState.STOPPED)
    }

    // ================= 内部 =================

    private fun dispatchToPlayer(startUiIfAbsent: Boolean, action: (PlayerCommands) -> Unit) {
        mainHandler.post {
            val commands = playerCommands
            if (commands != null) {
                action(commands)
            } else if (startUiIfAbsent && state != TransportState.STOPPED) {
                // 竞态守卫:SetAVTransportURI 的 mainHandler.post 排队期间,用户可能
                // 已经按 Back(走 onStop → onPlayerDetached → state=STOPPED)。此时这个
                // 延迟 Runnable 才执行,playerCommands==null 且 startUiIfAbsent==true,
                // 不加守卫就会再次 launchPlayerUi,把用户刚关掉的播放页又顶起来。
                // state==STOPPED 即"用户明确离开",跳过重启;手机端若真要重投会再发
                // SetAVTransportURI,把 state 推回 TRANSITIONING。
                launchPlayerUi()
                // PlayerActivity onCreate 后会主动从状态机读取当前 URI 起播,命令无需排队
            }
        }
    }

    private fun notifyChanged() {
        val snap = snapshot()
        for (l in listeners) {
            try {
                l.onAvtStateChanged(snap)
            } catch (e: Exception) {
                Logger.w("state listener error", e)
            }
        }
    }
}
