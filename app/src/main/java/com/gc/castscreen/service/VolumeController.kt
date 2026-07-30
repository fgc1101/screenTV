package com.gc.castscreen.service

import android.content.Context
import android.media.AudioManager

/**
 * 音量映射:UPnP 音量范围 0~100 ←→ STREAM_MUSIC 0~max。
 * API 21 无法查询系统静音态,用"音量为0"语义实现 Mute(记住静音前音量以便恢复)。
 */
class VolumeController(context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)

    @Volatile
    private var volumeBeforeMute = -1

    /** 音量/静音变化回调(驱动 GENA RenderingControl 事件) */
    @Volatile
    var onVolumeChanged: ((volume: Int, mute: Boolean) -> Unit)? = null

    fun getVolume(): Int {
        val v = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        return (v * 100 + maxVolume / 2) / maxVolume
    }

    fun setVolume(percent: Int) {
        val p = percent.coerceIn(0, 100)
        val v = (p * maxVolume + 50) / 100
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
        if (p > 0) volumeBeforeMute = -1
        notifyChanged()
    }

    fun getMute(): Boolean = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0

    fun setMute(mute: Boolean) {
        if (mute) {
            if (!getMute()) {
                volumeBeforeMute = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
            }
        } else {
            if (getMute()) {
                val restore = if (volumeBeforeMute > 0) volumeBeforeMute else maxVolume / 2
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, restore, 0)
                volumeBeforeMute = -1
            }
        }
        notifyChanged()
    }

    private fun notifyChanged() {
        onVolumeChanged?.invoke(getVolume(), getMute())
    }
}
