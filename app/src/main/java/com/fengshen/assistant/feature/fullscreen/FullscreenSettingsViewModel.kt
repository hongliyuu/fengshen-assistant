package com.fengshen.assistant.feature.fullscreen

import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fengshen.assistant.R
import com.fengshen.assistant.core.LocalAdb
import com.fengshen.assistant.core.scaleAppIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale

data class FullscreenAppItem(
    val packageName: String,
    val label: String,
    val icon: Drawable?,
)

data class FullscreenUiState(
    val loading: Boolean = true,
    val adbAvailable: Boolean = true,
    val rawPolicy: String = "",
    val perAppModes: Map<String, FullscreenMode> = emptyMap(),
    val apps: List<FullscreenAppItem> = emptyList(),
)

sealed interface FullscreenEvent {
    data class ShowMessage(@param:StringRes val messageRes: Int) : FullscreenEvent
}

private data class FullscreenSnapshot(
    val adbAvailable: Boolean,
    val rawPolicy: String,
    val perAppModes: Map<String, FullscreenMode>,
    val apps: List<FullscreenAppItem>,
)

class FullscreenSettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(FullscreenUiState())
    val uiState: StateFlow<FullscreenUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<FullscreenEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<FullscreenEvent> = _events.asSharedFlow()

    private val writeMutex = Mutex()
    private var loadJob: Job? = null

    fun refresh() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(loading = true) }
            val snapshot = withContext(Dispatchers.IO) { loadSnapshot() }
            _uiState.update {
                it.copy(
                    loading = false,
                    adbAvailable = snapshot.adbAvailable,
                    rawPolicy = snapshot.rawPolicy,
                    perAppModes = snapshot.perAppModes,
                    apps = snapshot.apps,
                )
            }
        }
    }

    fun setPerAppMode(packageName: String, mode: FullscreenMode) {
        applyUpdates(mapOf(packageName to mode))
    }

    fun applyBatch(packages: Set<String>, mode: FullscreenMode) {
        if (packages.isEmpty()) return
        applyUpdates(packages.associateWith { mode })
    }

    private fun applyUpdates(updates: Map<String, FullscreenMode>) {
        viewModelScope.launch {
            writeMutex.withLock {
                val state = _uiState.value
                val editablePackages = state.apps.map { it.packageName }.toSet()
                val editableUpdates = updates.filterKeys { it in editablePackages }
                if (editableUpdates.isEmpty()) return@withLock
                val nextPolicy = FullscreenPolicy.update(state.rawPolicy, editableUpdates)
                val result = withContext(Dispatchers.IO) { FullscreenPolicy.apply(nextPolicy) }
                if (result.isFailure) {
                    _events.tryEmit(FullscreenEvent.ShowMessage(R.string.fullscreen_apply_failed))
                    return@withLock
                }
                val nextModes = FullscreenPolicy.parse(nextPolicy, editablePackages)
                _uiState.update {
                    it.copy(
                        adbAvailable = true,
                        rawPolicy = nextPolicy,
                        perAppModes = nextModes,
                    )
                }
            }
        }
    }

    private fun loadSnapshot(): FullscreenSnapshot {
        val application = getApplication<Application>()
        val apps = loadLaunchableApps(application)
        val raw = LocalAdb.execShell("settings get global policy_control")
        val adbAvailable = raw.isSuccess
        val rawPolicy = if (adbAvailable) {
            raw.getOrDefault("").trim().takeUnless { it == "null" }.orEmpty()
        } else {
            ""
        }
        val managedPackages = apps.map { it.packageName }.toSet()
        val modes = if (adbAvailable) FullscreenPolicy.parse(rawPolicy, managedPackages) else emptyMap()
        return FullscreenSnapshot(adbAvailable, rawPolicy, modes, apps)
    }

    /** 只加载有桌面入口的非系统应用，系统应用策略不进入管理范围 */
    private fun loadLaunchableApps(application: Application): List<FullscreenAppItem> {
        val pm = application.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val launcherPackages = runCatching {
            pm.queryIntentActivities(launcherIntent, 0)
                .mapNotNull { it.activityInfo?.packageName }
                .toSet()
        }.getOrDefault(emptySet())
        val installedInfos = runCatching { pm.getInstalledApplications(0) }.getOrDefault(emptyList())
        val iconSize = application.resources.getDimensionPixelSize(R.dimen.icon_size)
        return installedInfos.asSequence()
            .filter { it.packageName in launcherPackages }
            .filter { (it.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0 }
            .map { info ->
                val label = runCatching { pm.getApplicationLabel(info).toString() }
                    .getOrDefault(info.packageName)
                val icon = runCatching {
                    scaleAppIcon(application, info.loadIcon(pm), iconSize)
                }.getOrNull()
                FullscreenAppItem(
                    packageName = info.packageName,
                    label = label,
                    icon = icon,
                )
            }
            .sortedBy { it.label.lowercase(Locale.getDefault()) }
            .toList()
    }
}
