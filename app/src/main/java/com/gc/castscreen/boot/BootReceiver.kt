package com.gc.castscreen.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.gc.castscreen.service.DlnaService
import com.gc.castscreen.util.Logger

/**
 * 开机自启:拉起 DlnaService 即可,Service 内部完成所有装配。
 * 不主动启动 MainActivity:TV 端让用户从桌面点击图标进入,避免开机抢焦点。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in BOOT_ACTIONS) return
        Logger.i("boot received: ${intent.action}, starting DlnaService")
        val svc = Intent(context, DlnaService::class.java)
        ContextCompat.startForegroundService(context, svc)
    }

    companion object {
        private val BOOT_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON"
        )
    }
}
