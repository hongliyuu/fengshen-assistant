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
 * 权限流程：未授权点开关时记录待开启并跳系统授权页，返回后自动续做。
 * 服务启停边界：这里只写入设置并在启用时启动服务；关闭由服务监听设置后自行停止。
 */
class FloatBallSettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as AssistantApp
    private val settingsStore = app.graph.settingsStore

    // 权限不是 DataStore 数据，进入页面和从系统页返回时都要主动刷新
    private val permissionGranted = MutableStateFlow(PermissionFlow.canDrawOverlays(application))

    // 只有“用户点开关要求开启”才置位；单纯跳转授权页不会触发自动开启
    private val pendingFloatBallEnable = MutableStateFlow(false)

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

    /**
     * 从系统授权页返回时刷新权限。
     * 有待开启操作时按授权结果续做；否则只要设置仍开启且权限有效就补启服务，
     * 修复重装、强停或服务被回收后悬浮球消失的问题。
     */
    fun onScreenResumed() {
        val granted = PermissionFlow.canDrawOverlays(getApplication())
        permissionGranted.value = granted
        if (pendingFloatBallEnable.value) {
            pendingFloatBallEnable.value = false
            if (granted) {
                viewModelScope.launch { enableFloatBall() }
            } else {
                _events.tryEmit(FloatBallSettingsEvent.ShowMessage(R.string.overlay_permission_denied))
            }
            return
        }
        if (granted) {
            viewModelScope.launch {
                if (settingsStore.floatBallEnabled.first()) {
                    AssistantService.start(getApplication())
                }
            }
        }
    }

    /** 关闭直接写设置；开启前校验悬浮窗权限，未授权时等授权返回后续做 */
    fun onFloatBallToggled(checked: Boolean) {
        viewModelScope.launch {
            if (!checked) {
                pendingFloatBallEnable.value = false
                settingsStore.setFloatBallEnabled(false)
                return@launch
            }
            if (!PermissionFlow.canDrawOverlays(getApplication())) {
                permissionGranted.value = false
                pendingFloatBallEnable.value = true
                _events.emit(FloatBallSettingsEvent.RequestOverlayPermission)
                return@launch
            }
            enableFloatBall()
        }
    }

    fun onOverlayPermissionRequested() {
        _events.tryEmit(FloatBallSettingsEvent.RequestOverlayPermission)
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
