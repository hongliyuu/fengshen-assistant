package com.fengshen.assistant.core

import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.flow.first

/** 清理已卸载应用和失效系统设置对应的快捷项，仅在有变化时写回 DataStore */
suspend fun cleanupInvalidShortcuts(context: Context, settingsStore: SettingsStore) {
    val current = settingsStore.shortcutItems.first()
    if (current.isEmpty()) return
    val packageManager = context.packageManager
    val valid = current.filter { item ->
        when (item) {
            is ShortcutItem.App -> runCatching {
                packageManager.getActivityInfo(ComponentName(item.packageName, item.activityName), 0)
            }.isSuccess

            is ShortcutItem.SystemSetting -> SystemSettingEntry.fromId(item.id) != null
        }
    }
    if (valid.size != current.size) {
        settingsStore.setShortcutOrder(valid)
    }
}
