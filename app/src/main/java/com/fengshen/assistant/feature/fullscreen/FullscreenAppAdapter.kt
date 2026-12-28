package com.fengshen.assistant.feature.fullscreen

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.fengshen.assistant.R
import com.fengshen.assistant.databinding.ItemFullscreenAppBinding

/** 全屏设置应用列表：支持单击设置、批量多选与勾选显示 */
class FullscreenAppAdapter(
    private val onAppClick: (FullscreenAppItem) -> Unit,
) : RecyclerView.Adapter<FullscreenAppAdapter.ViewHolder>() {

    private var items: List<FullscreenAppItem> = emptyList()
    private var modes: Map<String, FullscreenMode> = emptyMap()
    private var selectionMode: Boolean = false
    private var selectedPackages: Set<String> = emptySet()

    fun submit(
        items: List<FullscreenAppItem>,
        modes: Map<String, FullscreenMode>,
        selectionMode: Boolean,
        selectedPackages: Set<String>,
    ) {
        this.items = items
        this.modes = modes
        this.selectionMode = selectionMode
        this.selectedPackages = selectedPackages
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemFullscreenAppBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false,
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        val context = holder.binding.root.context
        val mode = modes[item.packageName] ?: FullscreenMode.BOTH
        with(holder.binding) {
            appIcon.setImageDrawable(item.icon)
            appLabel.text = item.label
            appMode.text = context.getString(
                R.string.fullscreen_app_mode_summary,
                context.getString(mode.labelRes()),
            )
            appMode.setTextColor(
                ContextCompat.getColor(
                    context,
                    if (mode == FullscreenMode.BOTH) R.color.text_secondary else R.color.accent,
                ),
            )
            selectionCheck.visibility = if (selectionMode) View.VISIBLE else View.GONE
            selectionCheck.isChecked = item.packageName in selectedPackages
            rowChevron.visibility = if (selectionMode) View.GONE else View.VISIBLE
            root.setOnClickListener { onAppClick(item) }
        }
    }

    class ViewHolder(val binding: ItemFullscreenAppBinding) : RecyclerView.ViewHolder(binding.root)
}

fun FullscreenMode.labelRes(): Int = when (this) {
    FullscreenMode.BOTH -> R.string.fullscreen_mode_both
    FullscreenMode.BOTTOM_ONLY -> R.string.fullscreen_mode_bottom
    FullscreenMode.FULL -> R.string.fullscreen_mode_full
}
