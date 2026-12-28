package com.fengshen.assistant.feature.apps

import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fengshen.assistant.R
import com.fengshen.assistant.core.IpoWhitelist
import com.fengshen.assistant.core.LocalAdb
import com.fengshen.assistant.core.scaleAppIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

enum class AppCategory { ALL, PERSONAL, SYSTEM, PLUGIN }

data class ManagedAppItem(
    val packageName: String,
    val label: String,
    val icon: Drawable?,
    val installed: Boolean,
    val category: AppCategory,
)

data class AppManagerUiState(
    val loading: Boolean = true,
    val adbAvailable: Boolean = false,
    val selectedCategory: AppCategory = AppCategory.PERSONAL,
    val apps: List<ManagedAppItem> = emptyList(),
)

/** 应用管理列表：按个人应用、系统应用、服务插件分类加载，保留 IPO 白名单里的未安装包 */
class AppManagerViewModel(application: Application) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(AppManagerUiState())
    val uiState: StateFlow<AppManagerUiState> = _uiState.asStateFlow()

    fun selectCategory(category: AppCategory) {
        _uiState.update { it.copy(selectedCategory = category) }
    }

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

    private fun loadSnapshot(): Snapshot {
        val adbAvailable = LocalAdb.probe().state == LocalAdb.State.OK
        val whitelist = if (adbAvailable) IpoWhitelist.read() else emptyList()
        val context = getApplication<Application>()
        val pm = context.packageManager
        val launcherPackages = runCatching {
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(launcherIntent, 0)
                .mapNotNull { it.activityInfo?.packageName }
                .toSet()
        }.getOrDefault(emptySet())
        val installedInfos = runCatching { pm.getInstalledApplications(0) }.getOrDefault(emptyList())
        val iconSize = context.resources.getDimensionPixelSize(R.dimen.icon_size)
        val items = installedInfos.map { info ->
            val label = runCatching { pm.getApplicationLabel(info).toString() }
                .getOrDefault(info.packageName)
            val icon = runCatching {
                scaleAppIcon(context, info.loadIcon(pm), iconSize)
            }.getOrNull()
            val isSystem = (info.flags and
                (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
            val category = when {
                info.packageName !in launcherPackages -> AppCategory.PLUGIN
                isSystem -> AppCategory.SYSTEM
                else -> AppCategory.PERSONAL
            }
            ManagedAppItem(
                packageName = info.packageName,
                label = label,
                icon = icon,
                installed = true,
                category = category,
            )
        }.toMutableList()

        whitelist.filter { pkg -> items.none { it.packageName == pkg } }.forEach { pkg ->
            items += ManagedAppItem(
                packageName = pkg,
                label = pkg,
                icon = null,
                installed = false,
                category = AppCategory.PLUGIN,
            )
        }
        items.sortWith(compareBy<ManagedAppItem> { it.label.lowercase(Locale.getDefault()) })
        return Snapshot(adbAvailable, items)
    }

    private data class Snapshot(val adbAvailable: Boolean, val apps: List<ManagedAppItem>)
}
