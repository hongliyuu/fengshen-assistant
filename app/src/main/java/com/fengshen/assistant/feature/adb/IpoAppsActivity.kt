package com.fengshen.assistant.feature.adb

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fengshen.assistant.R
import com.fengshen.assistant.core.applyAppThemeSystemBars
import com.fengshen.assistant.databinding.ActivityIpoAppsBinding
import com.fengshen.assistant.databinding.ItemIpoAppBinding
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * 开机保活应用列表：任意应用可加入或移出 IPO 白名单。
 * 列表在返回页面时刷新，白名单变化需要重启车机生效。
 */
class IpoAppsActivity : AppCompatActivity() {
    private lateinit var binding: ActivityIpoAppsBinding
    private val viewModel: IpoAppsViewModel by viewModels()
    private val adapter = IpoAppsAdapter()
    private var allApps: List<IpoAppItem> = emptyList()
    private var canToggle: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityIpoAppsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyAppThemeSystemBars()

        binding.backButton.setOnClickListener { finish() }
        binding.appsList.layoutManager = LinearLayoutManager(this)
        binding.appsList.adapter = adapter
        adapter.onToggle = { packageName, include ->
            viewModel.onToggleRequested(packageName, include)
        }
        binding.searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = applyFilter()
        })

        collectEvents()
        collectState()
    }

    override fun onResume() {
        super.onResume()
        viewModel.refresh()
    }

    private fun collectEvents() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.events.collect { event ->
                    if (event is AdbManagerEvent.ShowMessage) {
                        Toast.makeText(this@IpoAppsActivity, event.messageRes, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun collectState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    allApps = state.apps
                    canToggle = state.adbAvailable && !state.saving
                    binding.hintText.setText(if (state.adbAvailable) R.string.ipo_hint else R.string.ipo_adb_unavailable)
                    applyFilter(loading = state.loading)
                }
            }
        }
    }

    private fun applyFilter(loading: Boolean = false) {
        val query = binding.searchInput.text?.toString().orEmpty().trim().lowercase(Locale.getDefault())
        val filtered = if (query.isEmpty()) {
            allApps
        } else {
            allApps.filter {
                it.label.lowercase(Locale.getDefault()).contains(query) ||
                    it.packageName.lowercase(Locale.getDefault()).contains(query)
            }
        }
        adapter.submit(filtered, canToggle)
        binding.appsList.visibility = if (filtered.isEmpty()) View.GONE else View.VISIBLE
        binding.emptyText.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        binding.emptyText.setText(if (loading) R.string.ipo_loading else R.string.ipo_empty)
    }
}

private class IpoAppsAdapter : RecyclerView.Adapter<IpoAppsAdapter.ViewHolder>() {
    var onToggle: (String, Boolean) -> Unit = { _, _ -> }
    private var items: List<IpoAppItem> = emptyList()
    private var enabled: Boolean = false

    fun submit(newItems: List<IpoAppItem>, canToggle: Boolean) {
        items = newItems
        enabled = canToggle
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemIpoAppBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        with(holder.binding) {
            val fallback = ContextCompat.getDrawable(root.context, R.drawable.ic_setting_apps)
            appIcon.setImageDrawable(item.icon ?: fallback)
            appLabel.text = item.label
            appPackage.text = if (item.installed) {
                item.packageName
            } else {
                root.context.getString(R.string.ipo_not_installed) + " · " + item.packageName
            }
            appSwitch.setOnCheckedChangeListener(null)
            appSwitch.isChecked = item.whitelisted
            appSwitch.isEnabled = enabled
            appSwitch.setOnCheckedChangeListener { _, checked -> onToggle(item.packageName, checked) }
            root.setOnClickListener {
                if (enabled) appSwitch.toggle()
            }
            root.alpha = if (enabled) 1f else 0.6f
        }
    }

    class ViewHolder(val binding: ItemIpoAppBinding) : RecyclerView.ViewHolder(binding.root)
}
