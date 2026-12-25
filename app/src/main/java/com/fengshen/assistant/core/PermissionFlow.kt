package com.fengshen.assistant.core

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.fengshen.assistant.app.AssistantAccessibilityService

/**
 * 特殊权限辅助：悬浮窗权限无法通过运行时权限弹窗申请，
 * 只能跳系统设置页，返回后由页面重新调用 canDrawOverlays 校验。
 */
object PermissionFlow {
    /** API 30 车机使用 TYPE_APPLICATION_OVERLAY，缺少该权限创建悬浮窗会直接抛异常 */
    fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)

    /** 带 package 参数的授权页，直接定位当前应用 */
    fun overlaySettingsIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        )

    /**
     * 无障碍服务是否在线。直接查系统安全设置里的启用列表，
     * 不依赖进程内单例，刚授权返回页面时也能立即拿到正确状态。
     */
    fun isAccessibilityEnabled(context: Context): Boolean {
        val raw = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
        val expected = ComponentName(context, AssistantAccessibilityService::class.java)
        return raw.split(':').any { ComponentName.unflattenFromString(it) == expected }
    }

    /** 无障碍设置页由系统提供，无法直接弹系统授权框 */
    fun accessibilitySettingsIntent(): Intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
}
