package com.fengshen.assistant.feature.adb

import android.app.Application
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fengshen.assistant.R
import com.fengshen.assistant.core.LocalAdb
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
import java.util.Locale

data class IpoAppItem(
    val packageName: String,
    val label: String,
    val icon: Drawable?,
    val whitelisted: Boolean,
    val installed: Boolean,
)

data class IpoAppsUiState(
    val loading: Boolean = true,
    val saving: Boolean = false,
    val adbAvailable: Boolean = false,
    val apps: List<IpoAppItem> = emptyList(),
)

/**
 * IPO 白名单管理：读取已安装应用并任意勾选写入 persist.ipo.shutdown.process.wl。
 * 白名单里已卸载的包名保留在列表中，方便查看和移除。
 */
class IpoAppsViewModel(application: Application) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(IpoAppsUiState())
    val uiState: StateFlow<IpoAppsUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<AdbManagerEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<AdbManagerEvent> = _events.asSharedFlow()

    fun refresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true) }
            val snapshot = withContext(Dispatchers.IO) { loadSnapshot() }
            _uiState.update {
                it.copy(
                    loading = false,
                    adbAvailable = snapshot.adbAvailable,
                    apps = snapshot.apps,
                )
            }
        }
    }

    fun onToggleRequested(packageName: String, include: Boolean) {
        val state = _uiState.value
        if (!state.adbAvailable) {
            _events.tryEmit(AdbManagerEvent.ShowMessage(R.string.ipo_adb_unavailable))
            return
        }
        if (state.saving) return
        _uiState.update { it.copy(saving = true) }
        viewModelScope.launch {
            val success = withContext(Dispatchers.IO) { writeWhitelist(packageName, include) }
            if (success) {
                _uiState.update { current ->
                    current.copy(
                        saving = false,
                        apps = current.apps.map {
                            if (it.packageName == packageName) it.copy(whitelisted = include) else it
                        },
                    )
                }
                _events.tryEmit(AdbManagerEvent.ShowMessage(R.string.adb_ipo_saved))
            } else {
                _uiState.update { it.copy(saving = false) }
                _events.tryEmit(AdbManagerEvent.ShowMessage(R.string.adb_command_failed))
            }
        }
    }

    private fun loadSnapshot(): Snapshot {
        val adbAvailable = LocalAdb.probe().state == LocalAdb.State.OK
        val whitelist = if (adbAvailable) readWhitelist() else emptyList()
        val context = getApplication<Application>()
        val pm = context.packageManager
        val installedInfos = runCatching { pm.getInstalledApplications(0) }.getOrDefault(emptyList())
            .filter { info ->
                (info.flags and ApplicationInfo.FLAG_SYSTEM) == 0 || info.packageName in whitelist
            }
        val items = installedInfos.map { info ->
            val label = runCatching { pm.getApplicationLabel(info).toString() }
                .getOrDefault(info.packageName)
            val icon = runCatching { info.loadIcon(pm) }.getOrNull()
            IpoAppItem(
                packageName = info.packageName,
                label = label,
                icon = icon,
                whitelisted = info.packageName in whitelist,
                installed = true,
            )
        }.toMutableList()

        whitelist.filter { pkg -> items.none { it.packageName == pkg } }.forEach { pkg ->
            items += IpoAppItem(
                packageName = pkg,
                label = pkg,
                icon = null,
                whitelisted = true,
                installed = false,
            )
        }

        items.sortWith(
            compareBy<IpoAppItem> { pinPriority(it.packageName) }
                .thenBy { it.label.lowercase(Locale.getDefault()) },
        )
        return Snapshot(adbAvailable, items)
    }

    private fun pinPriority(packageName: String): Int = when (packageName) {
        AdbManager.SELF_PACKAGE -> 0
        AdbManager.EASY_TOUCH_PACKAGE -> 1
        else -> 2
    }

    private fun writeWhitelist(packageName: String, include: Boolean): Boolean {
        val current = readWhitelist().toMutableList()
        if (include) {
            if (packageName !in current) current += packageName
        } else {
            current.removeAll { it == packageName }
        }
        val updated = current.joinToString("/")
        val result = LocalAdb.execShell("setprop ${AdbManager.IPO_WHITELIST_PROP} '$updated'")
        if (result.isFailure) return false
        return readWhitelist() == current
    }

    private fun readWhitelist(): List<String> {
        val raw = LocalAdb.execShell("getprop ${AdbManager.IPO_WHITELIST_PROP}")
            .getOrNull()
            .orEmpty()
            .trim()
        if (raw.isEmpty() || raw == "null") return emptyList()
        return raw.split('/').map { it.trim() }.filter { it.isNotEmpty() }
    }

    private data class Snapshot(val adbAvailable: Boolean, val apps: List<IpoAppItem>)
}
