package com.fengshen.assistant.feature.floatball

import android.content.Context
import com.fengshen.assistant.core.AppTheme
import com.fengshen.assistant.core.FloatBallPosition
import com.fengshen.assistant.core.Module
import com.fengshen.assistant.core.PermissionFlow
import com.fengshen.assistant.core.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 悬浮球功能模块，负责悬浮球窗口的生命周期、样式、位置和菜单快捷项同步。
 * 自身设置页可见时隐藏球，离开后按保存位置恢复，避免悬浮球压住设置项。
 */
class FloatBallModule(
    private val context: Context,
    private val settingsStore: SettingsStore,
    private val appPageVisible: StateFlow<Boolean>,
) : Module {
    override val id: String = "floatball"
    override val enabled: Flow<Boolean> = settingsStore.floatBallEnabled

    // 模块自有协程：onStart 不能阻塞服务主线程，读取位置和监听样式都是挂起操作
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var startJob: Job? = null
    private var styleJob: Job? = null
    private var sizeJob: Job? = null
    private var themeJob: Job? = null
    private var shortcutsJob: Job? = null
    private var savedPosition: FloatBallPosition? = null

    private val window = FloatBallWindow(
        context = context,
        onPositionChanged = { position ->
            savedPosition = position
            scope.launch { settingsStore.saveFloatBallPosition(position) }
        },
    )

    override fun onStart() {
        cancelJobs()
        styleJob = scope.launch {
            settingsStore.floatBallStyle.collect { style -> window.setStyle(style) }
        }
        sizeJob = scope.launch {
            settingsStore.floatBallSize.collect { sizeDp -> window.setBallSizeDp(sizeDp) }
        }
        themeJob = scope.launch {
            settingsStore.appTheme.collect { theme -> window.setDarkTheme(theme == AppTheme.DARK) }
        }
        shortcutsJob = scope.launch {
            settingsStore.shortcutItems.collect { items -> window.setShortcuts(items) }
        }
        startJob = scope.launch {
            // 位置按屏幕像素保存；换分辨率后由窗口按当前屏幕重新裁剪
            savedPosition = settingsStore.floatBallPosition.first()
            // 首次显示前先取一次主题和大小，避免菜单以默认主题闪一下
            window.setDarkTheme(settingsStore.appTheme.first() == AppTheme.DARK)
            window.setBallSizeDp(settingsStore.floatBallSize.first())
            appPageVisible.collect { pageVisible ->
                if (pageVisible || !PermissionFlow.canDrawOverlays(context)) {
                    window.hide()
                } else {
                    window.show(savedPosition)
                }
            }
        }
    }

    /** 取消协程并移除悬浮球和菜单，保证重复调用安全 */
    override fun onStop() {
        cancelJobs()
        window.hide()
    }

    private fun cancelJobs() {
        startJob?.cancel()
        styleJob?.cancel()
        sizeJob?.cancel()
        themeJob?.cancel()
        shortcutsJob?.cancel()
        startJob = null
        styleJob = null
        sizeJob = null
        themeJob = null
        shortcutsJob = null
    }
}
