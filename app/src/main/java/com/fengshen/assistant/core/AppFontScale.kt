package com.fengshen.assistant.core

import android.content.Context
import android.content.res.Configuration
import androidx.appcompat.app.AppCompatActivity

/** 应用内字体大小档位，不跟随系统字体缩放 */
enum class AppFontScale(val storageKey: String, val scale: Float) {
    SMALL("small", 0.90f),
    STANDARD("standard", 1.00f),
    LARGE("large", 1.15f);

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
 * 所有页面的基类：创建前按应用配置包装字体缩放，
 * 从设置页返回时检测到档位变化再重建当前页。
 */
abstract class BaseActivity : AppCompatActivity() {
    private var appliedFontScale = AppFontScale.STANDARD

    override fun attachBaseContext(newBase: Context) {
        val fontScale = AppFontScaleRuntime.current
        appliedFontScale = fontScale
        super.attachBaseContext(newBase.withAppFontScale(fontScale))
    }

    override fun onResume() {
        super.onResume()
        if (AppFontScaleRuntime.current != appliedFontScale) {
            appliedFontScale = AppFontScaleRuntime.current
            recreate()
        }
    }
}
