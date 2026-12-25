package com.fengshen.assistant.feature.floatball

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import com.fengshen.assistant.R
import com.fengshen.assistant.core.FloatBallPosition
import com.fengshen.assistant.core.FloatBallStyle
import com.fengshen.assistant.device.HaohanSpecs
import com.fengshen.assistant.feature.settings.SettingsActivity
import kotlin.math.hypot

/**
 * 悬浮球窗口：API 30 必须使用 TYPE_APPLICATION_OVERLAY，旧悬浮窗类型会被拒绝。
 * 支持拖动、松手吸边、位置持久化、样式切换和单击展开快捷菜单；
 * 坐标以屏幕左上角为原点，底部始终避让原车 HvacBar。
 */
class FloatBallWindow(
    private val context: Context,
    private val onPositionChanged: (FloatBallPosition) -> Unit,
) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val sizePx = context.resources.getDimensionPixelSize(R.dimen.float_ball_size)
    private val marginPx = context.resources.getDimensionPixelSize(R.dimen.float_ball_margin)

    // 皓瀚车机底部 HvacBar 高度，单位像素，不能按普通手机 dp 处理
    private val bottomInset = HaohanSpecs.BOTTOM_BAR_HEIGHT_PX

    private var view: FloatBallView? = null
    private var style = FloatBallStyle.IOS
    private var screenWidth = 0
    private var screenHeight = 0

    private val menu = FloatBallMenu(
        context = context,
        onSettings = { openSettings() },
    )

    /** 样式变化可能发生在悬浮球显示前后，先记录，创建视图时再应用 */
    fun setStyle(style: FloatBallStyle) {
        this.style = style
        view?.setStyle(style)
    }

    fun show(savedPosition: FloatBallPosition?) {
        // 已有窗口时不重复创建，防止服务重启时叠加多个悬浮球
        if (view != null) return
        val bounds = windowManager.currentWindowMetrics.bounds
        screenWidth = bounds.width()
        screenHeight = bounds.height()
        val maxX = (screenWidth - sizePx).coerceAtLeast(0)
        val maxY = (screenHeight - bottomInset - sizePx).coerceAtLeast(0)
        val defaultX = (screenWidth - sizePx - marginPx).coerceAtLeast(0)
        val defaultY = (screenHeight - bottomInset - sizePx - marginPx).coerceAtLeast(0)
        // 优先恢复保存位置，但必须裁剪回当前屏幕和 HvacBar 以上，避免换分辨率后飞出屏幕
        val initialX = savedPosition?.x?.coerceIn(0, maxX) ?: defaultX
        val initialY = savedPosition?.y?.coerceIn(0, maxY) ?: defaultY

        // 不抢焦点，避免影响原车交互；LAYOUT_IN_SCREEN 保证坐标按整屏计算
        val layoutParams = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initialX
            y = initialY
        }
        val ball = FloatBallView(context).apply {
            setStyle(style)
            contentDescription = context.getString(R.string.float_ball_title)
            setOnClickListener { toggleMenu(this, layoutParams) }
        }
        applyDrag(ball, layoutParams, maxX, maxY)
        runCatching { windowManager.addView(ball, layoutParams) }
            .onSuccess { view = ball }
            .onFailure { Log.w(TAG, "add float ball failed", it) }
    }

    /** 先关菜单再移除悬浮球，避免遮罩残留在窗口管理器 */
    fun hide() {
        menu.hide()
        val ball = view ?: return
        view = null
        runCatching { windowManager.removeView(ball) }
            .onFailure { Log.w(TAG, "remove float ball failed", it) }
    }

    private fun toggleMenu(ball: FloatBallView, layoutParams: WindowManager.LayoutParams) {
        if (menu.isShowing) {
            menu.hide()
        } else {
            menu.show(
                anchorX = layoutParams.x,
                anchorY = layoutParams.y,
                anchorSize = sizePx,
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                bottomInset = bottomInset,
            )
        }
    }

    private fun applyDrag(
        ball: FloatBallView,
        layoutParams: WindowManager.LayoutParams,
        maxX: Int,
        maxY: Int,
    ) {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var dragging = false

        ball.setOnTouchListener { target, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = layoutParams.x
                    startY = layoutParams.y
                    dragging = false
                    // 按下缩放反馈，松开后恢复
                    target.animate().scaleX(0.94f).scaleY(0.94f).setDuration(80).start()
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    // 用 touchSlop 区分点击和拖动，防止手指轻微抖动被误判
                    if (!dragging && hypot(dx, dy) > touchSlop) {
                        dragging = true
                        menu.hide()
                    }
                    if (dragging) {
                        // 以按下时的坐标计算偏移，避免累计误差；实时裁剪到安全区
                        layoutParams.x = (startX + dx.toInt()).coerceIn(0, maxX)
                        layoutParams.y = (startY + dy.toInt()).coerceIn(0, maxY)
                        windowManager.updateViewLayout(target, layoutParams)
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    target.animate().scaleX(1f).scaleY(1f).setDuration(80).start()
                    if (!dragging) {
                        target.performClick()
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        snapToEdge(target, layoutParams, maxX)
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun snapToEdge(ball: View, layoutParams: WindowManager.LayoutParams, maxX: Int) {
        val targetX = if (layoutParams.x + sizePx / 2 < screenWidth / 2) 0 else maxX
        // 先持久化目标位置再执行动画；动画只负责视觉，落点以保存值为准
        onPositionChanged(FloatBallPosition(targetX, layoutParams.y))
        ValueAnimator.ofInt(layoutParams.x, targetX).apply {
            duration = 150
            addUpdateListener { animator ->
                layoutParams.x = animator.animatedValue as Int
                runCatching { windowManager.updateViewLayout(ball, layoutParams) }
            }
            start()
        }
    }

    private fun openSettings() {
        // 从 Service 上下文启动 Activity 必须带 NEW_TASK，CLEAR_TOP 复用已打开的设置页
        val intent = Intent(context, SettingsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        context.startActivity(intent)
    }

    private companion object {
        const val TAG = "FloatBallWindow"
    }
}
