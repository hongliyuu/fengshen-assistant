package com.fengshen.assistant.feature.apps

import android.app.Application
import android.content.ComponentName
import android.content.pm.ComponentInfo
import android.content.pm.PackageManager
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fengshen.assistant.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AppComponentEntry(
    val name: String,
    val enabled: Boolean,
)

data class AppComponentGroup(
    @param:StringRes val titleRes: Int,
    val items: List<AppComponentEntry>,
)

data class AppComponentsUiState(
    val loading: Boolean = true,
    val packageName: String = "",
    val groups: List<AppComponentGroup> = emptyList(),
)

/** 应用组件只读查看，仅列出 Manifest 声明的组件与启用状态 */
class AppComponentsViewModel(application: Application) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(AppComponentsUiState())
    val uiState: StateFlow<AppComponentsUiState> = _uiState.asStateFlow()

    private var targetPackage: String = ""

    fun setPackage(packageName: String) {
        if (targetPackage == packageName) return
        targetPackage = packageName
        _uiState.update { it.copy(packageName = packageName) }
    }

    fun refresh() {
        val packageName = targetPackage
        if (packageName.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true) }
            val groups = withContext(Dispatchers.IO) { loadGroups(packageName) }
            _uiState.update { it.copy(loading = false, groups = groups) }
        }
    }

    private fun loadGroups(packageName: String): List<AppComponentGroup> {
        val pm = getApplication<Application>().packageManager
        val flags = PackageManager.GET_ACTIVITIES or
            PackageManager.GET_SERVICES or
            PackageManager.GET_RECEIVERS or
            PackageManager.GET_PROVIDERS or
            PackageManager.MATCH_DISABLED_COMPONENTS
        val info = runCatching { pm.getPackageInfo(packageName, flags) }.getOrNull()
            ?: return emptyList()
        return listOfNotNull(
            buildGroup(R.string.app_components_type_activity, info.activities?.toList(), packageName, pm),
            buildGroup(R.string.app_components_type_service, info.services?.toList(), packageName, pm),
            buildGroup(R.string.app_components_type_receiver, info.receivers?.toList(), packageName, pm),
            buildGroup(R.string.app_components_type_provider, info.providers?.toList(), packageName, pm),
        )
    }

    private fun buildGroup(
        @StringRes titleRes: Int,
        components: List<ComponentInfo>?,
        packageName: String,
        pm: PackageManager,
    ): AppComponentGroup? {
        val entries = components.orEmpty().map { componentInfo ->
            val component = ComponentName(componentInfo.packageName, componentInfo.name)
            val setting = pm.getComponentEnabledSetting(component)
            val enabled = when (setting) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> componentInfo.enabled
                else -> false
            }
            AppComponentEntry(
                name = componentInfo.name.removePrefix("$packageName."),
                enabled = enabled,
            )
        }.sortedWith(compareByDescending<AppComponentEntry> { it.enabled }.thenBy { it.name })
        if (entries.isEmpty()) return null
        return AppComponentGroup(titleRes = titleRes, items = entries)
    }
}
