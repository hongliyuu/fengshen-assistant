package com.fengshen.assistant.feature.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fengshen.assistant.app.AssistantApp
import com.fengshen.assistant.core.AppTheme
import com.fengshen.assistant.core.PermissionFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 应用级设置页状态持有者：主题和全局权限。
 * 悬浮球等模块自己的开关、样式、大小放在各自功能页，不在这里集中。
 */
class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val settingsStore = (application as AssistantApp).graph.settingsStore

    // 权限不是 DataStore 数据，进入页面和从系统页返回时都要主动刷新
    private val permissionGranted = MutableStateFlow(PermissionFlow.canDrawOverlays(application))
    private val accessibilityEnabled = MutableStateFlow(PermissionFlow.isAccessibilityEnabled(application))

    private val _events = MutableSharedFlow<SettingsEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<SettingsEvent> = _events

    val uiState: StateFlow<SettingsUiState> = combine(
        permissionGranted,
        accessibilityEnabled,
        settingsStore.appTheme,
    ) { granted, accessibility, theme ->
        SettingsUiState(
            overlayPermissionGranted = granted,
            accessibilityEnabled = accessibility,
            appTheme = theme,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState(
            overlayPermissionGranted = permissionGranted.value,
            accessibilityEnabled = accessibilityEnabled.value,
        ),
    )

    /** 从系统权限页返回时刷新授权状态 */
    fun onScreenResumed() {
        permissionGranted.value = PermissionFlow.canDrawOverlays(getApplication())
        accessibilityEnabled.value = PermissionFlow.isAccessibilityEnabled(getApplication())
    }

    fun onOverlayPermissionRequested() {
        _events.tryEmit(SettingsEvent.RequestOverlayPermission)
    }

    fun onAccessibilityPermissionRequested() {
        _events.tryEmit(SettingsEvent.RequestAccessibilityPermission)
    }

    /** 主题由用户显式选择，Activity 同步调用 AppCompatDelegate 立即切换深浅色资源 */
    fun onAppThemeSelected(theme: AppTheme) {
        viewModelScope.launch { settingsStore.setAppTheme(theme) }
    }
}
