package com.gc.castscreen.core.ssdp

import com.gc.castscreen.core.UpnpConst
import com.gc.castscreen.util.Logger
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketAddress
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * SSDP 发现协议:监听 239.255.255.250:1900,应答 M-SEARCH;周期发送 alive 通告。
 * 爱奇艺等 App 对应答及时性敏感,收到 M-SEARCH 立即回复(不做 MX 随机延迟)。
 */
class SsdpServer(
    private val uuid: String,
    private val localIp: String,
    private val httpPort: Int,
    private val netInterface: NetworkInterface
) {
    private val ssdpAddr: InetAddress = InetAddress.getByName(SSDP_IP)
    private val ssdpGroup: SocketAddress = InetSocketAddress(ssdpAddr, SSDP_PORT)

    @Volatile
    private var running = false
    private var multicastSocket: MulticastSocket? = null
    private var unicastSocket: DatagramSocket? = null
    private var receiveThread: Thread? = null
    private var scheduler: ScheduledExecutorService? = null

    private val location = "http://$localIp:$httpPort${UpnpConst.PATH_DESCRIPTION}"

    /** 本设备可播报的所有 NT/ST 与对应 USN */
    private val ntUsnPairs: List<Pair<String, String>> = listOf(
        UpnpConst.ST_ROOT to "uuid:$uuid::${UpnpConst.ST_ROOT}",
        "uuid:$uuid" to "uuid:$uuid",
        UpnpConst.DEVICE_TYPE to "uuid:$uuid::${UpnpConst.DEVICE_TYPE}",
        UpnpConst.SERVICE_AVT to "uuid:$uuid::${UpnpConst.SERVICE_AVT}",
        UpnpConst.SERVICE_RCS to "uuid:$uuid::${UpnpConst.SERVICE_RCS}",
        UpnpConst.SERVICE_CMS to "uuid:$uuid::${UpnpConst.SERVICE_CMS}"
    )

    @Synchronized
    fun start() {
        if (running) return
        running = true
        try {
            multicastSocket = MulticastSocket(SSDP_PORT).apply {
                reuseAddress = true
                try {
                    networkInterface = netInterface
                } catch (e: Exception) {
                    Logger.w("set multicast interface failed", e)
                }
                joinGroup(ssdpGroup, netInterface)
            }
            // 单播应答与主动通告用独立套接字,避免与组播接收互相干扰
            unicastSocket = DatagramSocket()

            receiveThread = Thread({ receiveLoop() }, "ssdp-recv").apply {
                isDaemon = true
                start()
            }
            scheduler = Executors.newSingleThreadScheduledExecutor { r ->
                Thread(r, "ssdp-alive").apply { isDaemon = true }
            }.also {
                // 立即通告一轮,之后周期兜底(待机唤醒后组播组可能已失效,周期通告能让设备重新出现)
                it.scheduleWithFixedDelay({ notifyAlive() }, 0, ALIVE_INTERVAL_SEC, TimeUnit.SECONDS)
            }
            Logger.i("SSDP started on $localIp (iface=${netInterface.name}), location=$location")
        } catch (e: Exception) {
            Logger.e("SSDP start failed", e)
            stop()
        }
    }

    @Synchronized
    fun stop() {
        if (!running && multicastSocket == null) return
        running = false
        try {
            notifyByeBye()
        } catch (_: Exception) {
        }
        scheduler?.shutdownNow()
        scheduler = null
        try {
            multicastSocket?.leaveGroup(ssdpGroup, netInterface)
        } catch (_: Exception) {
        }
        multicastSocket?.close()
        multicastSocket = null
        unicastSocket?.close()
        unicastSocket = null
        receiveThread = null
        Logger.i("SSDP stopped")
    }

    private fun receiveLoop() {
        val buf = ByteArray(2048)
        val socket = multicastSocket ?: return
        while (running) {
            try {
                val packet = DatagramPacket(buf, buf.size)
                socket.receive(packet)
                val msg = String(packet.data, 0, packet.length, Charsets.UTF_8)
                if (msg.startsWith("M-SEARCH", ignoreCase = true)) {
                    handleSearch(msg, packet.address, packet.port)
                }
            } catch (e: IOException) {
                if (running) Logger.w("ssdp receive error: ${e.message}")
            } catch (e: Exception) {
                Logger.w("ssdp handle error", e)
            }
        }
    }

    private fun handleSearch(msg: String, fromAddr: InetAddress, fromPort: Int) {
        val headers = parseHeaders(msg)
        if (!headers["man"].orEmpty().contains("ssdp:discover")) return
        val st = headers["st"]?.trim() ?: return

        val matched: List<Pair<String, String>> = when {
            st.equals("ssdp:all", ignoreCase = true) -> ntUsnPairs
            else -> ntUsnPairs.filter { it.first.equals(st, ignoreCase = true) }
        }
        if (matched.isEmpty()) return

        Logger.d("M-SEARCH st=$st from=${fromAddr.hostAddress}:$fromPort")
        for ((nt, usn) in matched) {
            val response = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("CACHE-CONTROL: max-age=${UpnpConst.MAX_AGE}\r\n")
                append("DATE: ${httpDate()}\r\n")
                append("EXT:\r\n")
                append("LOCATION: $location\r\n")
                append("SERVER: ${UpnpConst.SERVER_HEADER}\r\n")
                append("ST: $nt\r\n")
                append("USN: $usn\r\n")
                append("BOOTID.UPNP.ORG: 1\r\n")
                append("\r\n")
            }
            sendUnicast(response, fromAddr, fromPort)
        }
    }

    private fun sendUnicast(data: String, addr: InetAddress, port: Int) {
        try {
            val bytes = data.toByteArray(Charsets.UTF_8)
            unicastSocket?.send(DatagramPacket(bytes, bytes.size, addr, port))
        } catch (e: Exception) {
            Logger.w("ssdp unicast send failed: ${e.message}")
        }
    }

    /** 主动 alive 通告,发两遍降低 UDP 丢包影响 */
    fun notifyAlive() {
        repeat(2) { round ->
            for ((nt, usn) in ntUsnPairs) {
                val msg = buildString {
                    append("NOTIFY * HTTP/1.1\r\n")
                    append("HOST: $SSDP_IP:$SSDP_PORT\r\n")
                    append("CACHE-CONTROL: max-age=${UpnpConst.MAX_AGE}\r\n")
                    append("LOCATION: $location\r\n")
                    append("NT: $nt\r\n")
                    append("NTS: ssdp:alive\r\n")
                    append("SERVER: ${UpnpConst.SERVER_HEADER}\r\n")
                    append("USN: $usn\r\n")
                    append("BOOTID.UPNP.ORG: 1\r\n")
                    append("\r\n")
                }
                sendMulticast(msg)
            }
            if (round == 0) Thread.sleep(150)
        }
    }

    private fun notifyByeBye() {
        for ((nt, usn) in ntUsnPairs) {
            val msg = buildString {
                append("NOTIFY * HTTP/1.1\r\n")
                append("HOST: $SSDP_IP:$SSDP_PORT\r\n")
                append("NT: $nt\r\n")
                append("NTS: ssdp:byebye\r\n")
                append("USN: $usn\r\n")
                append("\r\n")
            }
            sendMulticast(msg)
        }
    }

    private fun sendMulticast(data: String) {
        try {
            val bytes = data.toByteArray(Charsets.UTF_8)
            unicastSocket?.send(DatagramPacket(bytes, bytes.size, ssdpAddr, SSDP_PORT))
        } catch (e: Exception) {
            Logger.w("ssdp multicast send failed: ${e.message}")
        }
    }

    private fun parseHeaders(msg: String): Map<String, String> {
        val map = HashMap<String, String>()
        for (line in msg.split("\r\n").drop(1)) {
            val idx = line.indexOf(':')
            if (idx > 0) {
                map[line.substring(0, idx).trim().lowercase(Locale.US)] = line.substring(idx + 1).trim()
            }
        }
        return map
    }

    private fun httpDate(): String {
        val fmt = java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
        fmt.timeZone = java.util.TimeZone.getTimeZone("GMT")
        return fmt.format(java.util.Date())
    }

    companion object {
        private const val SSDP_IP = "239.255.255.250"
        private const val SSDP_PORT = 1900
        private const val ALIVE_INTERVAL_SEC = 40L
    }
}
