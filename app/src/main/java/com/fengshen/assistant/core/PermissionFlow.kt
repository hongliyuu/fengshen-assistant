package com.fengshen.assistant.core

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import com.fengshen.assistant.app.AssistantAccessibilityService

/**
 * 特殊权限检测：悬浮窗与无障碍都由系统安全设置决定状态。
 * 本机无对应系统设置页时不再尝试跳转，避免 ActivityNotFoundException。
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
}
