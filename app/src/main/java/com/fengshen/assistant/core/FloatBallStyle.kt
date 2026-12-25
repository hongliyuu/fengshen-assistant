package com.fengshen.assistant.core

/**
 * 悬浮球样式，保存到 DataStore。
 * 默认使用小白点，未保存过或在旧数据中找不到时都回退到它。
 */
enum class FloatBallStyle(val storageKey: String) {
    IOS("ios"),
    FENGSHEN("fengshen"),
    BLUE_STAR("blue_star"),
    INK("ink");

    companion object {
        fun fromKey(key: String?): FloatBallStyle =
            entries.firstOrNull { it.storageKey == key } ?: IOS
    }
}
