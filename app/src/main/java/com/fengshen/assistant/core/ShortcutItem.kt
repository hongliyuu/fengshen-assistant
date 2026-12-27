package com.fengshen.assistant.core

import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.fengshen.assistant.R

const val SHORTCUT_COLUMNS = 3
const val SHORTCUT_ROWS = 3
const val SHORTCUTS_PER_PAGE = SHORTCUT_COLUMNS * SHORTCUT_ROWS

/**
 * 圆点指示器最多容纳 23 页：面板内容宽 380dp，
 * 选中点 20dp、未选中点 8dp、间距 8dp，20 + (N - 1) * (8 + 8) <= 380 得 N = 23。
 */
const val MAX_SHORTCUT_PAGES = 23
const val MAX_SHORTCUT_COUNT = MAX_SHORTCUT_PAGES * SHORTCUTS_PER_PAGE

/**
 * 悬浮球菜单里的快捷项，应用和系统设置统一成同一种持久化数据，
 * 新增类型时只需要扩展密封接口和编解码，不影响菜单渲染逻辑。
 */
sealed interface ShortcutItem {
    val key: String

    /** 桌面可启动应用，保存组件名以便直接启动对应 Activity */
    data class App(
        val packageName: String,
        val activityName: String,
    ) : ShortcutItem {
        override val key: String get() = "app:$packageName/$activityName"
    }

    /** 系统设置入口，id 对应 SystemSettingEntry */
    data class SystemSetting(val id: String) : ShortcutItem {
        override val key: String get() = "setting:$id"
    }
}

/**
 * 第一版内置的系统设置入口。
 * 车机 ROM 可能裁剪部分页面，打开失败时统一退回系统设置首页。
 */
enum class SystemSettingEntry(
    val id: String,
    @param:StringRes val labelRes: Int,
    @param:DrawableRes val iconRes: Int,
    val action: String,
) {
    HOME(
        id = "settings_home",
        labelRes = R.string.setting_system,
        iconRes = R.drawable.ic_menu_settings,
        action = Settings.ACTION_SETTINGS,
    ),
    WIFI(
        id = "wifi",
        labelRes = R.string.setting_wifi,
        iconRes = R.drawable.ic_setting_wifi,
        action = Settings.ACTION_WIFI_SETTINGS,
    ),
    BLUETOOTH(
        id = "bluetooth",
        labelRes = R.string.setting_bluetooth,
        iconRes = R.drawable.ic_setting_bluetooth,
        action = Settings.ACTION_BLUETOOTH_SETTINGS,
    ),
    DISPLAY(
        id = "display",
        labelRes = R.string.setting_display,
        iconRes = R.drawable.ic_setting_display,
        action = Settings.ACTION_DISPLAY_SETTINGS,
    ),
    SOUND(
        id = "sound",
        labelRes = R.string.setting_sound,
        iconRes = R.drawable.ic_setting_sound,
        action = Settings.ACTION_SOUND_SETTINGS,
    ),
    APPS(
        id = "apps",
        labelRes = R.string.setting_apps,
        iconRes = R.drawable.ic_setting_apps,
        action = Settings.ACTION_APPLICATION_SETTINGS,
    ),
    LOCATION(
        id = "location",
        labelRes = R.string.setting_location,
        iconRes = R.drawable.ic_setting_location,
        action = Settings.ACTION_LOCATION_SOURCE_SETTINGS,
    );

    companion object {
        fun fromId(id: String): SystemSettingEntry? = entries.firstOrNull { it.id == id }
    }
}

/** DataStore 用换行分隔的纯文本保存快捷项，避免为一个字符串列表引入 JSON 依赖 */
object ShortcutCodec {
    private const val TYPE_APP = "app"
    private const val TYPE_SETTING = "setting"

    fun encode(items: List<ShortcutItem>): String = items.joinToString("\n") { item ->
        when (item) {
            is ShortcutItem.App -> "$TYPE_APP\t${item.packageName}\t${item.activityName}"
            is ShortcutItem.SystemSetting -> "$TYPE_SETTING\t${item.id}"
        }
    }

    fun decode(raw: String?): List<ShortcutItem> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.lineSequence().mapNotNull { line ->
            val parts = line.split('\t')
            when {
                parts.size == 3 && parts[0] == TYPE_APP ->
                    ShortcutItem.App(parts[1], parts[2])

                parts.size == 2 && parts[0] == TYPE_SETTING &&
                    SystemSettingEntry.fromId(parts[1]) != null ->
                    ShortcutItem.SystemSetting(parts[1])

                else -> null
            }
        }.distinctBy { it.key }.toList()
    }
}
