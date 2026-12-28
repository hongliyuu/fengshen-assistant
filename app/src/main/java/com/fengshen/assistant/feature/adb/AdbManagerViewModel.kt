package com.fengshen.assistant.feature.adb

import android.app.Application
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fengshen.assistant.R
import com.fengshen.assistant.app.AssistantApp
import com.fengshen.assistant.core.LanNetwork
import com.fengshen.assistant.core.LocalAdb
import com.fengshen.assistant.core.PermissionFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ADB 管理页状态持有者：统一探测本机 ADB、无线 ADB、权限和网络地址。
 * 所有 shell 操作都走本机 127.0.0.1:5555；ADB 总开关和无线开关需要独立 root 通道才能切换。
 */
class AdbManagerViewModel(application: Application) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(AdbManagerUiState())
    val uiState: StateFlow<AdbManagerUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<AdbManagerEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<AdbManagerEvent> = _events.asSharedFlow()

    // root 能力在当前页面生命周期内只探测一次，避免每次刷新都等待 su 超时
    private var rootCheckResult: Boolean? = null

    /** 重新检测连接、无线 ADB、网络地址和权限状态 */
    fun refresh() {
        viewModelScope.launch { refreshSnapshot() }
    }

    /** 补齐悬浮窗与无障碍权限：有系统设置页先跳页，无系统页走本机 ADB 自动授予 */
    fun onGrantPermissionsRequested() {
        viewModelScope.launch {
            val result = PermissionFlow.ensureFloatBallPermissions(getApplication())
            when {
                !result.overlayGranted -> {
                    val intent = result.overlaySettingsIntent
                    if (intent != null) {
                        _events.emit(AdbManagerEvent.OpenSystemSettings(intent))
                    } else {
                        _events.emit(AdbManagerEvent.ShowMessage(R.string.overlay_permission_grant_failed))
                    }
                }

                !result.accessibilityGranted -> {
                    val intent = result.accessibilitySettingsIntent
                    if (intent != null) {
                        _events.emit(AdbManagerEvent.OpenSystemSettings(intent))
                    } else {
                        _events.emit(AdbManagerEvent.ShowMessage(R.string.accessibility_permission_grant_failed))
                    }
                }

                else -> {
                    _events.emit(AdbManagerEvent.ShowMessage(R.string.adb_permissions_all_granted))
                }
            }
            refresh()
        }
    }

    /** 执行任意 shell 命令并展示输出；只在 ADB 可用时执行 */
    fun onCommandRunRequested(command: String) {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return
        if (_uiState.value.adbState != LocalAdb.State.OK) {
            _events.tryEmit(AdbManagerEvent.ShowMessage(R.string.adb_not_available))
            return
        }
        _uiState.update { it.copy(commandRunning = true) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { LocalAdb.execShell(trimmed) }
            val context = getApplication<AssistantApp>()
            val output = result.getOrElse {
                context.getString(R.string.adb_command_error, it.message.orEmpty())
            }
            _uiState.update {
                it.copy(
                    commandRunning = false,
                    commandOutput = output.ifBlank { context.getString(R.string.adb_command_output_empty) },
                )
            }
        }
    }

    fun onAdbEnabledChanged(enabled: Boolean) {
        if (!_uiState.value.hasRoot) {
            _events.tryEmit(AdbManagerEvent.ShowMessage(R.string.adb_toggle_failed))
            return
        }
        applyToggle { AdbControl.setAdbEnabled(enabled) }
    }

    fun onWirelessEnabledChanged(enabled: Boolean) {
        if (!_uiState.value.hasRoot) {
            _events.tryEmit(AdbManagerEvent.ShowMessage(R.string.adb_toggle_failed))
            return
        }
        applyToggle { AdbControl.setWirelessEnabled(enabled) }
    }

    private fun applyToggle(action: () -> Result<Unit>) {
        if (_uiState.value.toggleInProgress) return
        _uiState.update { it.copy(toggleInProgress = true) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { action() }
            if (result.isFailure) {
                rootCheckResult = null
                _events.tryEmit(AdbManagerEvent.ShowMessage(R.string.adb_toggle_failed))
            }
            refreshSnapshot()
            _uiState.update { it.copy(toggleInProgress = false) }
        }
    }

    private suspend fun refreshSnapshot() {
        _uiState.update { it.copy(loading = true) }
        val snapshot = withContext(Dispatchers.IO) { collectSnapshot() }
        _uiState.update {
            it.copy(
                loading = false,
                adbState = snapshot.adbState,
                adbEnabled = snapshot.adbEnabled,
                hasRoot = snapshot.hasRoot,
                wirelessEnabled = snapshot.wirelessEnabled,
                lanEndpoint = snapshot.lanEndpoint,
                overlayGranted = snapshot.overlayGranted,
                accessibilityGranted = snapshot.accessibilityGranted,
            )
        }
    }

    fun onCommandOutputCleared() {
        _uiState.update { it.copy(commandOutput = "") }
    }

    private fun collectSnapshot(): Snapshot {
        val probe = LocalAdb.probe()
        val hasRoot = rootCheckResult ?: AdbControl.isRootAvailable().also { rootCheckResult = it }
        val adbOk = probe.state == LocalAdb.State.OK
        val context = getApplication<AssistantApp>()
        val adbEnabled = Settings.Global.getInt(
            context.contentResolver,
            Settings.Global.ADB_ENABLED,
            0,
        ) != 0
        var wirelessEnabled = false
        if (hasRoot || adbOk) {
            val persist = prop("persist.adb.tcp.port", hasRoot, adbOk)
            val service = prop("service.adb.tcp.port", hasRoot, adbOk)
            wirelessEnabled = persist == LocalAdb.PORT.toString() || service == LocalAdb.PORT.toString()
        }
        return Snapshot(
            adbState = probe.state,
            adbEnabled = adbEnabled,
            hasRoot = hasRoot,
            wirelessEnabled = wirelessEnabled,
            lanEndpoint = primaryLanEndpoint(),
            overlayGranted = PermissionFlow.canDrawOverlays(context),
            accessibilityGranted = PermissionFlow.isAccessibilityEnabled(context),
        )
    }

    private fun prop(name: String, hasRoot: Boolean, adbOk: Boolean): String {
        val raw = when {
            hasRoot -> AdbControl.readRootProp(name).getOrNull()
            adbOk -> LocalAdb.execShell("getprop $name").getOrNull()
            else -> null
        }
        return raw?.trim()?.takeUnless { it == "null" }.orEmpty()
    }

    /** 只取优先级最高的一个局域网地址，热点 ap0 优先 */
    private fun primaryLanEndpoint(): String {
        val host = LanNetwork.primaryIpv4()
        return if (host.isBlank()) "" else "$host:${LocalAdb.PORT}"
    }

    private data class Snapshot(
        val adbState: LocalAdb.State,
        val adbEnabled: Boolean,
        val hasRoot: Boolean,
        val wirelessEnabled: Boolean,
        val lanEndpoint: String,
        val overlayGranted: Boolean,
        val accessibilityGranted: Boolean,
    )
}
