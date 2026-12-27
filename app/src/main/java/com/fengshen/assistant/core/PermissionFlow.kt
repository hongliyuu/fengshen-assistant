package com.fengshen.assistant.core

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import com.fengshen.assistant.app.AssistantAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** 悬浮球权限检测结果 */
data class FloatBallPermissionResult(
    val overlayGranted: Boolean,
    val accessibilityGranted: Boolean,
)

/**
 * 特殊权限检测与自授权：
 * 25107 没有悬浮窗/无障碍系统设置页，普通应用也无法直接改这两项权限，
 * 因此缺失时通过本机 ADB 5555 通道（adbd root）执行 appops 和 secure settings 写入。
 */
object PermissionFlow {
    /** API 30 车机使用 TYPE_APPLICATION_OVERLAY，缺少该权限创建悬浮窗会直接抛异常 */
    fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)

    /**
     * 无障碍服务是否在线。直接查系统安全设置里的启用列表，
     * 不依赖进程内单例，刚授权后也能立即拿到正确状态。
     */
    fun isAccessibilityEnabled(context: Context): Boolean {
        val raw = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
        val expected = ComponentName(context, AssistantAccessibilityService::class.java)
        return raw.split(':').any { ComponentName.unflattenFromString(it) == expected }
    }

    /** 确保悬浮球需要的两项权限，已经开启则直接复用，缺失时尝试本机 ADB 自动授予 */
    suspend fun ensureFloatBallPermissions(context: Context): FloatBallPermissionResult =
        withContext(Dispatchers.IO) {
            val overlayGranted = canDrawOverlays(context) || grantOverlay(context)
            val accessibilityGranted = isAccessibilityEnabled(context) || grantAccessibility(context)
            FloatBallPermissionResult(overlayGranted, accessibilityGranted)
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
        val current = LocalAdb.execShell("settings get secure enabled_accessibility_services")
            .getOrNull()
            ?.trim()
            ?.takeUnless { it.isEmpty() || it == "null" }
        val services = current
            ?.split(':')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        val updated = if (component in services) {
            services.joinToString(":")
        } else {
            (services + component).joinToString(":")
        }
        val putServices = LocalAdb.execShell("settings put secure enabled_accessibility_services $updated")
        if (putServices.isFailure) return false
        val putEnabled = LocalAdb.execShell("settings put secure accessibility_enabled 1")
        if (putEnabled.isFailure) return false
        delay(AFTER_GRANT_DELAY_MS)
        return isAccessibilityEnabled(context)
    }

    private const val AFTER_GRANT_DELAY_MS = 100L
}
