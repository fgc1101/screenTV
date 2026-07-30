package com.gc.castscreen.core.gena

import com.gc.castscreen.core.http.MicroHttpServer
import com.gc.castscreen.util.Logger
import android.os.SystemClock
import java.net.Socket
import java.net.URI
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * GENA 事件订阅管理。部分手机端(Cling 系)订阅失败会报错断开,SUBSCRIBE 必须正确应答。
 * 单接收端场景订阅者极少,实现保持最小:内存表 + 过期清理 + 逐订阅者 NOTIFY。
 */
class GenaSubscriptionManager(
    /** 订阅成功后需立即发送该服务的全量初始事件(SEQ=0),由外部提供报文体 */
    private val initialEventBodyProvider: (serviceKey: String) -> String
) {

    class Subscription(
        val sid: String,
        val callbacks: List<URI>,
        @Volatile var expiresAtMs: Long,
        @Volatile var seq: Long = 0
    )

    /** serviceKey("AVT"/"RCS"/"CMS") → sid → Subscription */
    private val subs = ConcurrentHashMap<String, ConcurrentHashMap<String, Subscription>>()
    private val notifyExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "gena-notify").apply { isDaemon = true }
    }

    fun handleSubscribe(serviceKey: String, req: MicroHttpServer.HttpRequest): MicroHttpServer.HttpResponse {
        cleanupExpired(serviceKey)
        val sidHeader = req.header("sid")
        val timeoutSec = parseTimeout(req.header("timeout"))

        if (!sidHeader.isNullOrBlank()) {
            // 续订
            val sub = serviceSubs(serviceKey)[sidHeader.trim()]
                ?: return MicroHttpServer.HttpResponse.error(412, "Precondition Failed")
            sub.expiresAtMs = SystemClock.elapsedRealtime() + timeoutSec * 1000L
            return MicroHttpServer.HttpResponse.okNoBody(
                mapOf("SID" to sub.sid, "TIMEOUT" to "Second-$timeoutSec")
            )
        }

        // 新订阅:CALLBACK 形如 <http://ip:port/path> 可有多个
        val callbackHeader = req.header("callback").orEmpty()
        val callbacks = CALLBACK_REGEX.findAll(callbackHeader)
            .mapNotNull { m -> runCatching { URI(m.groupValues[1]) }.getOrNull() }
            .toList()
        if (callbacks.isEmpty()) {
            return MicroHttpServer.HttpResponse.error(412, "Precondition Failed")
        }
        val sub = Subscription(
            sid = "uuid:${UUID.randomUUID()}",
            callbacks = callbacks,
            expiresAtMs = SystemClock.elapsedRealtime() + timeoutSec * 1000L
        )
        serviceSubs(serviceKey)[sub.sid] = sub
        Logger.i("GENA subscribe $serviceKey sid=${sub.sid} cb=${callbacks.first()}")

        // 规范要求订阅后尽快发初始全量事件(SEQ=0)
        notifyExecutor.execute {
            sendNotify(sub, initialEventBodyProvider(serviceKey))
        }
        return MicroHttpServer.HttpResponse.okNoBody(
            mapOf("SID" to sub.sid, "TIMEOUT" to "Second-$timeoutSec")
        )
    }

    fun handleUnsubscribe(serviceKey: String, req: MicroHttpServer.HttpRequest): MicroHttpServer.HttpResponse {
        val sid = req.header("sid")?.trim()
        if (sid.isNullOrEmpty()) return MicroHttpServer.HttpResponse.badRequest()
        serviceSubs(serviceKey).remove(sid)
        Logger.i("GENA unsubscribe $serviceKey sid=$sid")
        return MicroHttpServer.HttpResponse.okNoBody()
    }

    /** 向某服务的全部订阅者推送事件 */
    fun notifySubscribers(serviceKey: String, propertySetXml: String) {
        cleanupExpired(serviceKey)
        val map = serviceSubs(serviceKey)
        if (map.isEmpty()) return
        for (sub in map.values) {
            notifyExecutor.execute { sendNotify(sub, propertySetXml) }
        }
    }

    fun clear() {
        subs.clear()
    }

    private fun serviceSubs(serviceKey: String) =
        subs.getOrPut(serviceKey) { ConcurrentHashMap() }

    private fun cleanupExpired(serviceKey: String) {
        val now = SystemClock.elapsedRealtime()
        serviceSubs(serviceKey).values.removeAll { it.expiresAtMs < now }
    }

    private fun parseTimeout(header: String?): Int {
        // "Second-1800" / "Second-infinite"
        val v = header?.trim()?.substringAfter("Second-", "")?.toIntOrNull()
        return (v ?: DEFAULT_TIMEOUT_SEC).coerceIn(300, 86400)
    }

    /**
     * 发送 NOTIFY。HttpURLConnection 不支持自定义方法 NOTIFY,用裸 socket。
     * 依次尝试各 callback,成功一个即止。
     */
    private fun sendNotify(sub: Subscription, body: String) {
        val seq = sub.seq
        sub.seq = seq + 1
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        for (cb in sub.callbacks) {
            try {
                val port = if (cb.port > 0) cb.port else 80
                val path = if (cb.rawPath.isNullOrEmpty()) "/" else cb.rawPath
                Socket().use { socket ->
                    socket.connect(java.net.InetSocketAddress(cb.host, port), 3000)
                    socket.soTimeout = 3000
                    val head = buildString {
                        append("NOTIFY $path HTTP/1.1\r\n")
                        append("HOST: ${cb.host}:$port\r\n")
                        append("CONTENT-TYPE: text/xml; charset=\"utf-8\"\r\n")
                        append("NT: upnp:event\r\n")
                        append("NTS: upnp:propchange\r\n")
                        append("SID: ${sub.sid}\r\n")
                        append("SEQ: $seq\r\n")
                        append("CONTENT-LENGTH: ${bodyBytes.size}\r\n")
                        append("CONNECTION: close\r\n")
                        append("\r\n")
                    }
                    val out = socket.getOutputStream()
                    out.write(head.toByteArray(Charsets.ISO_8859_1))
                    out.write(bodyBytes)
                    out.flush()
                    // 读掉响应头即可,不关心内容
                    val buf = ByteArray(512)
                    runCatching { socket.getInputStream().read(buf) }
                }
                return
            } catch (e: Exception) {
                Logger.w("GENA notify to $cb failed: ${e.message}")
            }
        }
    }

    companion object {
        private const val DEFAULT_TIMEOUT_SEC = 1800
        private val CALLBACK_REGEX = Regex("<([^>]+)>")
    }
}
