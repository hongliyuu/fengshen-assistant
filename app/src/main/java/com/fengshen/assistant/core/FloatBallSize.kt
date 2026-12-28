package com.fengshen.assistant.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 悬浮球直径范围，按 dp 保存并在窗口层换算像素 */
const val MIN_FLOAT_BALL_SIZE_DP = 56
const val MAX_FLOAT_BALL_SIZE_DP = 112
const val DEFAULT_FLOAT_BALL_SIZE_DP = 80

fun coerceFloatBallSize(sizeDp: Int): Int =
    sizeDp.coerceIn(MIN_FLOAT_BALL_SIZE_DP, MAX_FLOAT_BALL_SIZE_DP)

/** 设置页拖动滑块时的进程内预览值，避免拖动过程反复写 DataStore */
object FloatBallSizePreview {
    private val _sizeDp = MutableStateFlow<Int?>(null)
    val sizeDp: StateFlow<Int?> = _sizeDp.asStateFlow()

    fun set(sizeDp: Int) {
        _sizeDp.value = coerceFloatBallSize(sizeDp)
    }

    fun clear() {
        _sizeDp.value = null
    }
}
