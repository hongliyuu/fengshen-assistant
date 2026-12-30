package com.fengshen.assistant.feature.shortcuts

import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.viewModels
import androidx.annotation.StringRes
import com.fengshen.assistant.core.BaseActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fengshen.assistant.R
import com.fengshen.assistant.core.LaunchableApp
import com.fengshen.assistant.core.MAX_SHORTCUT_COUNT
import com.fengshen.assistant.core.ShortcutItem
import com.fengshen.assistant.core.SystemSettingEntry
import com.fengshen.assistant.core.applyAppThemeSystemBars
import com.fengshen.assistant.core.loadLaunchableApps
import com.fengshen.assistant.databinding.ActivityShortcutManagerBinding
import com.fengshen.assistant.databinding.ItemShortcutOrderBinding
import com.fengshen.assistant.databinding.ItemShortcutPickBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 快捷菜单管理页，入口在悬浮球功能页。
 * 应用和系统设置负责添加/移除，新添加项追加到末尾；“已添加”页签按菜单顺序展示并支持拖动排序。
 */
class ShortcutManagerActivity : BaseActivity() {
    private lateinit var binding: ActivityShortcutManagerBinding
    private val viewModel: ShortcutManagerViewModel by viewModels()

    private var currentTab = Tab.APPS
    private var launcherApps: List<LaunchableApp>? = null
    private var shortcuts: List<ShortcutItem> = emptyList()

    private val pickAdapter = PickAdapter()
    private val orderAdapter = OrderAdapter { item -> viewModel.removeShortcut(item) }
    private var itemTouchHelper: ItemTouchHelper? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityShortcutManagerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyAppThemeSystemBars()

        binding.backButton.setOnClickListener { finish() }
        binding.tabApps.setOnClickListener {
            currentTab = Tab.APPS
            render()
        }
        binding.tabSettings.setOnClickListener {
            currentTab = Tab.SETTINGS
            render()
        }
        binding.tabAdded.setOnClickListener {
            currentTab = Tab.ADDED
            render()
        }
        binding.shortcutList.layoutManager = LinearLayoutManager(this)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.shortcuts.collect { items ->
                    shortcuts = items
                    render()
                }
            }
        }
        render()
    }

    override fun onResume() {
        super.onResume()
        // 每次回到前台重新扫描应用列表，避免后台卸载应用后仍显示旧入口
        lifecycleScope.launch {
            launcherApps = withContext(Dispatchers.IO) { loadLaunchableApps(applicationContext) }
            if (currentTab == Tab.APPS || currentTab == Tab.ADDED) render()
        }
    }

    private fun render() {
        renderTabs()
        detachDrag()
        when (currentTab) {
            Tab.APPS -> {
                if (binding.shortcutList.adapter !== pickAdapter) {
                    binding.shortcutList.adapter = pickAdapter
                }
                val apps = launcherApps
                if (apps == null) {
                    pickAdapter.submit(emptyList(), shortcuts)
                    showEmpty(R.string.shortcut_loading)
                    return
                }
                pickAdapter.submit(
                    rows = apps.map { app ->
                        PickRow(
                            item = ShortcutItem.App(app.packageName, app.activityName),
                            label = app.label,
                            icon = app.icon,
                            tintRes = null,
                        )
                    },
                    shortcuts = shortcuts,
                )
                showEmpty(null)
            }

            Tab.SETTINGS -> {
                if (binding.shortcutList.adapter !== pickAdapter) {
                    binding.shortcutList.adapter = pickAdapter
                }
                pickAdapter.submit(
                    rows = SystemSettingEntry.entries.map { entry ->
                        PickRow(
                            item = ShortcutItem.SystemSetting(entry.id),
                            label = getString(entry.labelRes),
                            icon = ContextCompat.getDrawable(this, entry.iconRes),
                            tintRes = R.color.text_primary,
                        )
                    },
                    shortcuts = shortcuts,
                )
                showEmpty(null)
            }

            Tab.ADDED -> {
                if (binding.shortcutList.adapter !== orderAdapter) {
                    binding.shortcutList.adapter = orderAdapter
                }
                val rows = shortcuts.mapNotNull { resolveOrderRow(it) }
                orderAdapter.submit(rows)
                showEmpty(if (rows.isEmpty()) R.string.shortcut_order_empty else null)
                attachDrag()
            }
        }
    }

    private fun resolveOrderRow(item: ShortcutItem): OrderRow? = when (item) {
        is ShortcutItem.App -> {
            val app = launcherApps?.firstOrNull {
                it.packageName == item.packageName && it.activityName == item.activityName
            }
            OrderRow(
                item = item,
                label = app?.label ?: item.packageName,
                icon = app?.icon,
                tintRes = null,
            )
        }

        is ShortcutItem.SystemSetting -> {
            val entry = SystemSettingEntry.fromId(item.id) ?: return null
            OrderRow(
                item = item,
                label = getString(entry.labelRes),
                icon = ContextCompat.getDrawable(this, entry.iconRes),
                tintRes = R.color.text_primary,
            )
        }
    }

    private fun showEmpty(@StringRes messageRes: Int?) {
        if (messageRes == null) {
            binding.emptyText.visibility = android.view.View.GONE
            return
        }
        binding.emptyText.setText(messageRes)
        binding.emptyText.visibility = android.view.View.VISIBLE
    }

    private fun attachDrag() {
        itemTouchHelper = ItemTouchHelper(OrderDragCallback()).also {
            it.attachToRecyclerView(binding.shortcutList)
        }
    }

    private fun detachDrag() {
        itemTouchHelper?.attachToRecyclerView(null)
        itemTouchHelper = null
    }

    private fun renderTabs() {
        styleTab(binding.tabApps, currentTab == Tab.APPS)
        styleTab(binding.tabSettings, currentTab == Tab.SETTINGS)
        styleTab(binding.tabAdded, currentTab == Tab.ADDED)
    }

    private fun styleTab(tab: android.widget.TextView, selected: Boolean) {
        val selectedColor = ContextCompat.getColor(this, R.color.accent)
        val normalColor = ContextCompat.getColor(this, R.color.text_secondary)
        tab.isSelected = selected
        tab.setBackgroundResource(if (selected) R.drawable.bg_segment_selected else 0)
        tab.setTextColor(if (selected) selectedColor else normalColor)
    }

    private fun bindShortcutIcon(view: ImageView, icon: Drawable?, tintRes: Int?) {
        view.setImageDrawable(icon)
        view.imageTintList = tintRes?.let { ColorStateList.valueOf(ContextCompat.getColor(this, it)) }
    }

    private inner class PickAdapter : RecyclerView.Adapter<PickAdapter.Holder>() {
        private var rows: List<PickRow> = emptyList()
        private var addedKeys: Set<String> = emptySet()

        fun submit(rows: List<PickRow>, shortcuts: List<ShortcutItem>) {
            val newAddedKeys = shortcuts.map { it.key }.toSet()
            if (this.rows != rows) {
                // 列表数据本身变化（首次加载或切换页签）时整体刷新
                this.rows = rows
                this.addedKeys = newAddedKeys
                notifyDataSetChanged()
                return
            }
            // 添加或移除只改变某一行的动作状态，局部刷新避免列表跳回顶部
            val oldAddedKeys = this.addedKeys
            this.addedKeys = newAddedKeys
            rows.indices.forEach { index ->
                val key = rows[index].item.key
                if ((key in oldAddedKeys) != (key in newAddedKeys)) {
                    notifyItemChanged(index)
                }
            }
        }

        override fun getItemCount(): Int = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val binding = ItemShortcutPickBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return Holder(binding)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val row = rows[position]
            holder.bind(row, row.item.key in addedKeys)
        }

        inner class Holder(
            private val binding: ItemShortcutPickBinding,
        ) : RecyclerView.ViewHolder(binding.root) {
            fun bind(row: PickRow, isAdded: Boolean) {
                bindShortcutIcon(binding.pickIcon, row.icon, row.tintRes)
                binding.pickLabel.text = row.label
                // 添加和移除统一为尾部文字动作，整行点击即可切换
                binding.pickAction.setText(if (isAdded) R.string.shortcut_remove else R.string.shortcut_add)
                binding.pickAction.setTextColor(
                    ContextCompat.getColor(
                        this@ShortcutManagerActivity,
                        if (isAdded) R.color.error else R.color.accent,
                    ),
                )
                binding.root.setOnClickListener {
                    if (isAdded) {
                        viewModel.removeShortcut(row.item)
                        return@setOnClickListener
                    }
                    if (shortcuts.size >= MAX_SHORTCUT_COUNT) {
                        Toast.makeText(
                            this@ShortcutManagerActivity,
                            getString(R.string.shortcut_max_reached, MAX_SHORTCUT_COUNT),
                            Toast.LENGTH_SHORT,
                        ).show()
                        return@setOnClickListener
                    }
                    viewModel.addShortcut(row.item)
                }
            }
        }
    }

    private inner class OrderAdapter(
        private val onRemove: (ShortcutItem) -> Unit,
    ) : RecyclerView.Adapter<OrderAdapter.Holder>() {
        private val rows = mutableListOf<OrderRow>()
        private var dragging = false

        // 拖动中 DataStore 还没写回，不让流刷新覆盖本地临时顺序
        fun submit(newRows: List<OrderRow>) {
            if (dragging) return
            // 拖动写回后列表内容与本地一致，跳过刷新避免无意义重绘和跳动
            if (rows == newRows) return
            rows.clear()
            rows.addAll(newRows)
            notifyDataSetChanged()
        }

        fun currentItems(): List<ShortcutItem> = rows.map { it.item }

        fun setDragging(value: Boolean) {
            dragging = value
        }

        fun move(from: Int, to: Int): Boolean {
            if (from !in rows.indices || to !in rows.indices) return false
            val moved = rows.removeAt(from)
            rows.add(to, moved)
            notifyItemMoved(from, to)
            return true
        }

        override fun getItemCount(): Int = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val binding = ItemShortcutOrderBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return Holder(binding)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.bind(rows[position], onRemove)
        }

        inner class Holder(
            private val binding: ItemShortcutOrderBinding,
        ) : RecyclerView.ViewHolder(binding.root) {
            fun bind(row: OrderRow, onRemove: (ShortcutItem) -> Unit) {
                bindShortcutIcon(binding.itemIcon, row.icon, row.tintRes)
                binding.itemLabel.text = row.label
                binding.removeButton.setOnClickListener { onRemove(row.item) }
                binding.dragHandle.setOnTouchListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                        itemTouchHelper?.startDrag(this@Holder)
                    }
                    true
                }
            }
        }
    }

    private inner class OrderDragCallback : ItemTouchHelper.SimpleCallback(
        ItemTouchHelper.UP or ItemTouchHelper.DOWN,
        0,
    ) {
        override fun isLongPressDragEnabled(): Boolean = false

        override fun onMove(
            recyclerView: RecyclerView,
            viewHolder: RecyclerView.ViewHolder,
            target: RecyclerView.ViewHolder,
        ): Boolean {
            if (currentTab != Tab.ADDED) return false
            return orderAdapter.move(viewHolder.bindingAdapterPosition, target.bindingAdapterPosition)
        }

        override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

        override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
            super.onSelectedChanged(viewHolder, actionState)
            if (actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
                orderAdapter.setDragging(true)
                viewHolder?.itemView?.alpha = 0.8f
            }
        }

        override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
            super.clearView(recyclerView, viewHolder)
            viewHolder.itemView.alpha = 1f
            if (currentTab == Tab.ADDED) {
                orderAdapter.setDragging(false)
                // 拖动结束后一次性写回顺序，避免拖动过程频繁写 DataStore
                viewModel.setShortcutOrder(orderAdapter.currentItems())
            }
        }
    }

    private data class PickRow(
        val item: ShortcutItem,
        val label: String,
        val icon: Drawable?,
        val tintRes: Int?,
    )

    private data class OrderRow(
        val item: ShortcutItem,
        val label: String,
        val icon: Drawable?,
        val tintRes: Int?,
    )

    private enum class Tab {
        APPS,
        SETTINGS,
        ADDED,
    }
}
