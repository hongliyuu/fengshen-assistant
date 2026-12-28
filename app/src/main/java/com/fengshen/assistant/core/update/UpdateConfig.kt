package com.fengshen.assistant.core.update

/**
 * 应用更新配置：清单与安装包统一存放在独立发布仓库的 Release 固定资产中，
 * 下载与清单请求优先走 gh-proxy 前缀，失败后按列表顺序回退，最后直连 GitHub。
 */
object UpdateConfig {
    private const val OWNER = "hongliyuu"
    private const val REPO = "fengshen-assistant-releases"
    const val MANIFEST_URL = "https://github.com/$OWNER/$REPO/releases/latest/download/update.json"

    val proxyPrefixes: List<String> = listOf(
        "https://gh-proxy.com/",
        "https://gh-proxy.org/",
        "",
    )

    const val CONNECT_TIMEOUT_MS = 8_000
    const val READ_TIMEOUT_MS = 15_000
    const val AUTO_CHECK_INTERVAL_MS = 24 * 60 * 60 * 1000L
}
