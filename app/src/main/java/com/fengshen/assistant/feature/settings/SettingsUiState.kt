package com.fengshen.assistant.feature.settings

import androidx.annotation.StringRes
import com.fengshen.assistant.core.FloatBallStyle

/**
 * 设置页唯一 UI 状态，由 ViewModel 合并设置和权限生成。
 * 页面只渲染这个状态，不自行维护开关或样式副本。
 */
data class SettingsUiState(
    val floatBallEnabled: Boolean = false,
    val overlayPermissionGranted: Boolean = false,
    val floatBallStyle: FloatBallStyle = FloatBallStyle.IOS,
)

/** 一次性事件：权限跳转、Toast 等不适合放进持久 UI 状态的动作 */
sealed interface SettingsEvent {
    /** 悬浮窗特殊权限只能跳系统设置页 */
    data object RequestOverlayPermission : SettingsEvent

    /** 拒绝授权等短提示 */
    data class ShowMessage(@param:StringRes val messageRes: Int) : SettingsEvent
}
