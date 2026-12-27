package com.fengshen.assistant.feature.floatball

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fengshen.assistant.R
import com.fengshen.assistant.app.AssistantApp
import com.fengshen.assistant.app.AssistantService
import com.fengshen.assistant.core.FloatBallStyle
import com.fengshen.assistant.core.PermissionFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 悬浮球功能页状态持有者，遵循单向数据流。
 *
 * 权限流程：系统存在权限设置页时先引导用户手动开启，25107 无系统页时走本机 ADB 自动授予。
 * 服务启停边界：这里只写入设置并在启用时启动服务；关闭由服务监听设置后自行停止。
 */
class FloatBallSettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as AssistantApp
    private val settingsStore = app.graph.settingsStore

    // 权限不是 DataStore 数据，进入页面和回到页面时都要主动刷新
    private val permissionGranted = MutableStateFlow(PermissionFlow.canDrawOverlays(application))

    // 从系统权限页返回后自动继续开启；同一轮开启只主动跳一次无障碍页
    private var pendingEnableAfterSettings = false
    private var accessibilitySettingsRequested = false

    private val _events = MutableSharedFlow<FloatBallSettingsEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<FloatBallSettingsEvent> = _events

    private val appearance = combine(
        settingsStore.floatBallStyle,
        settingsStore.floatBallSize,
    ) { style, sizeDp -> style to sizeDp }

    // 合并开关、权限、快捷项数量和外观；无订阅者 5 秒后停止上游观察
    val uiState: StateFlow<FloatBallSettingsUiState> = combine(
        settingsStore.floatBallEnabled,
        permissionGranted,
        settingsStore.shortcutItems,
        appearance,
    ) { enabled, granted, shortcuts, appearanceState ->
        FloatBallSettingsUiState(
            floatBallEnabled = enabled,
            overlayPermissionGranted = granted,
            shortcutCount = shortcuts.size,
            floatBallStyle = appearanceState.first,
            floatBallSizeDp = appearanceState.second,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = FloatBallSettingsUiState(
            overlayPermissionGranted = permissionGranted.value,
        ),
    )

    /** 回到页面时刷新权限；设置仍开启且权限有效时补启服务，修复重装、强停或回收后球消失 */
    fun onScreenResumed() {
        val granted = PermissionFlow.canDrawOverlays(getApplication())
        permissionGranted.value = granted
        if (pendingEnableAfterSettings) {
            if (!granted) {
                pendingEnableAfterSettings = false
                viewModelScope.launch {
                    _events.tryEmit(FloatBallSettingsEvent.ShowMessage(R.string.overlay_permission_denied))
                }
                return
            }
            viewModelScope.launch {
                val result = PermissionFlow.ensureFloatBallPermissions(getApplication())
                permissionGranted.value = result.overlayGranted
                if (!result.overlayGranted) {
                    pendingEnableAfterSettings = false
                    val message = if (result.overlaySettingsIntent != null) {
                        R.string.overlay_permission_denied
                    } else {
                        R.string.overlay_permission_grant_failed
                    }
                    _events.tryEmit(FloatBallSettingsEvent.ShowMessage(message))
                    return@launch
                }
                if (!result.accessibilityGranted) {
                    val settingsIntent = result.accessibilitySettingsIntent
                    if (settingsIntent != null && !accessibilitySettingsRequested) {
                        accessibilitySettingsRequested = true
                        _events.emit(FloatBallSettingsEvent.OpenSystemSettings(settingsIntent))
                        return@launch
                    }
                    val message = if (settingsIntent != null) {
                        R.string.accessibility_required
                    } else {
                        R.string.accessibility_permission_grant_failed
                    }
                    _events.tryEmit(FloatBallSettingsEvent.ShowMessage(message))
                }
                pendingEnableAfterSettings = false
                enableFloatBall()
            }
            return
        }
        if (!granted) return
        viewModelScope.launch {
            if (settingsStore.floatBallEnabled.first()) {
                AssistantService.start(getApplication())
            }
        }
    }

    /** 关闭直接写设置；开启时有系统权限页先跳转，无系统页则自动补齐权限 */
    fun onFloatBallToggled(checked: Boolean) {
        viewModelScope.launch {
            if (!checked) {
                pendingEnableAfterSettings = false
                accessibilitySettingsRequested = false
                settingsStore.setFloatBallEnabled(false)
                return@launch
            }
            accessibilitySettingsRequested = false
            pendingEnableAfterSettings = false
            val result = PermissionFlow.ensureFloatBallPermissions(getApplication())
            permissionGranted.value = result.overlayGranted
            if (!result.overlayGranted) {
                val settingsIntent = result.overlaySettingsIntent
                if (settingsIntent != null) {
                    pendingEnableAfterSettings = true
                    _events.emit(FloatBallSettingsEvent.OpenSystemSettings(settingsIntent))
                } else {
                    _events.emit(FloatBallSettingsEvent.ShowMessage(R.string.overlay_permission_grant_failed))
                }
                return@launch
            }
            if (!result.accessibilityGranted) {
                val settingsIntent = result.accessibilitySettingsIntent
                if (settingsIntent != null) {
                    accessibilitySettingsRequested = true
                    pendingEnableAfterSettings = true
                    _events.emit(FloatBallSettingsEvent.OpenSystemSettings(settingsIntent))
                    return@launch
                }
                _events.tryEmit(FloatBallSettingsEvent.ShowMessage(R.string.accessibility_permission_grant_failed))
            }
            enableFloatBall()
        }
    }

    fun onShortcutManagerRequested() {
        _events.tryEmit(FloatBallSettingsEvent.OpenShortcutManager)
    }

    /** 样式只写 DataStore，悬浮球模块监听后实时更新 */
    fun onFloatBallStyleSelected(style: FloatBallStyle) {
        viewModelScope.launch { settingsStore.setFloatBallStyle(style) }
    }

    /** 圆点大小由滑块写入 DataStore，模块监听后实时调整窗口 */
    fun onFloatBallSizeChanged(sizeDp: Int) {
        viewModelScope.launch { settingsStore.setFloatBallSize(sizeDp) }
    }

    private suspend fun enableFloatBall() {
        settingsStore.setFloatBallEnabled(true)
        AssistantService.start(getApplication())
    }
}
