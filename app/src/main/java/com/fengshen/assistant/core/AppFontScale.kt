package com.fengshen.assistant.core

import android.content.Context
import android.content.res.Configuration
import androidx.appcompat.app.AppCompatActivity

/** 应用内字体大小档位，不跟随系统字体缩放 */
enum class AppFontScale(val storageKey: String, val scale: Float) {
    SMALL("small", 0.95f),
    STANDARD("standard", 1.10f),
    LARGE("large", 1.25f),
    EXTRA_LARGE("extra_large", 1.45f);

    companion object {
        fun fromKey(key: String?): AppFontScale =
            entries.firstOrNull { it.storageKey == key } ?: STANDARD
    }
}

/** 启动时从 DataStore 同步读取一次，供 Activity 和悬浮窗在创建前应用 */
object AppFontScaleRuntime {
    @Volatile
    var current: AppFontScale = AppFontScale.STANDARD
}

fun Context.withAppFontScale(fontScale: AppFontScale): Context {
    val config = Configuration(resources.configuration)
    config.fontScale = fontScale.scale
    return createConfigurationContext(config)
}

/**
 * 所有页面的基类：创建前按应用配置包装字体缩放。
 * 档位切换采用原地更新资源配置并重新填充当前页，不重建 Activity，避免重建瞬间黑屏。
 */
abstract class BaseActivity : AppCompatActivity() {
    private var appliedFontScale = AppFontScale.STANDARD

    override fun attachBaseContext(newBase: Context) {
        val fontScale = AppFontScaleRuntime.current
        appliedFontScale = fontScale
        super.attachBaseContext(newBase.withAppFontScale(fontScale))
    }

    /** 设置页切换字体档位时调用：同步运行态与当前页资源，由子类刷新页面内容 */
    fun applyAppFontScale(fontScale: AppFontScale) {
        if (appliedFontScale == fontScale) return
        AppFontScaleRuntime.current = fontScale
        appliedFontScale = fontScale
        updateResourcesFontScale(fontScale)
        onAppFontScaleChanged()
    }

    override fun onStart() {
        val runtimeScale = AppFontScaleRuntime.current
        if (runtimeScale != appliedFontScale) {
            appliedFontScale = runtimeScale
            updateResourcesFontScale(runtimeScale)
            onAppFontScaleChanged()
        }
        super.onStart()
    }

    private fun updateResourcesFontScale(fontScale: AppFontScale) {
        val config = Configuration(resources.configuration)
        config.fontScale = fontScale.scale
        @Suppress("DEPRECATION")
        resources.updateConfiguration(config, resources.displayMetrics)
    }

    /** 底层页面回到前台前按新字体档位重新填充内容；子页面直接刷新当前页 */
    protected open fun onAppFontScaleChanged() {
        recreate()
    }
}
