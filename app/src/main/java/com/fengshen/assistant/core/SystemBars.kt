package com.fengshen.assistant.core

import android.content.res.Configuration
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat

/** 主题由应用内配置后，浅色模式必须同步把状态栏、导航栏图标切成深色，否则在浅底上看不清 */
fun AppCompatActivity.applyAppThemeSystemBars() {
    val light = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_NO
    WindowCompat.getInsetsController(window, window.decorView).apply {
        isAppearanceLightStatusBars = light
        isAppearanceLightNavigationBars = light
    }
}
