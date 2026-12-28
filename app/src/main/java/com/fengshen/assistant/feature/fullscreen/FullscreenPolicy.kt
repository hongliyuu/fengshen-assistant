package com.fengshen.assistant.feature.fullscreen

import com.fengshen.assistant.core.LocalAdb

enum class FullscreenMode { BOTH, BOTTOM_ONLY, FULL }

/**
 * 通过 Settings.Global.policy_control 按包名控制应用系统栏显示。
 * 不写入 * 全局策略，未设置的应用保持上下栏都显示。
 */
object FullscreenPolicy {
    private const val READ_COMMAND = "settings get global policy_control"
    private const val KEY_FULL = "immersive.full"
    private const val KEY_STATUS = "immersive.status"
    private const val LEGACY_INSETS_PROPERTY = "persist.debug.new_insets"
    private const val LEGACY_INSETS_VALUE = "0"

    fun parse(raw: String): Map<String, FullscreenMode> {
        val text = raw.trim()
        if (text.isEmpty() || text == "null") return emptyMap()
        val perApp = linkedMapOf<String, FullscreenMode>()
        text.split(':').forEach { entry ->
            val parts = entry.split('=', limit = 2)
            if (parts.size != 2) return@forEach
            val mode = when (parts[0].trim()) {
                KEY_FULL -> FullscreenMode.FULL
                KEY_STATUS -> FullscreenMode.BOTTOM_ONLY
                else -> return@forEach
            }
            parts[1].split(',').forEach { rawTarget ->
                val target = rawTarget.trim()
                if (target.isEmpty() || target == "*") return@forEach
                val pkg = target.substringBefore('/')
                if (pkg.isNotEmpty()) perApp[pkg] = mode
            }
        }
        return perApp
    }

    fun build(perAppModes: Map<String, FullscreenMode>): String {
        val sorted = perAppModes.toSortedMap()
        val fullPackages = sorted.filterValues { it == FullscreenMode.FULL }.keys
        val bottomPackages = sorted.filterValues { it == FullscreenMode.BOTTOM_ONLY }.keys
        val entries = buildList {
            if (fullPackages.isNotEmpty()) add("$KEY_FULL=${fullPackages.joinToString(",")}")
            if (bottomPackages.isNotEmpty()) add("$KEY_STATUS=${bottomPackages.joinToString(",")}")
        }
        return entries.joinToString(":")
    }

    fun read(): Result<String> = LocalAdb.execShell(READ_COMMAND)

    /**
     * Android 11 默认新版 Insets 模式下系统栏由焦点窗口控制，policy_control 无法隐藏系统栏；
     * 只有切到旧版模式并重启后策略才生效。
     */
    fun isLegacyInsetsMode(): Boolean =
        LocalAdb.execShell("getprop $LEGACY_INSETS_PROPERTY")
            .getOrNull()?.trim() == LEGACY_INSETS_VALUE

    /** 返回 true 表示本次刚切换到旧版模式，需要重启车机后生效 */
    fun ensureLegacyInsetsMode(): Result<Boolean> {
        if (isLegacyInsetsMode()) return Result.success(false)
        val write = LocalAdb.execShell("setprop $LEGACY_INSETS_PROPERTY $LEGACY_INSETS_VALUE")
        if (write.isFailure) return Result.failure(write.exceptionOrNull() ?: IllegalStateException())
        val verify = LocalAdb.execShell("getprop $LEGACY_INSETS_PROPERTY")
        val actual = verify.getOrNull()?.trim().orEmpty()
        return if (verify.isSuccess && actual == LEGACY_INSETS_VALUE) {
            Result.success(true)
        } else {
            Result.failure(IllegalStateException("legacy insets property verify failed: $actual"))
        }
    }

    fun apply(policy: String): Result<Unit> {
        val command = if (policy.isEmpty()) {
            "settings delete global policy_control"
        } else {
            "settings put global policy_control '${policy.replace("'", "'\\''")}'"
        }
        val write = LocalAdb.execShell(command)
        if (write.isFailure) return Result.failure(write.exceptionOrNull() ?: IllegalStateException())
        val verify = LocalAdb.execShell(READ_COMMAND)
        val actualRaw = verify.getOrNull()?.trim().orEmpty()
        val actual = if (actualRaw == "null") "" else actualRaw
        return if (verify.isSuccess && actual == policy) {
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException("policy_control verify failed: $actualRaw"))
        }
    }
}
