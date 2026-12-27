package com.fengshen.assistant.feature.adb

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fengshen.assistant.R
import com.fengshen.assistant.app.AssistantApp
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
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * ADB 管理页状态持有者：统一探测本机 ADB、无线 ADB、权限和网络地址。
 * 所有 shell 操作都走本机 127.0.0.1:5555，失败时只提示原因，不改其它通道。
 */
class AdbManagerViewModel(application: Application) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(AdbManagerUiState())
    val uiState: StateFlow<AdbManagerUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<AdbManagerEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<AdbManagerEvent> = _events.asSharedFlow()

    /** 重新检测连接、无线 ADB、网络地址和权限状态 */
    fun refresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true) }
            val snapshot = withContext(Dispatchers.IO) { collectSnapshot() }
            _uiState.update {
                it.copy(
                    loading = false,
                    adbState = snapshot.adbState,
                    wirelessEnabled = snapshot.wirelessEnabled,
                    lanEndpoint = snapshot.lanEndpoint,
                    overlayGranted = snapshot.overlayGranted,
                    accessibilityGranted = snapshot.accessibilityGranted,
                )
            }
        }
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

    fun onCommandOutputCleared() {
        _uiState.update { it.copy(commandOutput = "") }
    }

    private fun collectSnapshot(): Snapshot {
        val probe = LocalAdb.probe()
        var wirelessEnabled = false
        if (probe.state == LocalAdb.State.OK) {
            val persist = prop("persist.adb.tcp.port")
            val service = prop("service.adb.tcp.port")
            wirelessEnabled = persist == LocalAdb.PORT.toString() || service == LocalAdb.PORT.toString()
        }
        val context = getApplication<AssistantApp>()
        return Snapshot(
            adbState = probe.state,
            wirelessEnabled = wirelessEnabled,
            lanEndpoint = primaryLanEndpoint(),
            overlayGranted = PermissionFlow.canDrawOverlays(context),
            accessibilityGranted = PermissionFlow.isAccessibilityEnabled(context),
        )
    }

    private fun prop(name: String): String = LocalAdb.execShell("getprop $name")
        .getOrNull()
        ?.trim()
        ?.takeUnless { it == "null" }
        .orEmpty()

    /** 只取优先级最高的一个局域网地址，热点 ap0 优先 */
    private fun primaryLanEndpoint(): String {
        val candidates = mutableListOf<Pair<String, String>>()
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return ""
        while (interfaces.hasMoreElements()) {
            val networkInterface = interfaces.nextElement()
            if (!networkInterface.isUp || networkInterface.isLoopback) continue
            val addresses = networkInterface.inetAddresses
            while (addresses.hasMoreElements()) {
                val address = addresses.nextElement()
                if (address is Inet4Address && !address.isLoopbackAddress) {
                    val host = address.hostAddress ?: continue
                    candidates += networkInterface.name.orEmpty() to host
                }
            }
        }
        val host = candidates
            .sortedWith(compareBy<Pair<String, String>> { interfacePriority(it.first) }.thenBy { it.second })
            .firstOrNull()
            ?.second
            ?: return ""
        return "$host:${LocalAdb.PORT}"
    }

    private fun interfacePriority(name: String): Int = when {
        name.startsWith("ap") -> 0
        name.startsWith("wlan") -> 1
        name.startsWith("eth") -> 2
        else -> 3
    }

    private data class Snapshot(
        val adbState: LocalAdb.State,
        val wirelessEnabled: Boolean,
        val lanEndpoint: String,
        val overlayGranted: Boolean,
        val accessibilityGranted: Boolean,
    )
}
