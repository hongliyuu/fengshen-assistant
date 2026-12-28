package com.fengshen.assistant.device

/**
 * 皓瀚车机固定参数，来自实机与 OTA 分析结论。
 * 屏幕规格由资源目录按 1440×1920 / density 160 承载，这里只保留代码需要避让的像素值。
 */
object HaohanSpecs {
    /** 原车 DFSystemUI 状态栏高度，悬浮球顶部需要避让 */
    const val TOP_BAR_HEIGHT_PX = 80

    /** 原车 DFSystemUI HvacBar 高度，悬浮球和菜单底部都要避让 */
    const val BOTTOM_BAR_HEIGHT_PX = 180
}
