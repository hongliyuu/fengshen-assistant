package com.fengshen.assistant.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache

private const val MAX_CACHED_ICONS = 128

private val appIconCache = object : LruCache<String, Drawable>(MAX_CACHED_ICONS) {}

/**
 * 应用列表会一次性加载大量图标；按实际显示尺寸重绘成小位图，
 * 避免把每个应用的高分辨率原始图标都留在内存里。
 */
fun scaleAppIcon(context: Context, drawable: Drawable?, sizePx: Int): Drawable? {
    if (drawable == null) return null
    val size = sizePx.coerceAtLeast(1)
    return runCatching {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        BitmapDrawable(context.resources, bitmap)
    }.getOrNull()
}

/** 列表只懒加载可见项图标，并按包名缓存缩放后的小图，避免反复解码系统应用的大图标 */
fun loadApplicationIcon(context: Context, packageName: String, sizePx: Int): Drawable? {
    val key = "app:$packageName:$sizePx"
    appIconCache.get(key)?.let { return it }
    val pm = context.packageManager
    val drawable = runCatching { pm.getApplicationInfo(packageName, 0).loadIcon(pm) }.getOrNull()
        ?: return null
    val scaled = scaleAppIcon(context, drawable, sizePx) ?: return null
    appIconCache.put(key, scaled)
    return scaled
}

fun clearAppIconCache() {
    appIconCache.evictAll()
}
