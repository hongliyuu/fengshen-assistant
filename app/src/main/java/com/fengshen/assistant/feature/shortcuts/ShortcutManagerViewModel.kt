package com.fengshen.assistant.feature.shortcuts

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fengshen.assistant.app.AssistantApp
import com.fengshen.assistant.core.ShortcutItem
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 快捷菜单管理页状态持有者：读取 DataStore 列表并转发添加、移除操作 */
class ShortcutManagerViewModel(application: Application) : AndroidViewModel(application) {
    private val settingsStore = (application as AssistantApp).graph.settingsStore

    val shortcuts: StateFlow<List<ShortcutItem>> = settingsStore.shortcutItems.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )

    fun addShortcut(item: ShortcutItem) {
        viewModelScope.launch { settingsStore.addShortcut(item) }
    }

    fun removeShortcut(item: ShortcutItem) {
        viewModelScope.launch { settingsStore.removeShortcut(item) }
    }

    fun setShortcutOrder(items: List<ShortcutItem>) {
        viewModelScope.launch { settingsStore.setShortcutOrder(items) }
    }
}
