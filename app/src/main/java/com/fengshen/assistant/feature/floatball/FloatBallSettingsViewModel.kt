package com.fengshen.assistant.feature.floatball

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fengshen.assistant.R
import com.fengshen.assistant.app.AssistantApp
import com.fengshen.assistant.app.AssistantService
import com.fengshen.assistant.core.FloatBallAlphaPreview
import com.fengshen.assistant.core.FloatBallSizePreview
import com.fengshen.assistant.core.FloatBallStyle
import com.fengshen.assistant.core.PermissionFlow
import com.fengshen.assistant.core.coerceFloatBallAlpha
import com.fengshen.assistant.core.coerceFloatBallSize
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
    private var pendingSizeDp: Int? = null
    private var persistSizeJob: Job? = null
    private var pendingAlphaPercent: Int? = null
    private var persistAlphaJob: Job? = null

    private val _events = MutableSharedFlow<FloatBallSettingsEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<FloatBallSettingsEvent> = _events

    private val appearance = combine(
        settingsStore.floatBallStyle,
        settingsStore.floatBallSize,
        settingsStore.floatBallAlpha,
    ) { style, sizeDp, alphaPercent -> Triple(style, sizeDp, alphaPercent) }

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
            floatBallAlphaPercent = appearanceState.third,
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

    /** 拖动滑块时只更新进程内预览，悬浮球立即跟随且不写磁盘 */
    fun onFloatBallSizeChanged(sizeDp: Int) {
        val size = coerceFloatBallSize(sizeDp)
        if (pendingSizeDp == size) return
        pendingSizeDp = size
        FloatBallSizePreview.set(size)
        // 兼容车机方向盘/键盘调值等没有松手回调的场景，停止变化后再落盘
        schedulePersistSize()
    }

    /** 松手时只保存一次最终大小，消除拖动过程中的 DataStore 写入 */
    fun onFloatBallSizeChangeFinished(sizeDp: Int) {
        val size = coerceFloatBallSize(sizeDp)
        pendingSizeDp = size
        FloatBallSizePreview.set(size)
        persistSizeJob?.cancel()
        persistSizeJob = viewModelScope.launch { persistPendingSize() }
    }

    private fun schedulePersistSize() {
        persistSizeJob?.cancel()
        persistSizeJob = viewModelScope.launch {
            delay(SIZE_PERSIST_DELAY_MS)
            persistPendingSize()
        }
    }

    private suspend fun persistPendingSize() {
        val size = pendingSizeDp ?: return
        pendingSizeDp = null
        settingsStore.setFloatBallSize(size)
        FloatBallSizePreview.clear()
    }

    /** 拖动透明度滑块时只更新进程内预览，悬浮球实时跟随 */
    fun onFloatBallAlphaChanged(percent: Int) {
        val alpha = coerceFloatBallAlpha(percent)
        if (pendingAlphaPercent == alpha) return
        pendingAlphaPercent = alpha
        FloatBallAlphaPreview.set(alpha)
        schedulePersistAlpha()
    }

    /** 松手时保存最终透明度，避免拖动过程频繁写 DataStore */
    fun onFloatBallAlphaChangeFinished(percent: Int) {
        val alpha = coerceFloatBallAlpha(percent)
        pendingAlphaPercent = alpha
        FloatBallAlphaPreview.set(alpha)
        persistAlphaJob?.cancel()
        persistAlphaJob = viewModelScope.launch { persistPendingAlpha() }
    }

    private fun schedulePersistAlpha() {
        persistAlphaJob?.cancel()
        persistAlphaJob = viewModelScope.launch {
            delay(SIZE_PERSIST_DELAY_MS)
            persistPendingAlpha()
        }
    }

    private suspend fun persistPendingAlpha() {
        val alpha = pendingAlphaPercent ?: return
        pendingAlphaPercent = null
        settingsStore.setFloatBallAlpha(alpha)
        FloatBallAlphaPreview.clear()
    }

    override fun onCleared() {
        persistSizeJob?.cancel()
        persistAlphaJob?.cancel()
        FloatBallSizePreview.clear()
        FloatBallAlphaPreview.clear()
        super.onCleared()
    }

    private suspend fun enableFloatBall() {
        settingsStore.setFloatBallEnabled(true)
        AssistantService.start(getApplication())
    }

    private companion object {
        const val SIZE_PERSIST_DELAY_MS = 300L
    }
}
