package com.fengshen.assistant.core

import java.net.Inet4Address
import java.net.NetworkInterface

/** 本机局域网 IPv4 地址选择：热点 ap0 优先，其次 wlan、eth。 */
object LanNetwork {
    fun primaryIpv4(): String {
        val candidates = mutableListOf<Pair<String, String>>()
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return ""
        while (interfaces.hasMoreElements()) {
            val networkInterface = interfaces.nextElement()
            if (!networkInterface.isUp || networkInterface.isLoopback) continue
            val addresses = networkInterface.inetAddresses
            while (addresses.hasMoreElements()) {
                val address = addresses.nextElement()
                if (address is Inet4Address && !address.isLoopbackAddress) {
                    val host = address.hostAddress ?: continue
                    candidates += networkInterface.name.orEmpty() to host
                }
            }
        }
        return candidates
            .sortedWith(compareBy<Pair<String, String>> { interfacePriority(it.first) }.thenBy { it.second })
            .firstOrNull()
            ?.second
            .orEmpty()
    }

    private fun interfacePriority(name: String): Int = when {
        name.startsWith("ap") -> 0
        name.startsWith("wlan") -> 1
        name.startsWith("eth") -> 2
        else -> 3
    }
}
