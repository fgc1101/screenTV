package com.gc.castscreen.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.gc.castscreen.CastApp
import com.gc.castscreen.R
import com.gc.castscreen.core.gena.GenaSubscriptionManager
import com.gc.castscreen.core.gena.LastChangeNotifier
import com.gc.castscreen.core.http.DmrHttpServer
import com.gc.castscreen.core.soap.AvTransportHandler
import com.gc.castscreen.core.soap.ConnectionManagerHandler
import com.gc.castscreen.core.soap.RenderingControlHandler
import com.gc.castscreen.core.ssdp.SsdpServer
import com.gc.castscreen.player.PlayerActivity
import com.gc.castscreen.util.Logger
import com.gc.castscreen.util.NetUtils

/**
 * DMR 前台服务。把 SSDP/HTTP/SOAP/GENA/状态机/音量装配在一起。
 *
 * foregroundServiceType=specialUse:待机态不真在播放媒体,只是保活 SSDP/HTTP socket,
 * 符合 Manifest 中声明的子类型描述。
 */
class DlnaService : Service() {

    inner class LocalBinder : Binder() {
        fun service(): DlnaService = this@DlnaService
    }

    val stateMachine: RendererStateMachine = RendererStateMachine(
        launchPlayerUi = {
            val intent = Intent(this@DlnaService, PlayerActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        }
    )

    // 字段初始化器在 Service 构造期执行,此时 attachBaseContext 尚未调用,
    // mBase 为 null,任何 Context 调用(如 getSystemService)都会 NPE。
    // 凡是要 Context 的组件,统一 lateinit,挪到 onCreate() 里实例化。
    lateinit var volume: VolumeController
        private set

    private val gena: GenaSubscriptionManager = GenaSubscriptionManager(
        initialEventBodyProvider = { key ->
            when (key) {
                LastChangeNotifier.KEY_AVT -> LastChangeNotifier.avtEventBody(stateMachine.snapshot())
                LastChangeNotifier.KEY_RCS -> LastChangeNotifier.rcsEventBody(volume.getVolume(), volume.getMute())
                LastChangeNotifier.KEY_CMS -> LastChangeNotifier.cmsEventBody()
                else -> ""
            }
        }
    )

    private val avtHandler = AvTransportHandler(stateMachine)
    private lateinit var rcsHandler: RenderingControlHandler
    private val cmsHandler = ConnectionManagerHandler()

    private lateinit var httpServer: DmrHttpServer

    private var ssdp: SsdpServer? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    @Volatile
    private var started = false

    override fun onCreate() {
        super.onCreate()
        // attachBaseContext 已在 onCreate 之前由框架调用,this 现在是有效 Context
        volume = VolumeController(this)
        rcsHandler = RenderingControlHandler(volume)
        httpServer = DmrHttpServer(
            context = this,
            uuid = CastApp.instance.deviceUuid,
            friendlyName = CastApp.instance.deviceName,
            avtHandler = avtHandler,
            rcsHandler = rcsHandler,
            cmsHandler = cmsHandler,
            gena = gena
        )
        ensureChannel()
        startForegroundCompat()
        wireEvents()
        startStack()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Service 已在 onCreate 启动;重新拉起时无需重复
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = LocalBinder()

    override fun onDestroy() {
        try { ssdp?.stop() } catch (e: Exception) { Logger.w("ssdp stop", e) }
        ssdp = null
        try { httpServer.stop() } catch (e: Exception) { Logger.w("http stop", e) }
        try { gena.clear() } catch (e: Exception) { Logger.w("gena clear", e) }
        try { multicastLock?.release() } catch (_: Exception) {}
        multicastLock = null
        try { wifiLock?.release() } catch (_: Exception) {}
        wifiLock = null
        started = false
        super.onDestroy()
    }

    private fun wireEvents() {
        // AVT 状态变化 → GENA NOTIFY
        stateMachine.addListener { snap ->
            try {
                gena.notifySubscribers(LastChangeNotifier.KEY_AVT, LastChangeNotifier.avtEventBody(snap))
            } catch (e: Exception) {
                Logger.w("avt gena notify failed", e)
            }
        }
        // 音量/静音变化 → GENA NOTIFY
        volume.onVolumeChanged = { v, mute ->
            try {
                gena.notifySubscribers(LastChangeNotifier.KEY_RCS, LastChangeNotifier.rcsEventBody(v, mute))
            } catch (e: Exception) {
                Logger.w("rcs gena notify failed", e)
            }
        }
    }

    private fun startStack() {
        if (started) return
        started = true

        acquireLocks()

        val netInfo = NetUtils.selectNetInfo()
        if (netInfo == null) {
            Logger.e("no network available; SSDP/HTTP will start but unreachable until network comes up")
            // HTTP 仍然可以起(等网卡就绪后由下次重启恢复)
            try { httpServer.start() } catch (e: Exception) { Logger.e("http start failed", e) }
            return
        }
        val ip = com.gc.castscreen.util.NetUtils.ipString(netInfo.address)

        try { httpServer.start() } catch (e: Exception) { Logger.e("http start failed", e) }
        ssdp = SsdpServer(
            uuid = CastApp.instance.deviceUuid,
            localIp = ip,
            httpPort = httpServer.port,
            netInterface = netInfo.netInterface
        ).also { it.start() }

        Logger.i("DlnaService stack started: ip=$ip port=${httpServer.port}")
    }

    private fun acquireLocks() {
        val wifi = getSystemService(Context.WIFI_SERVICE) as WifiManager
        multicastLock = wifi.createMulticastLock(MULTICAST_LOCK_TAG).apply {
            setReferenceCounted(false)
            try { acquire() } catch (e: Exception) { Logger.w("multicast lock acquire", e) }
        }
        wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, WIFI_LOCK_TAG).apply {
            setReferenceCounted(false)
            try { acquire() } catch (e: Exception) { Logger.w("wifi lock acquire", e) }
        }
    }

    private fun ensureChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
                description = getString(R.string.notif_running)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun startForegroundCompat() {
        val notif: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notif_channel_name))
            .setContentText(getString(R.string.notif_running))
            .setSmallIcon(R.drawable.ic_launcher)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    companion object {
        private const val CHANNEL_ID = "castservice"
        private const val NOTIF_ID = 1
        private const val MULTICAST_LOCK_TAG = "castscreen-ssdp"
        private const val WIFI_LOCK_TAG = "castscreen-wifi"
    }
}
