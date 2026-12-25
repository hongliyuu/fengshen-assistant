package com.fengshen.assistant.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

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
}
