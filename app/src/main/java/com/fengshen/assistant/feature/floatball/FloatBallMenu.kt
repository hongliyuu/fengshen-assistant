package com.fengshen.assistant.feature.floatball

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
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import com.fengshen.assistant.R
import com.fengshen.assistant.core.MAX_SHORTCUT_COUNT
import com.fengshen.assistant.core.ShortcutItem
import com.fengshen.assistant.core.SystemSettingEntry
import com.fengshen.assistant.databinding.ItemFloatMenuBinding
import com.fengshen.assistant.databinding.ItemMenuTileBinding

/**
 * 悬浮球快捷面板。
 * 只负责快捷启动和底部固定设置/主页/返回，顶部放文字描述；
 * 快捷项的增删统一在风神助手设置页的“快捷菜单”管理页完成。
 */
class FloatBallMenu(
    context: Context,
    private val onDismiss: () -> Unit,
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
        shortcuts = items.take(MAX_SHORTCUT_COUNT)
        if (binding != null) renderMain()
    }

    /** 返回是否添加成功；失败时窗口保留悬浮球，避免菜单关了却没球 */
    fun show(screenWidth: Int, screenHeight: Int, bottomInset: Int): Boolean {
        if (scrim != null) return true

        val menuBinding = ItemFloatMenuBinding.inflate(inflater)
        bindDock(menuBinding)

        val overlay = FrameLayout(themedContext).apply {
            setBackgroundColor(ContextCompat.getColor(themedContext, R.color.scrim))
            isClickable = true
            setOnClickListener { hide() }
        }
        // 面板自身消费点击，只有点面板外空白才触发外层关闭
        menuBinding.root.isClickable = true
        menuBinding.root.setOnClickListener { }
        // addView 会覆盖根布局自身声明的宽度，这里显式指定面板宽度，避免三列格子被压缩到文字截断
        val panelWidth = themedContext.resources.getDimensionPixelSize(R.dimen.menu_panel_width)
        overlay.addView(
            menuBinding.root,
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
        return true
    }

    /** 移除遮罩窗口并通知窗口恢复悬浮球；失败只记录日志，不影响模块关闭流程 */
    fun hide() {
        val current = scrim ?: return
        scrim = null
        binding = null
        runCatching { windowManager.removeView(current) }
            .onFailure { Log.w(TAG, "hide float menu failed", it) }
        onDismiss()
    }

    private fun bindDock(menuBinding: ItemFloatMenuBinding) {
        with(menuBinding.dockSettings) {
            tileIcon.setImageResource(R.drawable.ic_menu_settings)
            tintIcon(tileIcon, R.color.text_primary)
            tileLabel.setText(R.string.menu_dock_settings)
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
            root.setOnClickListener {
                onGoHome()
                hide()
            }
        }
        with(menuBinding.dockBack) {
            tileIcon.setImageResource(R.drawable.ic_menu_back)
            tintIcon(tileIcon, R.color.text_primary)
            tileLabel.setText(R.string.menu_dock_back)
            root.setOnClickListener {
                // 返回是发给下层应用的，先移除当前遮罩再注入返回键
                hide()
                onGoBack()
            }
        }
    }

    private fun renderMain() {
        val menuBinding = binding ?: return
        menuBinding.shortcutGrid.removeAllViews()
        if (shortcuts.isEmpty()) {
            menuBinding.shortcutGrid.visibility = View.GONE
            menuBinding.emptyHint.visibility = View.VISIBLE
            return
        }
        menuBinding.shortcutGrid.visibility = View.VISIBLE
        menuBinding.emptyHint.visibility = View.GONE

        val cells = shortcuts.map { resolveTile(it) }
        val rowCount = (cells.size + COLUMN_COUNT - 1) / COLUMN_COUNT
        for (rowIndex in 0 until rowCount) {
            val row = LinearLayout(themedContext).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
            }
            for (column in 0 until COLUMN_COUNT) {
                val index = rowIndex * COLUMN_COUNT + column
                if (index >= cells.size) {
                    // 空位用占位 View 保持三列等宽对齐
                    val spacer = View(themedContext)
                    spacer.layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                    row.addView(spacer)
                    continue
                }
                val tile = ItemMenuTileBinding.inflate(inflater, row, false)
                val data = cells[index]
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
                row.addView(tile.root)
            }
            menuBinding.shortcutGrid.addView(row)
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

    private data class TileData(
        val item: ShortcutItem,
        val label: String,
        val icon: Drawable?,
        val iconRes: Int?,
    )

    private companion object {
        const val TAG = "FloatBallMenu"
        const val COLUMN_COUNT = 3
    }
}
