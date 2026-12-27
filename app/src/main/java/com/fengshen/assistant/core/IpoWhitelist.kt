package com.fengshen.assistant.core

/**
 * 25107 IPO 低功耗关机白名单读写：persist.ipo.shutdown.process.wl 使用 "/" 分隔包名。
 * IpoManagerService 在类加载时缓存该属性，修改后需要重启车机生效。
 */
object IpoWhitelist {
    const val PROP = "persist.ipo.shutdown.process.wl"

    fun read(): List<String> = parse(LocalAdb.execShell("getprop $PROP").getOrNull().orEmpty())

    fun parse(rawValue: String): List<String> {
        val raw = rawValue.trim()
        if (raw.isEmpty() || raw == "null") return emptyList()
        return raw.split('/').map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun setWhitelisted(packageName: String, include: Boolean): Boolean {
        val current = read().toMutableList()
        if (include) {
            if (packageName !in current) current += packageName
        } else {
            current.removeAll { it == packageName }
        }
        val updated = current.joinToString("/")
        val result = LocalAdb.execShell("setprop $PROP '$updated'")
        if (result.isFailure) return false
        return read() == current
    }
}
