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
import com.fengshen.assistant.feature.apps.AppCategory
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
    val category: AppCategory,
)

data class FullscreenUiState(
    val loading: Boolean = true,
    val adbAvailable: Boolean = true,
    val selectedCategory: AppCategory = AppCategory.PERSONAL,
    val perAppModes: Map<String, FullscreenMode> = emptyMap(),
    val apps: List<FullscreenAppItem> = emptyList(),
)

sealed interface FullscreenEvent {
    data class ShowMessage(@param:StringRes val messageRes: Int) : FullscreenEvent
    data object ShowRebootRequired : FullscreenEvent
}

private data class FullscreenSnapshot(
    val adbAvailable: Boolean,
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
                    perAppModes = snapshot.perAppModes,
                    apps = snapshot.apps,
                )
            }
        }
    }

    fun selectCategory(category: AppCategory) {
        _uiState.update { it.copy(selectedCategory = category) }
    }

    fun setPerAppMode(packageName: String, mode: FullscreenMode) {
        val state = _uiState.value
        val nextModes = updateModes(state.perAppModes, listOf(packageName), mode)
        applyModes(nextModes)
    }

    fun applyBatch(packages: Set<String>, mode: FullscreenMode) {
        if (packages.isEmpty()) return
        val state = _uiState.value
        val nextModes = updateModes(state.perAppModes, packages, mode)
        applyModes(nextModes)
    }

    private fun updateModes(
        current: Map<String, FullscreenMode>,
        packages: Collection<String>,
        mode: FullscreenMode,
    ): Map<String, FullscreenMode> {
        val next = current.toMutableMap()
        packages.forEach { pkg ->
            if (mode == FullscreenMode.BOTH) {
                next.remove(pkg)
            } else {
                next[pkg] = mode
            }
        }
        return next.toMap()
    }

    private fun applyModes(nextModes: Map<String, FullscreenMode>) {
        val policy = FullscreenPolicy.build(nextModes)
        viewModelScope.launch {
            writeMutex.withLock {
                val result = withContext(Dispatchers.IO) { FullscreenPolicy.apply(policy) }
                if (result.isFailure) {
                    _events.tryEmit(FullscreenEvent.ShowMessage(R.string.fullscreen_apply_failed))
                    return@withLock
                }
                _uiState.update {
                    it.copy(
                        adbAvailable = true,
                        perAppModes = nextModes,
                    )
                }
                if (policy.isEmpty()) return@withLock
                val legacyResult = withContext(Dispatchers.IO) { FullscreenPolicy.ensureLegacyInsetsMode() }
                if (legacyResult.isFailure) {
                    _events.tryEmit(FullscreenEvent.ShowMessage(R.string.fullscreen_legacy_mode_failed))
                } else if (legacyResult.getOrDefault(false)) {
                    _events.tryEmit(FullscreenEvent.ShowRebootRequired)
                }
            }
        }
    }

    private fun loadSnapshot(): FullscreenSnapshot {
        val application = getApplication<Application>()
        val apps = loadLaunchableApps(application)
        val raw = LocalAdb.execShell("settings get global policy_control")
        val adbAvailable = raw.isSuccess
        val modes = if (adbAvailable) FullscreenPolicy.parse(raw.getOrDefault("")) else emptyMap()
        return FullscreenSnapshot(adbAvailable, modes, apps)
    }

    /** 仅加载有桌面入口的已安装应用，分类规则与应用管理保持一致 */
    private fun loadLaunchableApps(application: Application): List<FullscreenAppItem> {
        val pm = application.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val launcherPackages = runCatching {
            pm.queryIntentActivities(launcherIntent, 0)
                .mapNotNull { it.activityInfo?.packageName }
                .toSet()
        }.getOrDefault(emptySet())
        val installedInfos = runCatching { pm.getInstalledApplications(0) }.getOrDefault(emptyList())
        return installedInfos.asSequence()
            .filter { it.packageName in launcherPackages }
            .map { info ->
                val label = runCatching { pm.getApplicationLabel(info).toString() }
                    .getOrDefault(info.packageName)
                val icon = runCatching { info.loadIcon(pm) }.getOrNull()
                val isSystem = (info.flags and
                    (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
                FullscreenAppItem(
                    packageName = info.packageName,
                    label = label,
                    icon = icon,
                    category = if (isSystem) AppCategory.SYSTEM else AppCategory.PERSONAL,
                )
            }
            .sortedBy { it.label.lowercase(Locale.getDefault()) }
            .toList()
    }
}
