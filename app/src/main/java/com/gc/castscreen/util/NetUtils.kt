package com.gc.castscreen.util

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

object NetUtils {

    data class NetInfo(val address: Inet4Address, val netInterface: NetworkInterface)

    /**
     * 选择用于对外播报的 IPv4 地址与网卡。
     * 双网卡盒子(以太网+WiFi)按 eth > wlan > 其他 的优先级,保证 LOCATION 回填的 IP 可达。
     */
    fun selectNetInfo(): NetInfo? {
        val candidates = mutableListOf<NetInfo>()
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return null
            for (nif in ifaces) {
                try {
                    if (!nif.isUp || nif.isLoopback || nif.isPointToPoint) continue
                    for (addr in nif.inetAddresses) {
                        if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                            candidates.add(NetInfo(addr, nif))
                        }
                    }
                } catch (_: Exception) {
                }
            }
        } catch (e: Exception) {
            Logger.w("enumerate interfaces failed", e)
        }
        if (candidates.isEmpty()) return null
        return candidates.sortedBy { info ->
            val name = info.netInterface.name.lowercase()
            when {
                name.startsWith("eth") -> 0
                name.startsWith("wlan") || name.startsWith("wifi") -> 1
                else -> 2
            }
        }.first()
    }

    fun ipString(addr: InetAddress): String = addr.hostAddress ?: ""
}
