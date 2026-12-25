package com.fengshen.assistant.app

import android.app.Application
import com.fengshen.assistant.core.Module
import com.fengshen.assistant.core.SettingsStore
import com.fengshen.assistant.feature.floatball.FloatBallModule
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 手写依赖容器，由 AssistantApp 持有。
 * 模块列表是功能注册的唯一入口，后续新增功能也在这里按平级方式注册。
 */
class AppGraph(val application: Application) {
    // UI、开机广播和前台服务共用同一份 DataStore
    val settingsStore = SettingsStore(application)

    private val _appPageVisible = MutableStateFlow(false)

    /** 自身页面是否在前台；有页面切换时用计数避免旧页面 onStop 覆盖新页面 onStart */
    val appPageVisible: StateFlow<Boolean> = _appPageVisible
    private var visiblePageCount = 0

    /** 页面 onStart 登记，主线程调用 */
    fun onAppPageStarted() {
        visiblePageCount += 1
        _appPageVisible.value = visiblePageCount > 0
    }

    /** 页面 onStop 注销；计数归零才恢复悬浮球 */
    fun onAppPageStopped() {
        visiblePageCount = (visiblePageCount - 1).coerceAtLeast(0)
        _appPageVisible.value = visiblePageCount > 0
    }

    val modules: List<Module> = listOf(
        FloatBallModule(application, settingsStore, appPageVisible),
    )
}
