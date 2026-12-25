package com.fengshen.assistant.feature.settings

import com.fengshen.assistant.core.AppTheme

/** 应用级设置页状态：只包含全局主题和系统权限状态 */
data class SettingsUiState(
    val overlayPermissionGranted: Boolean = false,
    val accessibilityEnabled: Boolean = false,
    val appTheme: AppTheme = AppTheme.DARK,
)

/** 应用级设置页一次性事件：权限跳转 */
sealed interface SettingsEvent {
    /** 悬浮窗特殊权限只能跳系统设置页 */
    data object RequestOverlayPermission : SettingsEvent

    /** 无障碍服务需要用户去系统无障碍页手动开启 */
    data object RequestAccessibilityPermission : SettingsEvent
}
