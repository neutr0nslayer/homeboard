package com.homeboard.android.network

import java.net.Inet4Address
import java.net.NetworkInterface

object NetworkAddressResolver {

    /**
     * Returns non-loopback IPv4 LAN addresses formatted as HTTP URLs for the given port.
     */
    fun getLanUrls(port: Int): List<String> {
        val urls = mutableListOf<String>()
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList() }
            .getOrNull()
            .orEmpty()

        for (iface in interfaces) {
            if (!iface.isUp || iface.isLoopback) continue
            val addresses = iface.inetAddresses.toList()
            for (addr in addresses) {
                if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                    val hostAddress = addr.hostAddress ?: continue
                    urls.add("http://$hostAddress:$port")
                }
            }
        }
        return urls.distinct().sorted()
    }
}
