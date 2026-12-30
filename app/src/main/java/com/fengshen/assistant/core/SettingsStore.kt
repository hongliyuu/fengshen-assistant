package com.fengshen.assistant.core

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

// DataStore 进程内单例委托，避免多处各自创建实例同时写同一文件
private val Context.assistantDataStore: DataStore<Preferences> by preferencesDataStore(name = "assistant")

/** 悬浮球左上角像素坐标，保存前已按屏幕及上下栏区域裁剪 */
data class FloatBallPosition(val x: Int, val y: Int)

/** 应用冷启动需要同步应用的外观配置 */
data class AppAppearance(val theme: AppTheme, val fontScale: AppFontScale)

/**
 * 设置存储，作为 UI、BootReceiver 和 AssistantService 共用的唯一数据源。
 * 只负责持久化，不持有运行态。
 */
class SettingsStore(private val context: Context) {
    private val floatBallEnabledKey = booleanPreferencesKey("float_ball_enabled")
    private val selfBootStartEnabledKey = booleanPreferencesKey("self_boot_start_enabled")
    private val floatBallXKey = intPreferencesKey("float_ball_x")
    private val floatBallYKey = intPreferencesKey("float_ball_y")
    private val floatBallStyleKey = stringPreferencesKey("float_ball_style")
    private val floatBallSizeKey = intPreferencesKey("float_ball_size_dp")
    private val floatBallAlphaKey = intPreferencesKey("float_ball_alpha_percent")
    private val appThemeKey = stringPreferencesKey("app_theme")
    private val appFontScaleKey = stringPreferencesKey("app_font_scale")
    private val shortcutItemsKey = stringPreferencesKey("shortcut_items")
    private val lastUpdateCheckAtKey = longPreferencesKey("last_update_check_at")

    // 首次安装默认开启悬浮球，缺少权限时由应用启动流程自动授予
    val floatBallEnabled: Flow<Boolean> = context.assistantDataStore.data
        // 文件损坏时回退空配置，而不是让整个设置页和服务崩溃
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { prefs -> prefs[floatBallEnabledKey] ?: true }

    /** 风神助手自身开机自启开关，默认开启；由 BootReceiver 读取，避免切换组件导致进程被系统杀死 */
    val selfBootStartEnabled: Flow<Boolean> = context.assistantDataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { prefs -> prefs[selfBootStartEnabledKey] ?: true }

    // x/y 必须成对存在；任一缺失都视为没有历史位置，由窗口回退默认位置
    val floatBallPosition: Flow<FloatBallPosition?> = context.assistantDataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { prefs ->
            val x = prefs[floatBallXKey] ?: return@map null
            val y = prefs[floatBallYKey] ?: return@map null
            FloatBallPosition(x, y)
        }

    // 未保存或值无法识别时回退到小白点，保证升级后不会出现空白悬浮球
    val floatBallStyle: Flow<FloatBallStyle> = context.assistantDataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { prefs -> FloatBallStyle.fromKey(prefs[floatBallStyleKey]) }

    /** 悬浮球直径（dp），未保存或越界时回落到默认 96dp */
    val floatBallSize: Flow<Int> = context.assistantDataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { prefs ->
            coerceFloatBallSize(prefs[floatBallSizeKey] ?: DEFAULT_FLOAT_BALL_SIZE_DP)
        }

    /** 悬浮球整体透明度百分比，未保存时默认 100% */
    val floatBallAlpha: Flow<Int> = context.assistantDataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { prefs ->
            coerceFloatBallAlpha(prefs[floatBallAlphaKey] ?: DEFAULT_FLOAT_BALL_ALPHA_PERCENT)
        }

    /** 应用主题，不再读取系统配置；旧数据没有该键时默认浅色 */
    val appTheme: Flow<AppTheme> = context.assistantDataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { prefs -> AppTheme.fromKey(prefs[appThemeKey]) }

    /** 应用内字体大小档位，旧数据没有该键时默认标准 */
    val appFontScale: Flow<AppFontScale> = context.assistantDataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { prefs -> AppFontScale.fromKey(prefs[appFontScaleKey]) }

    /** 悬浮球菜单的快捷项列表，按添加顺序展示 */
    val shortcutItems: Flow<List<ShortcutItem>> = context.assistantDataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { prefs -> ShortcutCodec.decode(prefs[shortcutItemsKey]) }

    /** 上次成功检查更新的时间，用于首页启动静默检查的 24 小时节流 */
    val lastUpdateCheckAt: Flow<Long> = context.assistantDataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { prefs -> prefs[lastUpdateCheckAtKey] ?: 0L }

    /** 冷启动一次性读取主题与字体档位，避免两次同步访问 DataStore */
    suspend fun loadAppearance(): AppAppearance {
        val prefs = context.assistantDataStore.data
            .catch { error ->
                if (error is IOException) emit(emptyPreferences()) else throw error
            }
            .first()
        return AppAppearance(
            theme = AppTheme.fromKey(prefs[appThemeKey]),
            fontScale = AppFontScale.fromKey(prefs[appFontScaleKey]),
        )
    }

    /** 写入后由 AssistantService 监听 enabled 流完成实际启停 */
    suspend fun setFloatBallEnabled(enabled: Boolean) {
        context.assistantDataStore.edit { prefs ->
            prefs[floatBallEnabledKey] = enabled
        }
    }

    suspend fun setSelfBootStartEnabled(enabled: Boolean) {
        context.assistantDataStore.edit { prefs ->
            prefs[selfBootStartEnabledKey] = enabled
        }
    }

    suspend fun setLastUpdateCheckAt(timestamp: Long) {
        context.assistantDataStore.edit { prefs ->
            prefs[lastUpdateCheckAtKey] = timestamp
        }
    }

    /** 悬浮球松手吸边后写入，下次启动恢复位置 */
    suspend fun saveFloatBallPosition(position: FloatBallPosition) {
        context.assistantDataStore.edit { prefs ->
            prefs[floatBallXKey] = position.x
            prefs[floatBallYKey] = position.y
        }
    }

    /** 设置页点选样式后写入，悬浮球模块监听该流实时换肤 */
    suspend fun setFloatBallStyle(style: FloatBallStyle) {
        context.assistantDataStore.edit { prefs ->
            prefs[floatBallStyleKey] = style.storageKey
        }
    }

    /** 悬浮球大小拖完/拖动中写入，模块监听后实时调整窗口尺寸 */
    suspend fun setFloatBallSize(sizeDp: Int) {
        context.assistantDataStore.edit { prefs ->
            prefs[floatBallSizeKey] = coerceFloatBallSize(sizeDp)
        }
    }

    /** 悬浮球透明度写入，模块监听后实时更新悬浮球视图透明度 */
    suspend fun setFloatBallAlpha(percent: Int) {
        context.assistantDataStore.edit { prefs ->
            prefs[floatBallAlphaKey] = coerceFloatBallAlpha(percent)
        }
    }

    /** 主题写入后由 Activity 重新应用昼夜资源；悬浮面板下次打开使用新主题 */
    suspend fun setAppTheme(theme: AppTheme) {
        context.assistantDataStore.edit { prefs ->
            prefs[appThemeKey] = theme.storageKey
        }
    }

    /** 字体大小写入后由页面重建和悬浮菜单同步上下文 */
    suspend fun setAppFontScale(fontScale: AppFontScale) {
        context.assistantDataStore.edit { prefs ->
            prefs[appFontScaleKey] = fontScale.storageKey
        }
    }

    /** 添加菜单快捷项，新项追加到末尾；重复项和超过圆点容纳上限的请求直接忽略 */
    suspend fun addShortcut(item: ShortcutItem) {
        context.assistantDataStore.edit { prefs ->
            val current = ShortcutCodec.decode(prefs[shortcutItemsKey])
            if (current.size >= MAX_SHORTCUT_COUNT || current.any { it.key == item.key }) return@edit
            prefs[shortcutItemsKey] = ShortcutCodec.encode(current + item)
        }
    }

    /** 管理页拖动排序后整体写回，只保留当前已存在的快捷项，避免误写入脏数据 */
    suspend fun setShortcutOrder(items: List<ShortcutItem>) {
        context.assistantDataStore.edit { prefs ->
            val current = ShortcutCodec.decode(prefs[shortcutItemsKey])
            val allowedKeys = current.map { it.key }.toSet()
            val ordered = items
                .filter { it.key in allowedKeys }
                .distinctBy { it.key }
                .take(MAX_SHORTCUT_COUNT)
            prefs[shortcutItemsKey] = ShortcutCodec.encode(ordered)
        }
    }

    /** 从菜单移除快捷项，菜单和设置页都通过这条流同步 */
    suspend fun removeShortcut(item: ShortcutItem) = removeShortcuts(listOf(item))

    /** 批量移除失效快捷项，单次写入避免多次更新 DataStore */
    suspend fun removeShortcuts(items: Collection<ShortcutItem>) {
        if (items.isEmpty()) return
        val removedKeys = items.map { it.key }.toSet()
        context.assistantDataStore.edit { prefs ->
            val current = ShortcutCodec.decode(prefs[shortcutItemsKey])
            val remaining = current.filterNot { it.key in removedKeys }
            if (remaining.size != current.size) {
                prefs[shortcutItemsKey] = ShortcutCodec.encode(remaining)
            }
        }
    }
}
