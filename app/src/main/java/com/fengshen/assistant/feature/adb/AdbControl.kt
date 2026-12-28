package com.fengshen.assistant.feature.adb

import com.fengshen.assistant.core.LocalAdb
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * ADB 开关控制。必须通过独立 root 通道执行，避免关闭 adbd 后连本机 5555 控制通道一起丢失。
 * 未检测到应用可用的 su 时调用方不会允许切换。
 */
object AdbControl {
    const val TCP_PORT = LocalAdb.PORT

    fun isRootAvailable(): Boolean =
        execRoot("id").getOrNull()?.contains("uid=0(") == true

    /** 兼容原有只读状态采集，独立 root 通道可用时也能在 adbd 关闭后读取属性 */
    fun readRootProp(name: String): Result<String> = execRoot("getprop $name")

    fun setAdbEnabled(enabled: Boolean): Result<Unit> = runCatching {
        if (enabled) {
            execRootChecked("settings put global adb_enabled 1")
            verifyGlobalSetting("adb_enabled", "1")
            if (!waitUntil(ADBD_WAIT_MS) { adbdRunning() }) {
                execRootChecked("setprop ctl.start adbd")
                check(waitUntil(ADBD_WAIT_MS) { adbdRunning() }) { "adbd did not start" }
            }
        } else {
            // 关闭总开关时同步关闭无线端口，保证页面上两个开关状态一致
            execRootChecked("setprop persist.adb.tcp.port ''")
            execRootChecked("setprop service.adb.tcp.port ''")
            execRootChecked("sync")
            execRootChecked("settings put global adb_enabled 0")
            execRootChecked("setprop ctl.stop adbd")
            verifyGlobalSetting("adb_enabled", "0")
            check(propValue("persist.adb.tcp.port").isEmpty()) { "persist port clear failed" }
            check(propValue("service.adb.tcp.port").isEmpty()) { "service port clear failed" }
            check(waitUntil(ADBD_WAIT_MS) { !adbdRunning() }) { "adbd did not stop" }
        }
    }

    fun setWirelessEnabled(enabled: Boolean): Result<Unit> = runCatching {
        if (enabled) {
            execRootChecked("settings put global adb_enabled 1")
            execRootChecked("setprop persist.adb.tcp.port $TCP_PORT")
            execRootChecked("setprop service.adb.tcp.port ''")
            execRootChecked("sync")
            execRootChecked("setprop ctl.restart adbd")
            verifyGlobalSetting("adb_enabled", "1")
            check(propValue("persist.adb.tcp.port") == TCP_PORT.toString()) { "persist port set failed" }
            check(waitUntil(ADBD_WAIT_MS) { adbdRunning() }) { "adbd did not start" }
            var connected = false
            for (attempt in 0 until LOCAL_ADB_CONNECT_RETRIES) {
                if (LocalAdb.probe().state == LocalAdb.State.OK) {
                    connected = true
                    break
                }
                Thread.sleep(LOCAL_ADB_RETRY_DELAY_MS)
            }
            check(connected) { "local adb reconnect failed" }
        } else {
            execRootChecked("setprop persist.adb.tcp.port ''")
            execRootChecked("setprop service.adb.tcp.port ''")
            execRootChecked("sync")
            execRootChecked("setprop ctl.restart adbd")
            check(propValue("persist.adb.tcp.port").isEmpty()) { "persist port clear failed" }
            check(propValue("service.adb.tcp.port").isEmpty()) { "service port clear failed" }
            check(waitUntil(ADBD_WAIT_MS) { adbdRunning() }) { "adbd did not restart" }
        }
    }

    private fun verifyGlobalSetting(key: String, expected: String) {
        val actual = execRootChecked("settings get global $key").trim()
        check(actual == expected) { "setting $key verify failed: $actual" }
    }

    private fun propValue(name: String): String =
        execRootChecked("getprop $name").trim().takeUnless { it == "null" }.orEmpty()

    private fun adbdRunning(): Boolean =
        propValue("init.svc.adbd") == "running"

    private fun execRootChecked(command: String): String =
        execRoot(command).getOrThrow()

    private fun waitUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(POLL_INTERVAL_MS)
        }
        return condition()
    }

    /**
     * 用交互式 su shell 执行单条命令并读取退出码，兼容只支持交互 shell 的 AOSP su。
     * su 被 SELinux 拒绝或不存在时返回 failure，不会影响当前进程。
     */
    private fun execRoot(command: String): Result<String> = runCatching {
        val process = ProcessBuilder("su")
            .redirectErrorStream(true)
            .start()
        try {
            process.outputStream.bufferedWriter(StandardCharsets.UTF_8).use { writer ->
                writer.write(command)
                writer.write("\n")
                writer.write("echo __FS_EXIT_\$?\n")
                writer.write("exit\n")
                writer.flush()
            }
            if (!process.waitFor(ROOT_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly()
                throw IllegalStateException("root shell timeout")
            }
            val output = process.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }.trim()
            val marker = output.lastIndexOf(EXIT_MARKER)
            if (marker < 0) {
                throw IllegalStateException(output.ifBlank { "root shell unavailable" })
            }
            val exitCode = output.substring(marker + EXIT_MARKER.length)
                .lineSequence()
                .firstOrNull()
                ?.trim()
                ?.toIntOrNull()
                ?: -1
            val result = output.substring(0, marker).trim()
            if (exitCode != 0) {
                throw IllegalStateException(result.ifBlank { "root exit $exitCode" })
            }
            result
        } finally {
            process.destroy()
        }
    }

    private const val EXIT_MARKER = "__FS_EXIT_"
    private const val ROOT_TIMEOUT_MS = 2500L
    private const val ADBD_WAIT_MS = 3000L
    private const val POLL_INTERVAL_MS = 150L
    private const val LOCAL_ADB_CONNECT_RETRIES = 10
    private const val LOCAL_ADB_RETRY_DELAY_MS = 300L
}
