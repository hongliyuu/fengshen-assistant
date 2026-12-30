package com.fengshen.assistant.feature.floatball

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.Toast
import com.fengshen.assistant.R
import com.fengshen.assistant.app.AssistantAccessibilityService
import com.fengshen.assistant.core.AppFontScale
import com.fengshen.assistant.core.DEFAULT_FLOAT_BALL_ALPHA_PERCENT
import com.fengshen.assistant.core.DEFAULT_FLOAT_BALL_SIZE_DP
import com.fengshen.assistant.core.FloatBallPosition
import com.fengshen.assistant.core.FloatBallStyle
import com.fengshen.assistant.core.PermissionFlow
import com.fengshen.assistant.core.coerceFloatBallAlpha
import com.fengshen.assistant.core.coerceFloatBallSize
import com.fengshen.assistant.core.ShortcutItem
import com.fengshen.assistant.feature.home.HomeActivity
import com.fengshen.assistant.core.SystemSettingEntry
import kotlin.math.hypot

/**
 * 悬浮球窗口：API 30 必须使用 TYPE_APPLICATION_OVERLAY。
 * 手势状态机只保留单击展开面板和拖动吸边；拖动在位移超过车机容差后开始，
 * 取消和多指不触发点击，避免误触。纵向始终固定在原车状态栏与 HvacBar 之间。
 */
class FloatBallWindow(
    private val context: Context,
    private val onPositionChanged: (FloatBallPosition) -> Unit,
    onInvalidShortcuts: (List<ShortcutItem>) -> Unit,
) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val marginPx = context.resources.getDimensionPixelSize(R.dimen.float_ball_margin)
    private var ballSizePx = dpToPx(DEFAULT_FLOAT_BALL_SIZE_DP)
    private var ballAlpha = DEFAULT_FLOAT_BALL_ALPHA_PERCENT / 100f

    // 车机触控比手机更抖，拖动阈值取系统和 20dp 中的较大值
    private val dragSlopPx = maxOf(
        ViewConfiguration.get(context).scaledTouchSlop,
        context.resources.getDimensionPixelSize(R.dimen.touch_slop_drag),
    )
    private var topInset = 0
    private var bottomInset = 0

    private var view: FloatBallView? = null
    private var style = FloatBallStyle.IOS
    private var screenWidth = 0
    private var screenHeight = 0
    private var lastMenuToggleAt = 0L

    private val menu = FloatBallMenu(
        context = context,
        onOpenShortcut = { item -> openShortcut(item) },
        onInvalidShortcuts = onInvalidShortcuts,
        onOpenSettings = { openSettings() },
        onGoHome = { goHome() },
        onGoBack = { goBack() },
    )

    init {
        AssistantAccessibilityService.setExternalWindowChangedListener {
            if (menu.isShowing) menu.hide()
        }
    }

    /** 样式变化可能发生在悬浮球显示前后，先记录，创建视图时再应用 */
    fun setStyle(style: FloatBallStyle) {
        this.style = style
        view?.setStyle(style)
    }

    /** 菜单主题跟随应用设置；悬浮窗不会自动收到 Activity 的昼夜资源变化 */
    fun setDarkTheme(dark: Boolean) {
        menu.setDarkTheme(dark)
    }

    /** 菜单字体跟随应用内字体档位 */
    fun setFontScale(fontScale: AppFontScale) {
        menu.setFontScale(fontScale)
    }

    /** 调整圆点直径，显示中立即更新窗口尺寸并吸附回原来的左右边缘 */
    fun setBallSizeDp(sizeDp: Int) {
        val newSize = dpToPx(coerceFloatBallSize(sizeDp))
        if (newSize == ballSizePx) return
        val oldSize = ballSizePx
        ballSizePx = newSize
        val ball = view ?: return
        val layoutParams = ball.layoutParams as? WindowManager.LayoutParams ?: return
        val maxX = currentMaxX()
        val maxY = currentMaxY()
        val snapRight = screenWidth > 0 && layoutParams.x + oldSize / 2 >= screenWidth / 2
        val targetX = if (snapRight) maxX else 0
        val targetY = layoutParams.y.coerceIn(topInset, maxY)
        layoutParams.width = ballSizePx
        layoutParams.height = ballSizePx
        layoutParams.x = targetX
        layoutParams.y = targetY
        runCatching { windowManager.updateViewLayout(ball, layoutParams) }
    }

    /** 调整悬浮球整体透明度，显示中立即生效 */
    fun setBallAlphaPercent(percent: Int) {
        val newAlpha = coerceFloatBallAlpha(percent) / 100f
        if (newAlpha == ballAlpha) return
        ballAlpha = newAlpha
        view?.alpha = ballAlpha
    }

    private fun dpToPx(dp: Int): Int = (dp * context.resources.displayMetrics.density).toInt()

    private fun currentMaxX(): Int = (screenWidth - ballSizePx).coerceAtLeast(0)

    private fun currentMaxY(): Int = (screenHeight - bottomInset - ballSizePx).coerceAtLeast(topInset)

    /** 快捷项由模块监听 DataStore 后推给菜单，菜单打开和添加页都使用同一份列表 */
    fun setShortcuts(items: List<ShortcutItem>) {
        menu.updateShortcuts(items)
    }

    fun show(savedPosition: FloatBallPosition?) {
        // 已有窗口时不重复创建，防止服务重启时叠加多个悬浮球
        if (view != null) return
        val metrics = windowManager.currentWindowMetrics
        val bounds = metrics.bounds
        screenWidth = bounds.width()
        screenHeight = bounds.height()
        // 状态栏和 HvacBar 都由系统作为 Insets 暴露，按真实系统栏动态避让
        topInset = metrics.windowInsets
            .getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top
        bottomInset = metrics.windowInsets
            .getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom
        val maxX = currentMaxX()
        val maxY = currentMaxY()
        val defaultX = (screenWidth - ballSizePx - marginPx).coerceAtLeast(0)
        val defaultY = (screenHeight - bottomInset - ballSizePx - marginPx).coerceAtLeast(topInset)
        // 优先恢复保存位置，但必须裁剪回状态栏与 HvacBar 之间，避免换分辨率或改大小后越界
        val initialX = if (savedPosition != null) {
            val snapRight = savedPosition.x + ballSizePx / 2 >= screenWidth / 2
            if (snapRight) maxX else 0
        } else {
            defaultX
        }
        val initialY = savedPosition?.y?.coerceIn(topInset, maxY) ?: defaultY

        // 先挂载常驻菜单遮罩，再把悬浮球加在它上层，后续开关菜单无需移除重加悬浮球
        menu.attach(screenHeight, bottomInset)
        // 不抢焦点，避免影响原车交互；LAYOUT_IN_SCREEN 保证坐标按整屏计算
        val layoutParams = WindowManager.LayoutParams(
            ballSizePx,
            ballSizePx,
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
            alpha = ballAlpha
            contentDescription = context.getString(R.string.float_ball_title)
        }
        applyDrag(ball, layoutParams)
        runCatching { windowManager.addView(ball, layoutParams) }
            .onSuccess { view = ball }
            .onFailure {
                menu.detach()
                Log.w(TAG, "add float ball failed", it)
            }
    }

    /** 模块关闭或服务停止时先关菜单再移除遮罩与悬浮球 */
    fun hide() {
        menu.hide()
        menu.detach()
        val ball = view ?: return
        view = null
        runCatching { windowManager.removeView(ball) }
            .onFailure { Log.w(TAG, "remove float ball failed", it) }
    }

    private fun applyDrag(
        ball: FloatBallView,
        layoutParams: WindowManager.LayoutParams,
    ) {
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        var cancelled = false

        ball.setOnTouchListener { target, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = layoutParams.x
                    startY = layoutParams.y
                    dragging = false
                    cancelled = false
                    target.animate().cancel()
                    target.animate().scaleX(0.94f).scaleY(0.94f).setDuration(80).start()
                    true
                }

                MotionEvent.ACTION_POINTER_DOWN -> {
                    // 第二根手指按下视为取消本次操作，不移动也不触发菜单
                    cancelGesture(target, layoutParams, startX, startY, dragging)
                    dragging = false
                    cancelled = true
                    true
                }

                MotionEvent.ACTION_POINTER_UP -> true

                MotionEvent.ACTION_MOVE -> {
                    if (cancelled) return@setOnTouchListener true
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && hypot(dx, dy) > dragSlopPx) {
                        dragging = true
                        menu.hide()
                    }
                    if (dragging) {
                        // 以按下时的坐标计算偏移，避免累计误差；每次移动按当前圆点尺寸实时裁剪
                        layoutParams.x = (startX + dx.toInt()).coerceIn(0, currentMaxX())
                        layoutParams.y = (startY + dy.toInt()).coerceIn(topInset, currentMaxY())
                        runCatching { windowManager.updateViewLayout(target, layoutParams) }
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    target.animate().cancel()
                    target.animate().scaleX(1f).scaleY(1f).setDuration(80).start()
                    if (cancelled) {
                        cancelled = false
                        return@setOnTouchListener true
                    }
                    if (dragging) {
                        dragging = false
                        snapToEdge(target, layoutParams)
                    } else {
                        openMenu()
                    }
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    cancelGesture(target, layoutParams, startX, startY, dragging)
                    dragging = false
                    cancelled = true
                    true
                }

                else -> false
            }
        }
    }

    private fun cancelGesture(
        target: View,
        layoutParams: WindowManager.LayoutParams,
        startX: Int,
        startY: Int,
        dragging: Boolean,
    ) {
        target.animate().cancel()
        target.animate().scaleX(1f).scaleY(1f).setDuration(80).start()
        if (dragging) {
            layoutParams.x = startX
            layoutParams.y = startY
            runCatching { windowManager.updateViewLayout(target, layoutParams) }
        }
    }

    private fun openMenu() {
        val now = SystemClock.uptimeMillis()
        if (now - lastMenuToggleAt < MENU_TOGGLE_DEBOUNCE_MS) return
        lastMenuToggleAt = now
        if (menu.isShowing) {
            menu.hide()
        } else {
            menu.show()
        }
    }

    private fun snapToEdge(ball: View, layoutParams: WindowManager.LayoutParams) {
        val maxX = currentMaxX()
        val targetX = if (layoutParams.x + ballSizePx / 2 < screenWidth / 2) 0 else maxX
        // 先持久化目标位置再执行动画；动画只负责视觉，落点以保存值为准
        onPositionChanged(FloatBallPosition(targetX, layoutParams.y))
        ValueAnimator.ofInt(layoutParams.x, targetX).apply {
            duration = 180
            interpolator = DecelerateInterpolator()
            addUpdateListener { animator ->
                layoutParams.x = animator.animatedValue as Int
                runCatching { windowManager.updateViewLayout(ball, layoutParams) }
            }
            start()
        }
    }

    private fun openShortcut(item: ShortcutItem) {
        val intent = when (item) {
            is ShortcutItem.App -> Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(item.packageName, item.activityName)

            is ShortcutItem.SystemSetting -> SystemSettingEntry.fromId(item.id)
                ?.let { Intent(it.action) }
        }
        if (intent == null) {
            Toast.makeText(context, R.string.shortcut_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        runCatching { context.startActivity(intent) }
            .onFailure {
                // 车机可能裁剪个别设置页，系统设置类入口退回设置首页
                if (item is ShortcutItem.SystemSetting && item.id != SystemSettingEntry.HOME.id) {
                    val fallback = Intent(Settings.ACTION_SETTINGS).addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED,
                    )
                    runCatching { context.startActivity(fallback) }
                        .onFailure { Toast.makeText(context, R.string.shortcut_unavailable, Toast.LENGTH_SHORT).show() }
                } else {
                    Toast.makeText(context, R.string.shortcut_unavailable, Toast.LENGTH_SHORT).show()
                }
            }
    }

    private fun openSettings() {
        // 先进入应用首页再由首页打开悬浮球设置，保证返回键回到功能宫格而不是直接退出
        val intent = Intent(context, HomeActivity::class.java)
            .putExtra(HomeActivity.EXTRA_OPEN_FLOAT_BALL_SETTINGS, true)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
        runCatching { context.startActivity(intent) }
            .onFailure { Toast.makeText(context, R.string.shortcut_unavailable, Toast.LENGTH_SHORT).show() }
    }

    /** 主页只要 HOME Intent，不需要无障碍或 root；启动时依赖已有悬浮窗权限豁免后台限制 */
    private fun goHome() {
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        runCatching { context.startActivity(intent) }
            .onFailure { Toast.makeText(context, R.string.shortcut_unavailable, Toast.LENGTH_SHORT).show() }
    }

    /** 返回依赖已开启的无障碍服务；未开启时只提示，不再跳转不存在的系统设置页 */
    private fun goBack() {
        if (PermissionFlow.isAccessibilityEnabled(context) && AssistantAccessibilityService.performBack()) {
            return
        }
        Toast.makeText(context, R.string.accessibility_required, Toast.LENGTH_SHORT).show()
    }

    private companion object {
        const val TAG = "FloatBallWindow"
        const val MENU_TOGGLE_DEBOUNCE_MS = 150L
    }
}
