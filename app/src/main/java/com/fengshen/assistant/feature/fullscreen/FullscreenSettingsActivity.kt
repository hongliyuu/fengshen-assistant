package com.fengshen.assistant.feature.fullscreen

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.fengshen.assistant.R
import com.fengshen.assistant.core.applyAppThemeSystemBars
import com.fengshen.assistant.databinding.ActivityFullscreenSettingsBinding
import com.fengshen.assistant.feature.apps.AppCategory
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import java.util.Locale

/** 全屏设置：按应用分类展示，支持单个设置与批量多选设置 */
class FullscreenSettingsActivity : AppCompatActivity() {
    private lateinit var binding: ActivityFullscreenSettingsBinding
    private val viewModel: FullscreenSettingsViewModel by viewModels()
    private val adapter = FullscreenAppAdapter(::onAppClick)

    private var allApps: List<FullscreenAppItem> = emptyList()
    private var filteredApps: List<FullscreenAppItem> = emptyList()
    private var perAppModes: Map<String, FullscreenMode> = emptyMap()
    private var selectedCategory: AppCategory = AppCategory.PERSONAL
    private var loading = true
    private var adbAvailable = true
    private var selectionMode = false
    private val selectedPackages = mutableSetOf<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFullscreenSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyAppThemeSystemBars()

        binding.backButton.setOnClickListener { finish() }
        binding.appsList.layoutManager = LinearLayoutManager(this)
        binding.appsList.adapter = adapter
        binding.searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = applyFilter()
        })
        binding.tabAll.setOnClickListener { switchCategory(AppCategory.ALL) }
        binding.tabPersonal.setOnClickListener { switchCategory(AppCategory.PERSONAL) }
        binding.tabSystem.setOnClickListener { switchCategory(AppCategory.SYSTEM) }
        binding.batchButton.setOnClickListener { enterSelectionMode() }
        binding.selectAllButton.setOnClickListener { toggleSelectAll() }
        binding.batchApplyButton.setOnClickListener { showBatchModeDialog() }
        binding.cancelSelectionButton.setOnClickListener { exitSelectionMode() }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.uiState.collect { state ->
                        allApps = state.apps
                        perAppModes = state.perAppModes
                        selectedCategory = state.selectedCategory
                        loading = state.loading
                        adbAvailable = state.adbAvailable
                        render()
                    }
                }
                launch {
                    viewModel.events.collect { event ->
                        when (event) {
                            is FullscreenEvent.ShowMessage -> Toast.makeText(
                                this@FullscreenSettingsActivity,
                                event.messageRes,
                                Toast.LENGTH_SHORT,
                            ).show()

                            FullscreenEvent.ShowRebootRequired -> showRebootDialog()
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refresh()
    }

    private fun render() {
        styleTab(binding.tabAll, selectedCategory == AppCategory.ALL)
        styleTab(binding.tabPersonal, selectedCategory == AppCategory.PERSONAL)
        styleTab(binding.tabSystem, selectedCategory == AppCategory.SYSTEM)
        binding.errorText.visibility = if (!adbAvailable) View.VISIBLE else View.GONE
        binding.listHeader.visibility = if (selectionMode) View.GONE else View.VISIBLE
        binding.selectionBar.visibility = if (selectionMode) View.VISIBLE else View.GONE
        val configuredCount = perAppModes.size
        binding.configuredText.text = if (configuredCount > 0) {
            getString(R.string.fullscreen_configured_count, configuredCount)
        } else {
            getString(R.string.fullscreen_configured_none)
        }
        binding.selectedCount.text = getString(R.string.fullscreen_selected_count, selectedPackages.size)
        applyFilter()
    }

    private fun switchCategory(category: AppCategory) {
        if (selectedCategory == category) return
        exitSelectionMode()
        viewModel.selectCategory(category)
    }

    private fun styleTab(tab: TextView, selected: Boolean) {
        val selectedColor = ContextCompat.getColor(this, R.color.accent)
        val normalColor = ContextCompat.getColor(this, R.color.text_secondary)
        tab.isSelected = selected
        tab.setBackgroundResource(if (selected) R.drawable.bg_segment_selected else 0)
        tab.setTextColor(if (selected) selectedColor else normalColor)
    }

    private fun applyFilter() {
        val query = binding.searchInput.text?.toString().orEmpty().trim().lowercase(Locale.getDefault())
        filteredApps = allApps.filter { app ->
            if (selectedCategory != AppCategory.ALL && app.category != selectedCategory) return@filter false
            if (query.isEmpty()) return@filter true
            app.label.lowercase(Locale.getDefault()).contains(query) ||
                app.packageName.lowercase(Locale.getDefault()).contains(query)
        }
        if (selectionMode) {
            val visiblePackages = filteredApps.map { it.packageName }.toSet()
            selectedPackages.retainAll(visiblePackages)
            binding.selectedCount.text = getString(R.string.fullscreen_selected_count, selectedPackages.size)
        }
        adapter.submit(filteredApps, perAppModes, selectionMode, selectedPackages)
        binding.appsList.visibility = if (filteredApps.isEmpty()) View.GONE else View.VISIBLE
        binding.emptyText.visibility = if (filteredApps.isEmpty()) View.VISIBLE else View.GONE
        binding.emptyText.setText(if (loading) R.string.fullscreen_loading else R.string.fullscreen_empty)
    }

    private fun enterSelectionMode() {
        if (filteredApps.isEmpty()) return
        selectionMode = true
        selectedPackages.clear()
        render()
    }

    private fun exitSelectionMode() {
        selectionMode = false
        selectedPackages.clear()
        render()
    }

    private fun toggleSelectAll() {
        val visiblePackages = filteredApps.map { it.packageName }
        if (visiblePackages.isNotEmpty() && selectedPackages.containsAll(visiblePackages)) {
            selectedPackages.clear()
        } else {
            selectedPackages.clear()
            selectedPackages.addAll(visiblePackages)
        }
        binding.selectedCount.text = getString(R.string.fullscreen_selected_count, selectedPackages.size)
        adapter.submit(filteredApps, perAppModes, selectionMode, selectedPackages)
    }

    private fun onAppClick(app: FullscreenAppItem) {
        if (selectionMode) {
            if (!selectedPackages.remove(app.packageName)) {
                selectedPackages.add(app.packageName)
            }
            binding.selectedCount.text = getString(R.string.fullscreen_selected_count, selectedPackages.size)
            adapter.submit(filteredApps, perAppModes, selectionMode, selectedPackages)
        } else {
            showSingleModeDialog(app)
        }
    }

    private fun showSingleModeDialog(app: FullscreenAppItem) {
        val modes = MODES
        val labels = modes.map { getString(it.labelRes()) }.toTypedArray()
        val current = perAppModes[app.packageName] ?: FullscreenMode.BOTH
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.fullscreen_select_mode_title, app.label))
            .setSingleChoiceItems(labels, modes.indexOf(current)) { dialog, which ->
                dialog.dismiss()
                viewModel.setPerAppMode(app.packageName, modes[which])
            }
            .setNegativeButton(R.string.file_manager_cancel, null)
            .show()
    }

    private fun showRebootDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.fullscreen_reboot_title)
            .setMessage(R.string.fullscreen_reboot_message)
            .setPositiveButton(R.string.fullscreen_reboot_confirm, null)
            .show()
    }

    private fun showBatchModeDialog() {
        if (selectedPackages.isEmpty()) {
            Toast.makeText(this, R.string.fullscreen_no_selection, Toast.LENGTH_SHORT).show()
            return
        }
        val packages = selectedPackages.toSet()
        val labels = MODES.map { getString(it.labelRes()) }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.fullscreen_batch_dialog_title, packages.size))
            .setSingleChoiceItems(labels, -1) { dialog, which ->
                dialog.dismiss()
                viewModel.applyBatch(packages, MODES[which])
                exitSelectionMode()
            }
            .setNegativeButton(R.string.file_manager_cancel, null)
            .show()
    }

    private companion object {
        val MODES = listOf(FullscreenMode.BOTH, FullscreenMode.BOTTOM_ONLY, FullscreenMode.FULL)
    }
}
