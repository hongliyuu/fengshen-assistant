package com.fengshen.assistant.feature.settings

import com.fengshen.assistant.core.AppTheme

/** 应用级设置页状态：只包含全局主题 */
data class SettingsUiState(
    val appTheme: AppTheme = AppTheme.LIGHT,
)
