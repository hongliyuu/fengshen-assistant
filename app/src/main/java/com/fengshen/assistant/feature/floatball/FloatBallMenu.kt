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
import com.fengshen.assistant.core.AppFontScale
import com.fengshen.assistant.core.AppFontScaleRuntime
import com.fengshen.assistant.core.MAX_SHORTCUT_COUNT
import com.fengshen.assistant.core.SHORTCUTS_PER_PAGE
import com.fengshen.assistant.core.SHORTCUT_COLUMNS
import com.fengshen.assistant.core.SHORTCUT_ROWS
import com.fengshen.assistant.core.ShortcutItem
import com.fengshen.assistant.core.SystemSettingEntry
import com.fengshen.assistant.core.scaleAppIcon
import com.fengshen.assistant.databinding.ItemFloatMenuBinding
import com.fengshen.assistant.databinding.ItemMenuTileBinding

/**
 * 悬浮球快捷面板。
 * 只负责快捷启动和底部固定设置/主页/返回，顶部放文字描述；
 * 快捷项按 3×3 一页展示，左右滑动翻页；增删统一在“快捷菜单”管理页完成。
 *
 * 菜单遮罩在悬浮球之前创建并常驻，关闭时只切为不可触摸和透明，
 * 不再移除重加窗口，避免悬浮球层级变化和快速点击时的窗口闪烁。
 */
class FloatBallMenu(
    context: Context,
    private val onOpenShortcut: (ShortcutItem) -> Unit,
    private val onInvalidShortcuts: (List<ShortcutItem>) -> Unit,
    private val onOpenSettings: () -> Unit,
    private val onGoHome: () -> Unit,
    private val onGoBack: () -> Unit,
) {
    private val appContext = context
    private var darkTheme = false
    private var fontScale = AppFontScaleRuntime.current

    // Service 的资源配置不会自动跟随 AppCompat 主题切换，打开菜单时按用户配置重建主题上下文
    private var themedContext: Context = buildThemedContext(darkTheme)
    private var inflater: LayoutInflater = LayoutInflater.from(themedContext)
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private var overlay: FrameLayout? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private var overlayExpandedHeight = 1
    private var binding: ItemFloatMenuBinding? = null
    private var pagerAdapter: ShortcutPagerAdapter? = null
    private var shortcuts: List<ShortcutItem> = emptyList()
    private val resolvedTiles = mutableMapOf<String, TileData>()
    private var pageCount = 0
    private var currentPage = 0
    private var showing = false

    val isShowing: Boolean
        get() = showing

    /** 主题由应用设置决定；悬浮窗独立于 Activity，需要手动把深浅色写入资源配置 */
    fun setDarkTheme(dark: Boolean) {
        if (darkTheme == dark) return
        darkTheme = dark
        themedContext = buildThemedContext(dark)
        inflater = LayoutInflater.from(themedContext)
        resolvedTiles.clear()
        if (overlay != null) rebuildContent()
    }

    /** 悬浮窗独立于 Activity，需要手动同步应用内字体档位 */
    fun setFontScale(fontScale: AppFontScale) {
        if (this.fontScale == fontScale) return
        this.fontScale = fontScale
        themedContext = buildThemedContext(darkTheme)
        inflater = LayoutInflater.from(themedContext)
        resolvedTiles.clear()
        if (overlay != null) rebuildContent()
    }

    private fun buildThemedContext(dark: Boolean): Context {
        val config = Configuration(appContext.resources.configuration)
        config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
            if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        config.fontScale = fontScale.scale
        val base = appContext.createConfigurationContext(config)
        return ContextThemeWrapper(base, R.style.Theme_FengshenAssistant)
    }

    /** 菜单展示期间快捷项由 DataStore 流刷新，避免添加/移除后需要手动重建窗口 */
    fun updateShortcuts(items: List<ShortcutItem>) {
        shortcuts = items.take(MAX_SHORTCUT_COUNT)
        val validKeys = shortcuts.map { it.key }.toSet()
        resolvedTiles.keys.retainAll(validKeys)
        if (binding != null) renderMain()
    }

    /**
     * 在添加悬浮球窗口之前挂载遮罩，保证悬浮球始终位于遮罩上层。
     * 隐藏时窗口收缩为 1×1 透明窗口，避免常驻一张整屏 Surface 占用显存。
     */
    fun attach(screenHeight: Int, bottomInset: Int): Boolean {
        if (overlay != null) return true
        overlayExpandedHeight = (screenHeight - bottomInset).coerceAtLeast(1)
        val params = WindowManager.LayoutParams(
            HIDDEN_WINDOW_SIZE,
            HIDDEN_WINDOW_SIZE,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        val view = FrameLayout(themedContext).apply {
            setBackgroundColor(ContextCompat.getColor(themedContext, R.color.scrim))
            isClickable = true
            alpha = 0f
            setOnClickListener { hide() }
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                    hide()
                    true
                } else {
                    false
                }
            }
        }
        val added = runCatching { windowManager.addView(view, params) }
        if (added.isFailure) {
            Log.w(TAG, "attach float menu failed", added.exceptionOrNull())
            return false
        }
        overlay = view
        windowParams = params
        inflateContent(view)
        return true
    }

    /** 服务停止时移除常驻遮罩，下次启动会重新在悬浮球之前创建 */
    fun detach() {
        showing = false
        val current = overlay ?: return
        current.animate().cancel()
        binding?.root?.animate()?.cancel()
        runCatching { windowManager.removeView(current) }
            .onFailure { Log.w(TAG, "detach float menu failed", it) }
        overlay = null
        windowParams = null
        overlayExpandedHeight = 1
        binding = null
        pagerAdapter = null
        pageCount = 0
        currentPage = 0
    }

    /** 返回是否显示成功；失败时保留悬浮球，避免菜单关了却没球 */
    fun show(): Boolean {
        val current = overlay ?: return false
        if (showing) return true
        val params = windowParams ?: return false
        showing = true
        currentPage = 0
        renderMain()
        current.animate().cancel()
        val panel = binding?.root
        panel?.animate()?.cancel()
        params.width = WindowManager.LayoutParams.MATCH_PARENT
        params.height = overlayExpandedHeight
        params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        val updated = runCatching { windowManager.updateViewLayout(current, params) }
        if (updated.isFailure) {
            Log.w(TAG, "show float menu failed", updated.exceptionOrNull())
            showing = false
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            return false
        }
        // 完全隐藏时从中心缩放淡入；关闭动画未结束就再次打开时从当前状态平滑接续
        if (current.alpha <= ALPHA_HIDDEN_THRESHOLD) {
            panel?.scaleX = PANEL_OPEN_SCALE
            panel?.scaleY = PANEL_OPEN_SCALE
        }
        val decelerate = DecelerateInterpolator()
        panel?.animate()
            ?.scaleX(1f)
            ?.scaleY(1f)
            ?.setDuration(OPEN_DURATION_MS)
            ?.setInterpolator(decelerate)
            ?.start()
        current.animate()
            .alpha(1f)
            .setDuration(OPEN_DURATION_MS)
            .setInterpolator(decelerate)
            .start()
        return true
    }

    /** 关闭时立即释放触摸拦截并淡出，窗口本身保持挂载等待下次复用 */
    fun hide() {
        if (!showing) return
        showing = false
        val current = overlay ?: return
        val params = windowParams ?: return
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        runCatching { windowManager.updateViewLayout(current, params) }
            .onFailure { Log.w(TAG, "hide float menu failed", it) }
        val panel = binding?.root
        panel?.animate()?.cancel()
        current.animate().cancel()
        val decelerate = DecelerateInterpolator()
        panel?.animate()
            ?.scaleX(PANEL_CLOSE_SCALE)
            ?.scaleY(PANEL_CLOSE_SCALE)
            ?.setDuration(CLOSE_DURATION_MS)
            ?.setInterpolator(decelerate)
            ?.start()
        current.animate()
            .alpha(0f)
            .setDuration(CLOSE_DURATION_MS)
            .setInterpolator(decelerate)
            .withEndAction {
                if (!showing) collapseOverlay()
            }
            .start()
    }

    /** 关闭动画结束后收缩窗口，释放整屏绘制缓冲；常驻窗口仅保留 1×1 占位维持层级 */
    private fun collapseOverlay() {
        val current = overlay ?: return
        val params = windowParams ?: return
        if (params.width == HIDDEN_WINDOW_SIZE && params.height == HIDDEN_WINDOW_SIZE) return
        params.width = HIDDEN_WINDOW_SIZE
        params.height = HIDDEN_WINDOW_SIZE
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        runCatching { windowManager.updateViewLayout(current, params) }
    }

    private fun rebuildContent() {
        val current = overlay ?: return
        if (showing) hide()
        val params = windowParams ?: return
        current.animate().withEndAction(null)
        current.animate().cancel()
        binding?.root?.animate()?.cancel()
        current.alpha = 0f
        params.width = HIDDEN_WINDOW_SIZE
        params.height = HIDDEN_WINDOW_SIZE
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        runCatching { windowManager.updateViewLayout(current, params) }
        inflateContent(current)
    }

    private fun inflateContent(target: FrameLayout) {
        val menuBinding = ItemFloatMenuBinding.inflate(inflater)
        bindDock(menuBinding)
        setupShortcutPager(menuBinding)
        // 面板自身消费点击，只有点面板外空白才触发外层关闭
        menuBinding.root.isClickable = true
        menuBinding.root.setOnClickListener { }
        // addView 会覆盖根布局自身声明的宽度，这里显式指定面板宽度，避免三列格子被压缩到文字截断
        val panelWidth = themedContext.resources.getDimensionPixelSize(R.dimen.menu_panel_width)
        val panel = menuBinding.root
        panel.scaleX = PANEL_OPEN_SCALE
        panel.scaleY = PANEL_OPEN_SCALE
        target.setBackgroundColor(ContextCompat.getColor(themedContext, R.color.scrim))
        target.removeAllViews()
        target.addView(
            panel,
            FrameLayout.LayoutParams(
                panelWidth,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            ),
        )
        binding = menuBinding
        renderMain()
    }

    private fun setupShortcutPager(menuBinding: ItemFloatMenuBinding) {
        val adapter = ShortcutPagerAdapter()
        menuBinding.shortcutPager.layoutManager =
            LinearLayoutManager(themedContext, RecyclerView.HORIZONTAL, false)
        menuBinding.shortcutPager.itemAnimator = null
        menuBinding.shortcutPager.adapter = adapter
        PagerSnapHelper().attachToRecyclerView(menuBinding.shortcutPager)
        menuBinding.shortcutPager.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    syncCurrentPage(menuBinding)
                }
            }
        })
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
        val validTiles = ArrayList<TileData>()
        val invalidItems = ArrayList<ShortcutItem>()
        shortcuts.forEach { item ->
            val cached = resolvedTiles[item.key]
            if (cached != null) {
                if (isShortcutAvailable(item)) {
                    validTiles += cached
                } else {
                    resolvedTiles.remove(item.key)
                    invalidItems += item
                }
            } else {
                val tile = resolveTile(item)
                if (tile == null) {
                    invalidItems += item
                } else {
                    resolvedTiles[item.key] = tile
                    validTiles += tile
                }
            }
        }
        if (invalidItems.isNotEmpty()) {
            onInvalidShortcuts(invalidItems)
        }
        if (validTiles.isEmpty()) {
            pageCount = 0
            currentPage = 0
            menuBinding.shortcutPager.visibility = View.GONE
            menuBinding.emptyHint.visibility = View.VISIBLE
            adapter.submit(emptyList())
            renderPageDots(menuBinding)
            return
        }
        menuBinding.shortcutPager.visibility = View.VISIBLE
        menuBinding.emptyHint.visibility = View.GONE
        val pages = validTiles.chunked(SHORTCUTS_PER_PAGE).map { page ->
            List(SHORTCUTS_PER_PAGE) { index -> page.getOrNull(index) }
        }
        pageCount = pages.size
        if (currentPage >= pageCount) currentPage = pageCount - 1
        adapter.submit(pages)
        menuBinding.shortcutPager.scrollToPosition(currentPage)
        renderPageDots(menuBinding)
    }

    private fun syncCurrentPage(menuBinding: ItemFloatMenuBinding) {
        val layoutManager = menuBinding.shortcutPager.layoutManager as? LinearLayoutManager ?: return
        val position = layoutManager.findFirstVisibleItemPosition()
        if (position in 0 until pageCount && position != currentPage) {
            currentPage = position
            updatePageDots(menuBinding)
        }
    }

    /** 圆点数量与页数一一对应，页数上限保证整行能放进面板宽度内不滚动 */
    private fun renderPageDots(menuBinding: ItemFloatMenuBinding) {
        val container = menuBinding.pageDots
        if (pageCount <= 1) {
            container.visibility = View.GONE
            container.removeAllViews()
            return
        }
        container.visibility = View.VISIBLE
        if (container.childCount != pageCount) {
            container.removeAllViews()
            val size = themedContext.resources.getDimensionPixelSize(R.dimen.menu_page_dot_size)
            val spacing = themedContext.resources.getDimensionPixelSize(R.dimen.menu_page_dot_spacing)
            for (index in 0 until pageCount) {
                val dot = View(themedContext)
                dot.layoutParams = LinearLayout.LayoutParams(size, size).apply {
                    if (index > 0) marginStart = spacing
                }
                container.addView(dot)
            }
        }
        updatePageDots(menuBinding)
    }

    private fun updatePageDots(menuBinding: ItemFloatMenuBinding) {
        if (pageCount <= 1) return
        val container = menuBinding.pageDots
        val size = themedContext.resources.getDimensionPixelSize(R.dimen.menu_page_dot_size)
        val activeWidth = themedContext.resources.getDimensionPixelSize(R.dimen.menu_page_dot_active_width)
        for (index in 0 until container.childCount) {
            val dot = container.getChildAt(index)
            val width = if (index == currentPage) activeWidth else size
            val layoutParams = dot.layoutParams as? LinearLayout.LayoutParams ?: continue
            if (layoutParams.width != width) {
                layoutParams.width = width
                dot.layoutParams = layoutParams
            }
            dot.setBackgroundResource(
                if (index == currentPage) {
                    R.drawable.bg_menu_page_dot_active
                } else {
                    R.drawable.bg_menu_page_dot_inactive
                },
            )
        }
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

    /** 仅校验快捷项是否仍有效，不重新加载图标，供已缓存项在每次展开时快速检查 */
    private fun isShortcutAvailable(item: ShortcutItem): Boolean = when (item) {
        is ShortcutItem.App -> runCatching {
            appContext.packageManager.getActivityInfo(ComponentName(item.packageName, item.activityName), 0)
        }.isSuccess

        is ShortcutItem.SystemSetting -> SystemSettingEntry.fromId(item.id) != null
    }

    private fun resolveTile(item: ShortcutItem): TileData? {
        return when (item) {
            is ShortcutItem.App -> {
                val pm = appContext.packageManager
                try {
                    val info = pm.getActivityInfo(ComponentName(item.packageName, item.activityName), 0)
                    val iconSize = themedContext.resources.getDimensionPixelSize(R.dimen.menu_tile_icon)
                    TileData(
                        item = item,
                        label = info.loadLabel(pm).toString(),
                        icon = scaleAppIcon(
                            context = themedContext,
                            drawable = info.loadIcon(pm),
                            sizePx = iconSize,
                        ),
                        iconRes = null,
                    )
                } catch (error: PackageManager.NameNotFoundException) {
                    null
                }
            }

            is ShortcutItem.SystemSetting -> {
                val entry = SystemSettingEntry.fromId(item.id) ?: return null
                TileData(
                    item = item,
                    label = appContext.getString(entry.labelRes),
                    icon = null,
                    iconRes = entry.iconRes,
                )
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
            val tiles = ArrayList<ItemMenuTileBinding>(SHORTCUTS_PER_PAGE)
            for (rowIndex in 0 until SHORTCUT_ROWS) {
                val row = LinearLayout(themedContext).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    )
                }
                for (column in 0 until SHORTCUT_COLUMNS) {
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
        const val PRESS_FEEDBACK_ALPHA = 160
        const val PRESS_FADE_IN_MS = 90L
        const val PRESS_FADE_OUT_MS = 140L
        const val OPEN_DURATION_MS = 180L
        const val CLOSE_DURATION_MS = 120L
        const val PANEL_OPEN_SCALE = 0.92f
        const val PANEL_CLOSE_SCALE = 0.96f
        const val ALPHA_HIDDEN_THRESHOLD = 0.01f
        const val HIDDEN_WINDOW_SIZE = 1
    }
}
