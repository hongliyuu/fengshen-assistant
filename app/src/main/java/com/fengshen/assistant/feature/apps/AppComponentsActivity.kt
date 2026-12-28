package com.fengshen.assistant.feature.apps

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fengshen.assistant.R
import com.fengshen.assistant.core.applyAppThemeSystemBars
import com.fengshen.assistant.databinding.ActivityAppComponentsBinding
import com.fengshen.assistant.databinding.ItemComponentGroupBinding
import com.fengshen.assistant.databinding.ItemComponentRowBinding
import kotlinx.coroutines.launch

/** 应用组件只读列表：页面、服务、广播接收器、内容提供器 */
class AppComponentsActivity : AppCompatActivity() {
    private lateinit var binding: ActivityAppComponentsBinding
    private val viewModel: AppComponentsViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAppComponentsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyAppThemeSystemBars()

        binding.backButton.setOnClickListener { finish() }
        viewModel.setPackage(intent.getStringExtra(EXTRA_PACKAGE_NAME).orEmpty())
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state -> render(state) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refresh()
    }

    private fun render(state: AppComponentsUiState) {
        binding.componentsPackage.text = state.packageName
        binding.componentsContainer.removeAllViews()
        val empty = !state.loading && state.groups.isEmpty()
        binding.componentsEmpty.visibility = if (empty) View.VISIBLE else View.GONE
        binding.componentsScroll.visibility = if (empty || state.loading) View.GONE else View.VISIBLE
        if (state.loading) return
        state.groups.forEach { group ->
            val groupBinding = ItemComponentGroupBinding.inflate(
                LayoutInflater.from(this),
                binding.componentsContainer,
                false,
            )
            groupBinding.groupTitle.text = getString(
                R.string.app_components_header,
                getString(group.titleRes),
                group.items.size,
            )
            group.items.forEach { item ->
                val rowBinding = ItemComponentRowBinding.inflate(
                    LayoutInflater.from(this),
                    groupBinding.groupRows,
                    false,
                )
                rowBinding.componentName.text = item.name
                rowBinding.componentState.setText(
                    if (item.enabled) R.string.app_component_enabled else R.string.app_component_disabled,
                )
                rowBinding.componentState.setTextColor(
                    getColor(if (item.enabled) R.color.accent else R.color.text_secondary),
                )
                groupBinding.groupRows.addView(rowBinding.root)
            }
            binding.componentsContainer.addView(groupBinding.root)
        }
    }

    companion object {
        const val EXTRA_PACKAGE_NAME = "package_name"
    }
}
