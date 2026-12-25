package com.fengshen.assistant.core

/** 悬浮球直径范围，按 dp 保存并在窗口层换算像素 */
const val MIN_FLOAT_BALL_SIZE_DP = 56
const val MAX_FLOAT_BALL_SIZE_DP = 112
const val DEFAULT_FLOAT_BALL_SIZE_DP = 80

fun coerceFloatBallSize(sizeDp: Int): Int =
    sizeDp.coerceIn(MIN_FLOAT_BALL_SIZE_DP, MAX_FLOAT_BALL_SIZE_DP)
