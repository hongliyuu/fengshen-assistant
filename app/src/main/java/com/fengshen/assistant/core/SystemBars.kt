package com.fengshen.assistant.core

import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.fengshen.assistant.R

/**
 * 主题由应用内配置后，浅色模式必须同步把状态栏、导航栏图标切成深色，否则在浅底上看不清。
 * 主题切换不再重建 Activity，窗口背景和系统栏颜色需要按新资源重新写入，避免保留旧主题颜色。
 */
fun AppCompatActivity.applyAppThemeSystemBars() {
    val background = ContextCompat.getColor(this, R.color.background)
    window.setBackgroundDrawable(ColorDrawable(background))
    window.statusBarColor = background
    window.navigationBarColor = background

    val light = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_NO
    WindowCompat.getInsetsController(window, window.decorView).apply {
        isAppearanceLightStatusBars = light
        isAppearanceLightNavigationBars = light
    }
}
