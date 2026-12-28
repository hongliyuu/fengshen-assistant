package com.fengshen.assistant.feature.apps

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.viewModels
import com.fengshen.assistant.core.BaseActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fengshen.assistant.R
import com.fengshen.assistant.core.applyAppThemeSystemBars
import com.fengshen.assistant.core.loadApplicationIcon
import com.fengshen.assistant.databinding.ActivityAppManagerBinding
import com.fengshen.assistant.databinding.ItemAppManageBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** 应用管理列表：搜索并进入应用详情 */
class AppManagerActivity : BaseActivity() {
    private lateinit var binding: ActivityAppManagerBinding
    private val viewModel: AppManagerViewModel by viewModels()
    private lateinit var adapter: AppManageAdapter
    private var allApps: List<ManagedAppItem> = emptyList()
    private var loading: Boolean = true
    private var selectedCategory: AppCategory = AppCategory.PERSONAL

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAppManagerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyAppThemeSystemBars()

        binding.backButton.setOnClickListener { finish() }
        adapter = AppManageAdapter(lifecycleScope)
        binding.appsList.layoutManager = LinearLayoutManager(this)
        binding.appsList.adapter = adapter
        adapter.onClick = { packageName ->
            startActivity(
                Intent(this, AppDetailActivity::class.java)
                    .putExtra(AppDetailActivity.EXTRA_PACKAGE_NAME, packageName),
            )
        }
        binding.searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = applyFilter()
        })
        binding.tabAll.setOnClickListener { viewModel.selectCategory(AppCategory.ALL) }
        binding.tabPersonal.setOnClickListener { viewModel.selectCategory(AppCategory.PERSONAL) }
        binding.tabSystem.setOnClickListener { viewModel.selectCategory(AppCategory.SYSTEM) }
        binding.tabPlugin.setOnClickListener { viewModel.selectCategory(AppCategory.PLUGIN) }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    allApps = state.apps
                    loading = state.loading
                    selectedCategory = state.selectedCategory
                    renderTabs()
                    applyFilter()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refresh()
    }

    private fun renderTabs() {
        styleTab(binding.tabAll, selectedCategory == AppCategory.ALL)
        styleTab(binding.tabPersonal, selectedCategory == AppCategory.PERSONAL)
        styleTab(binding.tabSystem, selectedCategory == AppCategory.SYSTEM)
        styleTab(binding.tabPlugin, selectedCategory == AppCategory.PLUGIN)
    }

    private fun styleTab(tab: android.widget.TextView, selected: Boolean) {
        val selectedColor = ContextCompat.getColor(this, R.color.accent)
        val normalColor = ContextCompat.getColor(this, R.color.text_secondary)
        tab.isSelected = selected
        tab.setBackgroundResource(if (selected) R.drawable.bg_segment_selected else 0)
        tab.setTextColor(if (selected) selectedColor else normalColor)
    }

    private fun applyFilter() {
        val query = binding.searchInput.text?.toString().orEmpty().trim().lowercase(Locale.getDefault())
        val filtered = allApps.filter { app ->
            if (selectedCategory != AppCategory.ALL && app.category != selectedCategory) return@filter false
            if (query.isEmpty()) return@filter true
            app.label.lowercase(Locale.getDefault()).contains(query) ||
                app.packageName.lowercase(Locale.getDefault()).contains(query)
        }
        adapter.submit(filtered)
        binding.appsList.visibility = if (filtered.isEmpty()) View.GONE else View.VISIBLE
        binding.emptyText.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        binding.emptyText.setText(if (loading) R.string.app_manager_loading else R.string.app_manager_empty)
    }
}

private class AppManageAdapter(
    private val scope: CoroutineScope,
) : RecyclerView.Adapter<AppManageAdapter.ViewHolder>() {
    var onClick: (String) -> Unit = {}
    private var items: List<ManagedAppItem> = emptyList()

    fun submit(newItems: List<ManagedAppItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemAppManageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding, scope, onClick)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    class ViewHolder(
        val binding: ItemAppManageBinding,
        private val scope: CoroutineScope,
        private val onClick: (String) -> Unit,
    ) : RecyclerView.ViewHolder(binding.root) {
        private var iconJob: Job? = null

        fun bind(item: ManagedAppItem) {
            iconJob?.cancel()
            val appContext = binding.root.context.applicationContext
            binding.appIcon.tag = item.packageName
            binding.appIcon.setImageDrawable(
                ContextCompat.getDrawable(appContext, R.drawable.ic_setting_apps),
            )
            binding.appLabel.text = item.label
            binding.appPackage.text = if (item.installed) {
                item.packageName
            } else {
                appContext.getString(R.string.app_manager_not_installed) + " · " + item.packageName
            }
            binding.root.setOnClickListener { onClick(item.packageName) }
            if (item.installed) {
                val iconSize = appContext.resources.getDimensionPixelSize(R.dimen.icon_size)
                val packageName = item.packageName
                iconJob = scope.launch {
                    val icon = withContext(Dispatchers.IO) {
                        loadApplicationIcon(appContext, packageName, iconSize)
                    }
                    if (binding.appIcon.tag == packageName) {
                        binding.appIcon.setImageDrawable(
                            icon ?: ContextCompat.getDrawable(appContext, R.drawable.ic_setting_apps),
                        )
                    }
                }
            }
        }
    }
}
