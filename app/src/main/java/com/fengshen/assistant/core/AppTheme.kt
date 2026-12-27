package com.fengshen.assistant.core

/** 应用主题由用户自行选择，不再跟随系统昼夜切换 */
enum class AppTheme(val storageKey: String) {
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun fromKey(key: String?): AppTheme =
            entries.firstOrNull { it.storageKey == key } ?: LIGHT
    }
}
