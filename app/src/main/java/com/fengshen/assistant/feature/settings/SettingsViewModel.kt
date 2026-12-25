package com.fengshen.assistant.feature.settings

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
 * 设置页状态持有者，遵循单向数据流：Activity 只渲染 uiState、发送事件。
 *
 * 权限流程：未授权点开关时记录待开启并跳系统授权页，返回后自动续做，避免重复点击。
 * 服务启停边界：这里只写入设置并在启用时启动服务；
 * 关闭由 AssistantService 监听设置后自行停止，避免 UI 与服务竞争 stop。
 */
class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as AssistantApp
    private val settingsStore = app.graph.settingsStore

    // 权限不是 DataStore 数据，进入页面和从系统页返回时都要主动刷新
    private val permissionGranted = MutableStateFlow(PermissionFlow.canDrawOverlays(application))

    // 只有“用户点开关要求开启”才置位；单纯点击权限行不会触发自动开启
    private val pendingFloatBallEnable = MutableStateFlow(false)

    // 一次性动作流，不放入 UiState，避免页面恢复时重复触发跳转
    private val _events = MutableSharedFlow<SettingsEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<SettingsEvent> = _events

    // 合并开关、权限和样式；无订阅者 5 秒后停止上游观察
    val uiState: StateFlow<SettingsUiState> = combine(
        settingsStore.floatBallEnabled,
        permissionGranted,
        settingsStore.floatBallStyle,
    ) { enabled, granted, style ->
        SettingsUiState(
            floatBallEnabled = enabled,
            overlayPermissionGranted = granted,
            floatBallStyle = style,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState(overlayPermissionGranted = permissionGranted.value),
    )

    /**
     * 从系统授权页或其他页面返回时刷新权限。
     * 若之前有待开启操作：已授权则自动写入启用并启动服务；未授权则提示并清掉待开启。
     * 否则只要设置仍为开启且权限有效就补启服务，修复重装、强停或服务被回收后悬浮球消失的问题。
     */
    fun onScreenResumed() {
        val granted = PermissionFlow.canDrawOverlays(getApplication())
        permissionGranted.value = granted
        if (pendingFloatBallEnable.value) {
            pendingFloatBallEnable.value = false
            if (granted) {
                viewModelScope.launch { enableFloatBall() }
            } else {
                _events.tryEmit(SettingsEvent.ShowMessage(R.string.overlay_permission_denied))
            }
            return
        }
        // 服务已在运行时 start 只会走 onStartCommand 并复用观察协程，不会重复创建模块
        if (granted) {
            viewModelScope.launch {
                if (settingsStore.floatBallEnabled.first()) {
                    AssistantService.start(getApplication())
                }
            }
        }
    }

    /**
     * 用户切换悬浮球开关：关闭直接写设置；开启前必须校验悬浮窗权限。
     * 未授权时先不写设置，等授权返回后由 onScreenResumed 续做。
     */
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
                _events.emit(SettingsEvent.RequestOverlayPermission)
                return@launch
            }
            enableFloatBall()
        }
    }

    /** 点击权限行/按钮只跳转系统授权页，不改变开关和 pending 状态 */
    fun onOverlayPermissionRequested() {
        _events.tryEmit(SettingsEvent.RequestOverlayPermission)
    }

    /** 样式只写 DataStore，悬浮球模块监听后实时更新，未开启悬浮球时也会记住选择 */
    fun onFloatBallStyleSelected(style: FloatBallStyle) {
        viewModelScope.launch { settingsStore.setFloatBallStyle(style) }
    }

    /** 先落设置再启动服务，服务启动后按 enabled 流拉起悬浮球模块 */
    private suspend fun enableFloatBall() {
        settingsStore.setFloatBallEnabled(true)
        AssistantService.start(getApplication())
    }
}
