package com.fengshen.assistant.feature.floatball

import android.content.Intent
import androidx.annotation.StringRes
import com.fengshen.assistant.core.DEFAULT_FLOAT_BALL_ALPHA_PERCENT
import com.fengshen.assistant.core.DEFAULT_FLOAT_BALL_SIZE_DP
import com.fengshen.assistant.core.FloatBallStyle

/** 悬浮球功能页状态：只包含悬浮球模块自己的开关、权限、快捷项数量和外观 */
data class FloatBallSettingsUiState(
    val floatBallEnabled: Boolean = false,
    val overlayPermissionGranted: Boolean = false,
    val shortcutCount: Int = 0,
    val floatBallStyle: FloatBallStyle = FloatBallStyle.IOS,
    val floatBallSizeDp: Int = DEFAULT_FLOAT_BALL_SIZE_DP,
    val floatBallAlphaPercent: Int = DEFAULT_FLOAT_BALL_ALPHA_PERCENT,
)

/** 悬浮球页一次性事件：打开快捷菜单管理、系统权限页、Toast */
sealed interface FloatBallSettingsEvent {
    data object OpenShortcutManager : FloatBallSettingsEvent
    data class OpenSystemSettings(val intent: Intent) : FloatBallSettingsEvent
    data class ShowMessage(@param:StringRes val messageRes: Int) : FloatBallSettingsEvent
}
