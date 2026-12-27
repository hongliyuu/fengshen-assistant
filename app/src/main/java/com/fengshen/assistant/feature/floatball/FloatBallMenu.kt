package com.fengshen.assistant.feature.floatball

import android.animation.ValueAnimator
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import com.fengshen.assistant.R
import com.fengshen.assistant.core.ShortcutItem
import com.fengshen.assistant.core.SystemSettingEntry
import com.fengshen.assistant.databinding.ItemFloatMenuBinding
import com.fengshen.assistant.databinding.ItemMenuTileBinding

/**
 * 悬浮球快捷面板。
 * 只负责快捷启动和底部固定设置/主页/返回，顶部放文字描述；
 * 快捷项按 3×3 一页展示，左右滑动翻页；增删统一在“快捷菜单”管理页完成。
 */
class FloatBallMenu(
    context: Context,
    private val onOpenShortcut: (ShortcutItem) -> Unit,
    private val onOpenSettings: () -> Unit,
    private val onGoHome: () -> Unit,
    private val onGoBack: () -> Unit,
) {
    private val appContext = context
    private var darkTheme = false

    // Service 的资源配置不会自动跟随 AppCompat 主题切换，打开菜单时按用户配置重建主题上下文
    private var themedContext: Context = buildThemedContext(darkTheme)
    private var inflater: LayoutInflater = LayoutInflater.from(themedContext)
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private var scrim: FrameLayout? = null
    private var binding: ItemFloatMenuBinding? = null
    private var pagerAdapter: ShortcutPagerAdapter? = null
    private var shortcuts: List<ShortcutItem> = emptyList()

    val isShowing: Boolean
        get() = scrim != null

    /** 主题由应用设置决定；悬浮窗独立于 Activity，需要手动把深浅色写入资源配置 */
    fun setDarkTheme(dark: Boolean) {
        if (darkTheme == dark) return
        darkTheme = dark
        themedContext = buildThemedContext(dark)
        inflater = LayoutInflater.from(themedContext)
    }

    private fun buildThemedContext(dark: Boolean): Context {
        val config = Configuration(appContext.resources.configuration)
        config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
            if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        val base = appContext.createConfigurationContext(config)
        return ContextThemeWrapper(base, R.style.Theme_FengshenAssistant)
    }

    /** 菜单展示期间快捷项由 DataStore 流刷新，避免添加/移除后需要手动重建窗口 */
    fun updateShortcuts(items: List<ShortcutItem>) {
        shortcuts = items
        if (binding != null) renderMain()
    }

    /** 返回是否添加成功；失败时窗口保留悬浮球，避免菜单关了却没球 */
    fun show(screenWidth: Int, screenHeight: Int, bottomInset: Int): Boolean {
        if (scrim != null) return true

        val menuBinding = ItemFloatMenuBinding.inflate(inflater)
        bindDock(menuBinding)
        setupShortcutPager(menuBinding)

        val overlay = FrameLayout(themedContext).apply {
            setBackgroundColor(ContextCompat.getColor(themedContext, R.color.scrim))
            isClickable = true
            alpha = 0f
            setOnClickListener { hide() }
        }
        // 面板自身消费点击，只有点面板外空白才触发外层关闭
        menuBinding.root.isClickable = true
        menuBinding.root.setOnClickListener { }
        // addView 会覆盖根布局自身声明的宽度，这里显式指定面板宽度，避免三列格子被压缩到文字截断
        val panelWidth = themedContext.resources.getDimensionPixelSize(R.dimen.menu_panel_width)
        val panel = menuBinding.root
        panel.scaleX = PANEL_OPEN_SCALE
        panel.scaleY = PANEL_OPEN_SCALE
        overlay.addView(
            panel,
            FrameLayout.LayoutParams(
                panelWidth,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            ),
        )

        // 遮罩高度排除底部 HvacBar，面板在剩余区域居中，打开菜单时仍能看到原车空调栏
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
        val added = runCatching { windowManager.addView(overlay, params) }
        if (added.isFailure) {
            Log.w(TAG, "show float menu failed", added.exceptionOrNull())
            return false
        }
        scrim = overlay
        binding = menuBinding
        renderMain()
        panel.post {
            if (scrim !== overlay) return@post
            val decelerate = DecelerateInterpolator()
            panel.scaleX = PANEL_OPEN_SCALE
            panel.scaleY = PANEL_OPEN_SCALE
            panel.animate()
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(OPEN_DURATION_MS)
                .setInterpolator(decelerate)
                .start()
            overlay.animate()
                .alpha(1f)
                .setDuration(OPEN_DURATION_MS)
                .setInterpolator(decelerate)
                .start()
        }
        return true
    }

    /** 菜单关闭先淡出再移除窗口；球由窗口层保持显示，无需恢复可见状态 */
    fun hide() {
        val current = scrim ?: return
        val currentBinding = binding
        scrim = null
        binding = null
        pagerAdapter = null
        currentBinding?.root?.animate()?.cancel()
        current.animate().cancel()
        currentBinding?.root?.let { panel ->
            panel.animate()
                .scaleX(PANEL_CLOSE_SCALE)
                .scaleY(PANEL_CLOSE_SCALE)
                .setDuration(CLOSE_DURATION_MS)
                .start()
        }
        current.animate()
            .alpha(0f)
            .setDuration(CLOSE_DURATION_MS)
            .withEndAction {
                runCatching { windowManager.removeView(current) }
                    .onFailure { Log.w(TAG, "hide float menu failed", it) }
            }
            .start()
    }

    private fun setupShortcutPager(menuBinding: ItemFloatMenuBinding) {
        val adapter = ShortcutPagerAdapter()
        menuBinding.shortcutPager.layoutManager =
            LinearLayoutManager(themedContext, RecyclerView.HORIZONTAL, false)
        menuBinding.shortcutPager.itemAnimator = null
        menuBinding.shortcutPager.adapter = adapter
        PagerSnapHelper().attachToRecyclerView(menuBinding.shortcutPager)
        pagerAdapter = adapter
    }

    private fun bindDock(menuBinding: ItemFloatMenuBinding) {
        with(menuBinding.dockSettings) {
            tileIcon.setImageResource(R.drawable.ic_menu_settings)
            tintIcon(tileIcon, R.color.text_primary)
            tileLabel.setText(R.string.menu_dock_settings)
            bindPressFeedback(root)
            root.setOnClickListener {
                // 先启动目标再关菜单，保证此时仍有悬浮窗在前台，安卓 11 不拦截后台启动 Activity
                onOpenSettings()
                hide()
            }
        }
        with(menuBinding.dockHome) {
            tileIcon.setImageResource(R.drawable.ic_menu_home)
            tintIcon(tileIcon, R.color.text_primary)
            tileLabel.setText(R.string.menu_dock_home)
            bindPressFeedback(root)
            root.setOnClickListener {
                onGoHome()
                hide()
            }
        }
        with(menuBinding.dockBack) {
            tileIcon.setImageResource(R.drawable.ic_menu_back)
            tintIcon(tileIcon, R.color.text_primary)
            tileLabel.setText(R.string.menu_dock_back)
            bindPressFeedback(root)
            root.setOnClickListener {
                // 返回是发给下层应用的，先移除当前遮罩再注入返回键
                hide()
                onGoBack()
            }
        }
    }

    /** 所有菜单格子统一按压反馈：圆角高亮从中心整体淡入，不随触点位置扩散也不缩放 */
    private fun bindPressFeedback(view: View) {
        val feedback = ContextCompat.getDrawable(themedContext, R.drawable.bg_menu_tile_feedback)?.mutate()
            ?: return
        view.foreground = feedback
        feedback.alpha = 0
        var animator: ValueAnimator? = null
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    animator?.cancel()
                    animator = ValueAnimator.ofInt(feedback.alpha, PRESS_FEEDBACK_ALPHA).apply {
                        duration = PRESS_FADE_IN_MS
                        addUpdateListener { feedback.alpha = animatedValue as Int }
                        start()
                    }
                }

                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    animator?.cancel()
                    animator = ValueAnimator.ofInt(feedback.alpha, 0).apply {
                        duration = PRESS_FADE_OUT_MS
                        addUpdateListener { feedback.alpha = animatedValue as Int }
                        start()
                    }
                }
            }
            false
        }
    }

    private fun renderMain() {
        val menuBinding = binding ?: return
        val adapter = pagerAdapter ?: return
        if (shortcuts.isEmpty()) {
            menuBinding.shortcutPager.visibility = View.GONE
            menuBinding.emptyHint.visibility = View.VISIBLE
            adapter.submit(emptyList())
            return
        }
        menuBinding.shortcutPager.visibility = View.VISIBLE
        menuBinding.emptyHint.visibility = View.GONE
        val cells = shortcuts.map { resolveTile(it) }
        val pages = cells.chunked(ITEMS_PER_PAGE).map { page ->
            List(ITEMS_PER_PAGE) { index -> page.getOrNull(index) }
        }
        adapter.submit(pages)
    }

    private fun bindTile(
        tile: ItemMenuTileBinding,
        label: String,
        drawable: Drawable?,
        iconRes: Int?,
        tintRes: Int?,
    ) {
        if (drawable != null) {
            tile.tileIcon.setImageDrawable(drawable)
        } else if (iconRes != null) {
            tile.tileIcon.setImageResource(iconRes)
        }
        if (tintRes != null) {
            tintIcon(tile.tileIcon, tintRes)
        } else {
            tile.tileIcon.imageTintList = null
        }
        tile.tileLabel.text = label
    }

    private fun resolveTile(item: ShortcutItem): TileData {
        return when (item) {
            is ShortcutItem.App -> {
                val pm = appContext.packageManager
                try {
                    val info = pm.getActivityInfo(ComponentName(item.packageName, item.activityName), 0)
                    TileData(
                        item = item,
                        label = info.loadLabel(pm).toString(),
                        icon = info.loadIcon(pm),
                        iconRes = null,
                    )
                } catch (error: PackageManager.NameNotFoundException) {
                    // 应用被卸载后仍保留占位，点击时由启动逻辑提示目标不可用
                    TileData(
                        item = item,
                        label = item.packageName,
                        icon = ContextCompat.getDrawable(themedContext, R.drawable.ic_launcher),
                        iconRes = null,
                    )
                }
            }

            is ShortcutItem.SystemSetting -> {
                val entry = SystemSettingEntry.fromId(item.id)
                if (entry == null) {
                    TileData(
                        item = item,
                        label = appContext.getString(R.string.shortcut_unavailable),
                        icon = null,
                        iconRes = R.drawable.ic_menu_settings,
                    )
                } else {
                    TileData(
                        item = item,
                        label = appContext.getString(entry.labelRes),
                        icon = null,
                        iconRes = entry.iconRes,
                    )
                }
            }
        }
    }

    private fun tintIcon(view: ImageView, colorRes: Int) {
        view.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(themedContext, colorRes))
    }

    private inner class ShortcutPagerAdapter : RecyclerView.Adapter<PageHolder>() {
        private var pages: List<List<TileData?>> = emptyList()

        fun submit(newPages: List<List<TileData?>>) {
            pages = newPages
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = pages.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageHolder {
            val page = LinearLayout(themedContext).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = RecyclerView.LayoutParams(
                    RecyclerView.LayoutParams.MATCH_PARENT,
                    RecyclerView.LayoutParams.WRAP_CONTENT,
                )
            }
            val tiles = ArrayList<ItemMenuTileBinding>(ITEMS_PER_PAGE)
            for (rowIndex in 0 until ROW_COUNT) {
                val row = LinearLayout(themedContext).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    )
                }
                for (column in 0 until COLUMN_COUNT) {
                    val tile = ItemMenuTileBinding.inflate(inflater, row, false)
                    bindPressFeedback(tile.root)
                    row.addView(tile.root)
                    tiles.add(tile)
                }
                page.addView(row)
            }
            return PageHolder(page, tiles)
        }

        override fun onBindViewHolder(holder: PageHolder, position: Int) {
            holder.bind(pages[position])
        }
    }

    private inner class PageHolder(
        view: View,
        private val tiles: List<ItemMenuTileBinding>,
    ) : RecyclerView.ViewHolder(view) {
        fun bind(pageData: List<TileData?>) {
            tiles.forEachIndexed { index, tile ->
                val data = pageData.getOrNull(index)
                if (data == null) {
                    // 末页空位保持占位高度，保证多页之间面板尺寸一致
                    tile.root.visibility = View.INVISIBLE
                    tile.root.setOnClickListener(null)
                    return@forEachIndexed
                }
                tile.root.visibility = View.VISIBLE
                bindTile(
                    tile = tile,
                    label = data.label,
                    drawable = data.icon,
                    iconRes = data.iconRes,
                    tintRes = if (data.iconRes != null) R.color.text_primary else null,
                )
                tile.root.setOnClickListener {
                    onOpenShortcut(data.item)
                    hide()
                }
            }
        }
    }

    private data class TileData(
        val item: ShortcutItem,
        val label: String,
        val icon: Drawable?,
        val iconRes: Int?,
    )

    private companion object {
        const val TAG = "FloatBallMenu"
        const val COLUMN_COUNT = 3
        const val ROW_COUNT = 3
        const val ITEMS_PER_PAGE = COLUMN_COUNT * ROW_COUNT
        const val PRESS_FEEDBACK_ALPHA = 160
        const val PRESS_FADE_IN_MS = 90L
        const val PRESS_FADE_OUT_MS = 140L
        const val OPEN_DURATION_MS = 180L
        const val CLOSE_DURATION_MS = 120L
        const val PANEL_OPEN_SCALE = 0.92f
        const val PANEL_CLOSE_SCALE = 0.96f
    }
}
