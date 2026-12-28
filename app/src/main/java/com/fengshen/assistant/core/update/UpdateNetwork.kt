package com.fengshen.assistant.core.update

import java.net.HttpURLConnection
import java.net.URL

/** 更新请求的代理前缀拼接与连接创建，代理列表统一由 UpdateConfig 维护 */
object UpdateNetwork {
    fun candidateUrls(originalUrl: String): List<String> {
        val candidates = LinkedHashSet<String>()
        for (prefix in UpdateConfig.proxyPrefixes) {
            candidates += if (prefix.isEmpty()) originalUrl else prefix + originalUrl
        }
        return candidates.toList()
    }

    fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = UpdateConfig.CONNECT_TIMEOUT_MS
            readTimeout = UpdateConfig.READ_TIMEOUT_MS
            instanceFollowRedirects = true
            useCaches = false
            setRequestProperty("User-Agent", "FengshenAssistant-Update")
        }
}
