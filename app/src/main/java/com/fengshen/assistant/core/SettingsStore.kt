package com.fengshen.assistant.core

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

// DataStore 进程内单例委托，避免多处各自创建实例同时写同一文件
private val Context.assistantDataStore: DataStore<Preferences> by preferencesDataStore(name = "assistant")

/** 悬浮球左上角像素坐标，保存前已按屏幕和底部 HvacBar 裁剪 */
data class FloatBallPosition(val x: Int, val y: Int)

/**
 * 设置存储，作为 UI、BootReceiver 和 AssistantService 共用的唯一数据源。
 * 只负责持久化，不持有运行态。
 */
class SettingsStore(private val context: Context) {
    private val floatBallEnabledKey = booleanPreferencesKey("float_ball_enabled")
    private val floatBallXKey = intPreferencesKey("float_ball_x")
    private val floatBallYKey = intPreferencesKey("float_ball_y")
    private val floatBallStyleKey = stringPreferencesKey("float_ball_style")

    // 首次启动没有值时默认关闭，避免未配置就弹悬浮球
    val floatBallEnabled: Flow<Boolean> = context.assistantDataStore.data
        // 文件损坏时回退空配置，而不是让整个设置页和服务崩溃
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { prefs -> prefs[floatBallEnabledKey] ?: false }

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

    /** 写入后由 AssistantService 监听 enabled 流完成实际启停 */
    suspend fun setFloatBallEnabled(enabled: Boolean) {
        context.assistantDataStore.edit { prefs ->
            prefs[floatBallEnabledKey] = enabled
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
}
