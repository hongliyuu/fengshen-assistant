package com.fengshen.assistant.feature.floatball

import androidx.annotation.StringRes
import com.fengshen.assistant.core.DEFAULT_FLOAT_BALL_SIZE_DP
import com.fengshen.assistant.core.FloatBallStyle

/** 悬浮球功能页状态：只包含悬浮球模块自己的开关、权限、快捷项数量和外观 */
data class FloatBallSettingsUiState(
    val floatBallEnabled: Boolean = false,
    val overlayPermissionGranted: Boolean = false,
    val shortcutCount: Int = 0,
    val floatBallStyle: FloatBallStyle = FloatBallStyle.IOS,
    val floatBallSizeDp: Int = DEFAULT_FLOAT_BALL_SIZE_DP,
)

/** 悬浮球页一次性事件：授权跳转、打开快捷菜单管理、Toast */
sealed interface FloatBallSettingsEvent {
    data object RequestOverlayPermission : FloatBallSettingsEvent
    data object OpenShortcutManager : FloatBallSettingsEvent
    data class ShowMessage(@param:StringRes val messageRes: Int) : FloatBallSettingsEvent
}
