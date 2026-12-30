package com.fengshen.assistant.app

import android.app.Application
import android.content.ComponentCallbacks2
import android.util.Log
import androidx.appcompat.app.AppCompatDelegate
import com.fengshen.assistant.core.AppFontScaleRuntime
import com.fengshen.assistant.core.AppTheme
import com.fengshen.assistant.core.cleanupInvalidShortcuts
import com.fengshen.assistant.core.clearAppIconCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
        // 主题和字体档位在首个 Activity 创建前同步读取，避免启动时先闪错误样式
        val (theme, fontScale) = runBlocking {
            val savedTheme = graph.settingsStore.appTheme.first()
            val savedFontScale = graph.settingsStore.appFontScale.first()
            savedTheme to savedFontScale
        }
        AppFontScaleRuntime.current = fontScale
        AppCompatDelegate.setDefaultNightMode(
            if (theme == AppTheme.DARK) {
                AppCompatDelegate.MODE_NIGHT_YES
            } else {
                AppCompatDelegate.MODE_NIGHT_NO
            },
        )
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                cleanupInvalidShortcuts(this@AssistantApp, graph.settingsStore)
            } catch (error: Exception) {
                Log.w(TAG, "cleanup invalid shortcuts failed", error)
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            clearAppIconCache()
        }
    }

    private companion object {
        const val TAG = "AssistantApp"
    }
}
