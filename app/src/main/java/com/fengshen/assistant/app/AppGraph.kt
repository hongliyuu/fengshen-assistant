package com.fengshen.assistant.app

import android.app.Application
import com.fengshen.assistant.core.Module
import com.fengshen.assistant.core.SettingsStore
import com.fengshen.assistant.feature.floatball.FloatBallModule

/**
 * 手写依赖容器，由 AssistantApp 持有。
 * 模块列表是功能注册的唯一入口，后续新增功能也在这里按平级方式注册。
 */
class AppGraph(val application: Application) {
    // UI、开机广播和前台服务共用同一份 DataStore
    val settingsStore = SettingsStore(application)

    val modules: List<Module> = listOf(
        FloatBallModule(application, settingsStore),
    )
}
