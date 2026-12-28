package com.fengshen.assistant.feature.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fengshen.assistant.app.AssistantApp
import com.fengshen.assistant.core.AppFontScale
import com.fengshen.assistant.core.AppTheme
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 应用级设置页状态持有者：只负责全局主题 */
class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val settingsStore = (application as AssistantApp).graph.settingsStore

    val uiState: StateFlow<SettingsUiState> = settingsStore.appTheme
        .map { theme -> SettingsUiState(appTheme = theme) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = SettingsUiState(),
        )

    /** 主题由用户显式选择，Activity 同步调用 AppCompatDelegate 立即切换深浅色资源 */
    fun onAppThemeSelected(theme: AppTheme) {
        viewModelScope.launch { settingsStore.setAppTheme(theme) }
    }

    /** 字体档位由 Activity 同步更新运行态并重建当前页，这里只负责持久化 */
    fun onAppFontScaleSelected(fontScale: AppFontScale) {
        viewModelScope.launch { settingsStore.setAppFontScale(fontScale) }
    }
}
