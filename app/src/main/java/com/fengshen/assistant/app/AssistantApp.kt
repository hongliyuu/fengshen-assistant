package com.fengshen.assistant.app

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import com.fengshen.assistant.core.AppTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * 应用入口：初始化手写依赖容器并应用用户配置的主题。
 * 依赖规模小，不引入 Hilt/Koin，避免额外注解处理和构建开销。
 */
class AssistantApp : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
        // 主题在首个 Activity 创建前同步读取并写入 AppCompat 全局模式，避免启动时先闪错误主题
        val theme = runBlocking { graph.settingsStore.appTheme.first() }
        AppCompatDelegate.setDefaultNightMode(
            if (theme == AppTheme.DARK) {
                AppCompatDelegate.MODE_NIGHT_YES
            } else {
                AppCompatDelegate.MODE_NIGHT_NO
            },
        )
    }
}
