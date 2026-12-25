package com.fengshen.assistant.app

import android.app.Application

/**
 * 应用入口：初始化手写依赖容器。
 * 依赖规模小，不引入 Hilt/Koin，避免额外注解处理和构建开销。
 */
class AssistantApp : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
    }
}
