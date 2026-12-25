package com.fengshen.assistant.feature.floatball

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import com.fengshen.assistant.R
import com.fengshen.assistant.databinding.ItemFloatMenuBinding

/**
 * 悬浮球快捷菜单。
 * 采用全屏透明遮罩加菜单卡片：遮罩负责点击外部关闭；
 * 菜单窗口不抢焦点，高度排除底部 HvacBar，打开时仍可操作原车底栏。
 */
class FloatBallMenu(
    context: Context,
    private val onSettings: () -> Unit,
) {
    private val appContext = context

    // 悬浮窗从 Service 启动，必须指定应用主题，否则 Material 组件样式无法解析
    private val themedContext = ContextThemeWrapper(context, R.style.Theme_FengshenAssistant)
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private var scrim: FrameLayout? = null

    val isShowing: Boolean
        get() = scrim != null

    fun show(
        anchorX: Int,
        anchorY: Int,
        anchorSize: Int,
        screenWidth: Int,
        screenHeight: Int,
        bottomInset: Int,
    ) {
        // 已显示时不重复添加窗口，防止多次点击叠加遮罩
        if (scrim != null) return

        val binding = ItemFloatMenuBinding.inflate(LayoutInflater.from(themedContext))
        binding.actionSettings.menuIcon.setImageResource(R.drawable.ic_menu_settings)
        binding.actionSettings.menuLabel.setText(R.string.menu_settings)
        binding.actionSettings.root.setOnClickListener {
            hide()
            onSettings()
        }

        // 先按固定宽度测量出实际高度，后续才能在垂直方向居中并裁剪到安全区
        val margin = appContext.resources.getDimensionPixelSize(R.dimen.float_ball_margin)
        val menuWidth = appContext.resources.getDimensionPixelSize(R.dimen.menu_width)
        val menuView = binding.root
        menuView.measure(
            View.MeasureSpec.makeMeasureSpec(menuWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val menuHeight = menuView.measuredHeight

        // 悬浮球在右半屏时菜单向左展开，在左半屏时向右展开，并裁剪到安全区
        val ballCenterX = anchorX + anchorSize / 2
        val ballCenterY = anchorY + anchorSize / 2
        val desiredX = if (ballCenterX > screenWidth / 2) {
            anchorX - menuWidth - margin
        } else {
            anchorX + anchorSize + margin
        }
        val desiredY = ballCenterY - menuHeight / 2
        val maxX = (screenWidth - menuWidth - margin).coerceAtLeast(margin)
        val maxY = (screenHeight - bottomInset - menuHeight - margin).coerceAtLeast(margin)
        val left = desiredX.coerceIn(margin, maxX)
        val top = desiredY.coerceIn(margin, maxY)

        val root = FrameLayout(themedContext).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
            setOnClickListener { hide() }
        }
        // 菜单自身消费点击，避免点在菜单空白处被遮罩当成外部点击关闭
        menuView.isClickable = true
        menuView.setOnClickListener { }
        root.addView(
            menuView,
            FrameLayout.LayoutParams(
                menuWidth,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                leftMargin = left
                topMargin = top
            },
        )

        // 遮罩高度排除底部 HvacBar，避免菜单打开时挡住原车空调栏
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            (screenHeight - bottomInset).coerceAtLeast(1),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        runCatching { windowManager.addView(root, params) }
            .onSuccess { scrim = root }
            .onFailure { Log.w(TAG, "show float menu failed", it) }
    }

    /** 移除遮罩窗口；失败只记录日志，不影响模块关闭流程 */
    fun hide() {
        val current = scrim ?: return
        scrim = null
        runCatching { windowManager.removeView(current) }
            .onFailure { Log.w(TAG, "hide float menu failed", it) }
    }

    private companion object {
        const val TAG = "FloatBallMenu"
    }
}
