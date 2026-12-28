package com.fengshen.assistant.core

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import com.fengshen.assistant.R

/** 可加入快捷菜单的桌面应用，图标在 IO 线程加载后回主线程展示 */
data class LaunchableApp(
    val packageName: String,
    val activityName: String,
    val label: String,
    val icon: Drawable,
)

/**
 * 枚举系统可启动应用；风神助手本身也作为普通应用可选，方便从菜单直接回到首页。
 * 调用方应放在 IO 线程执行，避免应用较多时卡住页面。
 */
fun loadLaunchableApps(context: Context): List<LaunchableApp> {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val resolved = pm.queryIntentActivities(intent, 0).orEmpty()
    val iconSize = context.resources.getDimensionPixelSize(R.dimen.shortcut_icon)
    return resolved.mapNotNull { resolveInfo ->
        val activityInfo = resolveInfo.activityInfo ?: return@mapNotNull null
        val label = (runCatching { resolveInfo.loadLabel(pm) }.getOrNull() ?: activityInfo.name).toString()
        val icon = scaleAppIcon(
            context = context,
            drawable = runCatching { resolveInfo.loadIcon(pm) }.getOrNull(),
            sizePx = iconSize,
        ) ?: return@mapNotNull null
        LaunchableApp(
            packageName = activityInfo.packageName,
            activityName = activityInfo.name,
            label = label,
            icon = icon,
        )
    }.distinctBy { it.packageName + "/" + it.activityName }
        .sortedBy { it.label.lowercase() }
}
