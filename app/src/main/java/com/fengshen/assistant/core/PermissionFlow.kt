package com.fengshen.assistant.core

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.fengshen.assistant.app.AssistantAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** 悬浮球权限检测结果；需要用户手动授权时带回系统设置页 Intent */
data class FloatBallPermissionResult(
    val overlayGranted: Boolean,
    val accessibilityGranted: Boolean,
    val overlaySettingsIntent: Intent? = null,
    val accessibilitySettingsIntent: Intent? = null,
)

/**
 * 特殊权限检测与授权：
 * 系统存在悬浮窗/无障碍设置页时返回对应 Intent 让用户手动开启；
 * 25107 裁剪了这两个系统页，缺失时通过本机 ADB 5555（adbd root）自动写入。
 */
object PermissionFlow {
    /** API 30 车机使用 TYPE_APPLICATION_OVERLAY，缺少该权限创建悬浮窗会直接抛异常 */
    fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)

    /**
     * 无障碍服务是否在线。直接查系统安全设置里的启用列表，
     * 不依赖进程内单例，刚授权后也能立即拿到正确状态。
     */
    fun isAccessibilityEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getInt(
            context.contentResolver,
            "accessibility_enabled",
            0,
        ) == 1
        if (!enabled) return false
        val raw = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
        val expected = ComponentName(context, AssistantAccessibilityService::class.java)
        return raw.split(':').any { ComponentName.unflattenFromString(it) == expected }
    }

    fun overlaySettingsIntent(context: Context): Intent? {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        )
        return intent.takeIf { it.resolveActivity(context.packageManager) != null }
    }

    fun accessibilitySettingsIntent(context: Context): Intent? {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        return intent.takeIf { it.resolveActivity(context.packageManager) != null }
    }

    /** 启动时静默补齐悬浮球权限：只走本机 ADB 自动授予，不返回也不跳转系统设置页 */
    suspend fun grantFloatBallPermissionsSilently(context: Context): FloatBallPermissionResult =
        withContext(Dispatchers.IO) {
            val overlayGranted = canDrawOverlays(context) || grantOverlay(context)
            val accessibilityGranted = isAccessibilityEnabled(context) || grantAccessibility(context)
            FloatBallPermissionResult(
                overlayGranted = overlayGranted,
                accessibilityGranted = accessibilityGranted,
            )
        }

    /** 用户主动开启悬浮球或执行权限自检时使用：有系统设置页先跳页，无系统页走本机 ADB 自动授予 */
    suspend fun ensureFloatBallPermissions(context: Context): FloatBallPermissionResult =
        withContext(Dispatchers.IO) {
            var overlaySettings: Intent? = null
            var accessibilitySettings: Intent? = null
            val overlayGranted = canDrawOverlays(context) || run {
                val intent = overlaySettingsIntent(context)
                if (intent != null) {
                    overlaySettings = intent
                    false
                } else {
                    grantOverlay(context)
                }
            }
            val accessibilityGranted = isAccessibilityEnabled(context) || run {
                val intent = accessibilitySettingsIntent(context)
                if (intent != null) {
                    accessibilitySettings = intent
                    false
                } else {
                    grantAccessibility(context)
                }
            }
            FloatBallPermissionResult(
                overlayGranted = overlayGranted,
                accessibilityGranted = accessibilityGranted,
                overlaySettingsIntent = overlaySettings,
                accessibilitySettingsIntent = accessibilitySettings,
            )
        }

    private suspend fun grantOverlay(context: Context): Boolean {
        val packageName = context.packageName
        LocalAdb.execShell("cmd appops set $packageName SYSTEM_ALERT_WINDOW allow")
        delay(AFTER_GRANT_DELAY_MS)
        return canDrawOverlays(context)
    }

    private suspend fun grantAccessibility(context: Context): Boolean {
        val component = ComponentName(context, AssistantAccessibilityService::class.java)
            .flattenToString()
        repeat(MAX_GRANT_ATTEMPTS) {
            val current = LocalAdb.execShell("settings get secure enabled_accessibility_services")
                .getOrNull()
                ?.trim()
                ?.takeUnless { it.isEmpty() || it == "null" }
            val services = current
                ?.split(':')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
            val others = services.filterNot { it == component }
            val othersValue = others.joinToString(":")
            // 先移除本组件制造一次真实值变化，清除系统 Crashed 记录并触发重新绑定
            val putOthers = if (othersValue.isEmpty()) {
                LocalAdb.execShell("settings put secure enabled_accessibility_services ''")
            } else {
                LocalAdb.execShell("settings put secure enabled_accessibility_services '$othersValue'")
            }
            if (putOthers.isFailure) return false
            // 等待无障碍服务处理完移除事件后再重新加入，间隔过短时 Crashed 记录不会清除
            delay(REBIND_DELAY_MS)
            val updated = (others + component).joinToString(":")
            val putServices =
                LocalAdb.execShell("settings put secure enabled_accessibility_services '$updated'")
            if (putServices.isFailure) return false
            val putEnabled = LocalAdb.execShell("settings put secure accessibility_enabled 1")
            if (putEnabled.isFailure) return false
            // 启动瞬间系统可能尚未完成绑定，轮询确认服务真正在线，否则重试一次
            repeat(BIND_POLL_COUNT) {
                delay(BIND_POLL_INTERVAL_MS)
                if (isAccessibilityEnabled(context) && isAccessibilityServiceBound(component)) return true
            }
        }
        return isAccessibilityEnabled(context)
    }

    private fun isAccessibilityServiceBound(component: String): Boolean {
        val output = LocalAdb.execShell("dumpsys activity services $component").getOrNull()
            ?: return false
        return output.contains("ServiceRecord{")
    }

    private const val AFTER_GRANT_DELAY_MS = 100L
    private const val REBIND_DELAY_MS = 600L
    private const val MAX_GRANT_ATTEMPTS = 3
    private const val BIND_POLL_COUNT = 4
    private const val BIND_POLL_INTERVAL_MS = 250L
}
