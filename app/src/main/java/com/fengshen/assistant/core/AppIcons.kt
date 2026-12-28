package com.fengshen.assistant.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable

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
