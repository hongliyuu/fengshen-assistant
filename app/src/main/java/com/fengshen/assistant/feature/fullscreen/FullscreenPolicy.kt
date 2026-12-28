package com.fengshen.assistant.feature.fullscreen

import com.fengshen.assistant.core.LocalAdb

enum class FullscreenMode { BOTH, BOTTOM_ONLY, FULL }

/**
 * 通过 Settings.Global.policy_control 按包名控制个人应用系统栏显示。
 * 只增删用户操作的个人应用裸包名，系统应用、通配符、带 Activity 的策略和未知键原样保留。
 */
object FullscreenPolicy {
    private const val READ_COMMAND = "settings get global policy_control"
    private const val KEY_FULL = "immersive.full"
    private const val KEY_STATUS = "immersive.status"

    private sealed interface Segment {
        data class Raw(val text: String) : Segment
        data class Managed(val key: String, val tokens: MutableList<String>) : Segment
    }

    fun parse(raw: String, managedPackages: Set<String>): Map<String, FullscreenMode> {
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
                if (target.isEmpty() || target == "*" || target.contains('/')) return@forEach
                if (target in managedPackages) perApp[target] = mode
            }
        }
        return perApp
    }

    /** 只更新 updates 中指定的个人包名，其余策略段按原顺序和原内容保留 */
    fun update(raw: String, updates: Map<String, FullscreenMode>): String {
        if (updates.isEmpty()) return raw
        val segments = parseSegments(raw)
        val packages = updates.keys
        segments.forEach { segment ->
            if (segment is Segment.Managed) {
                segment.tokens.removeAll { it in packages }
            }
        }
        updates.forEach { (packageName, mode) ->
            val targetKey = when (mode) {
                FullscreenMode.BOTH -> null
                FullscreenMode.BOTTOM_ONLY -> KEY_STATUS
                FullscreenMode.FULL -> KEY_FULL
            }
            if (targetKey == null) return@forEach
            val existing = segments.firstOrNull { it is Segment.Managed && it.key == targetKey } as? Segment.Managed
            if (existing != null) {
                if (packageName !in existing.tokens) existing.tokens.add(packageName)
            } else {
                segments.add(Segment.Managed(targetKey, mutableListOf(packageName)))
            }
        }
        return segments.mapNotNull { segment ->
            when (segment) {
                is Segment.Raw -> segment.text
                is Segment.Managed -> if (segment.tokens.isEmpty()) {
                    null
                } else {
                    "${segment.key}=${segment.tokens.joinToString(",")}"
                }
            }
        }.joinToString(":")
    }

    private fun parseSegments(raw: String): MutableList<Segment> {
        val text = raw.trim()
        if (text.isEmpty() || text == "null") return mutableListOf()
        return text.split(':').mapNotNull { entry ->
            if (entry.isEmpty()) return@mapNotNull null
            val parts = entry.split('=', limit = 2)
            val key = parts.getOrNull(0)?.trim()
            if (parts.size != 2 || (key != KEY_FULL && key != KEY_STATUS)) {
                Segment.Raw(entry)
            } else {
                Segment.Managed(
                    key = key!!,
                    tokens = parts[1].split(',')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .toMutableList(),
                )
            }
        }.toMutableList()
    }

    fun read(): Result<String> = LocalAdb.execShell(READ_COMMAND)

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
