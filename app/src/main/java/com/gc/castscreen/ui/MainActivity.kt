package com.gc.castscreen.ui

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.view.View
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.gc.castscreen.CastApp
import com.gc.castscreen.R
import com.gc.castscreen.service.DlnaService
import com.gc.castscreen.service.RendererStateMachine
import com.gc.castscreen.util.NetUtils

/**
 * 待机页。绑定 DlnaService,显示设备名/IP/状态;状态变化时刷新提示文案。
 * 投屏到达时:文案切换为"正在投屏: 标题",但 Activity 不切换(播放由 PlayerActivity 处理)。
 */
class MainActivity : Activity() {

    private lateinit var tvWaiting: TextView
    private lateinit var tvDeviceName: TextView
    private lateinit var tvIp: TextView
    private lateinit var dotStatus: View

    private var service: DlnaService? = null

    private val stateListener = RendererStateMachine.StateListener { snap ->
        runOnUiThread { renderState(snap) }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val s = (binder as? DlnaService.LocalBinder)?.service() ?: return
            service = s
            s.stateMachine.addListener(stateListener)
            renderState(s.stateMachine.snapshot())
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvWaiting = findViewById(R.id.tvWaiting)
        tvDeviceName = findViewById(R.id.tvDeviceName)
        tvIp = findViewById(R.id.tvIp)
        dotStatus = findViewById(R.id.dotStatus)

        tvDeviceName.text = CastApp.instance.deviceName
        tvIp.text = formatIp()

        val intent = Intent(this, DlnaService::class.java)
        ContextCompat.startForegroundService(this, intent)
        bindService(intent, connection, Context.BIND_AUTO_CREATE)
    }

    override fun onDestroy() {
        service?.stateMachine?.removeListener(stateListener)
        try { unbindService(connection) } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun renderState(snap: RendererStateMachine.Snapshot) {
        val hasMedia = snap.uri.isNotEmpty()
        if (!hasMedia || snap.state == RendererStateMachine.TransportState.STOPPED) {
            tvWaiting.text = getString(R.string.waiting_cast)
            dotStatus.setBackgroundResource(R.drawable.dot_online)
        } else {
            val title = snap.title.ifEmpty { getString(R.string.casting_from) }
            tvWaiting.text = "${getString(R.string.casting_from)}: $title"
            dotStatus.setBackgroundResource(R.drawable.dot_online)
        }
    }

    private fun formatIp(): String {
        val info = NetUtils.selectNetInfo() ?: return "网络未就绪"
        val ip = NetUtils.ipString(info.address)
        return "IP: $ip"
    }
}
