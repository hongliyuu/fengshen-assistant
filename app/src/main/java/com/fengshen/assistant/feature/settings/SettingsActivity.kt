package com.fengshen.assistant.feature.settings

import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fengshen.assistant.R
import com.fengshen.assistant.app.AssistantApp
import com.fengshen.assistant.core.AppTheme
import com.fengshen.assistant.core.applyAppThemeSystemBars
import com.fengshen.assistant.databinding.ActivitySettingsBinding
import kotlinx.coroutines.launch

/**
 * 应用级设置页：只负责全局主题。
 * 悬浮球等模块权限在开启对应功能时自动处理，不再在设置页单独放入口。
 */
class SettingsActivity : AppCompatActivity() {
    private lateinit var binding: ActivitySettingsBinding
    private val viewModel: SettingsViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        inflateContent()
        collectState()
    }

    /** 主题切换由 AppCompat 原地更新配置，不重建 Activity；这里只重新加载当前页布局和绑定 */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        inflateContent()
        renderState(viewModel.uiState.value)
    }

    private fun inflateContent() {
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyAppThemeSystemBars()

        binding.backButton.setOnClickListener { finish() }
        bindThemeControls()
    }

    override fun onStart() {
        super.onStart()
        (application as AssistantApp).graph.onAppPageStarted()
    }

    override fun onStop() {
        (application as AssistantApp).graph.onAppPageStopped()
        super.onStop()
    }

    private fun bindThemeControls() {
        binding.themeLight.setOnClickListener {
            viewModel.onAppThemeSelected(AppTheme.LIGHT)
            applyAppTheme(AppTheme.LIGHT)
        }
        binding.themeDark.setOnClickListener {
            viewModel.onAppThemeSelected(AppTheme.DARK)
            applyAppTheme(AppTheme.DARK)
        }
    }

    private fun applyAppTheme(theme: AppTheme) {
        val mode = if (theme == AppTheme.DARK) {
            AppCompatDelegate.MODE_NIGHT_YES
        } else {
            AppCompatDelegate.MODE_NIGHT_NO
        }
        if (AppCompatDelegate.getDefaultNightMode() != mode) {
            AppCompatDelegate.setDefaultNightMode(mode)
        }
        // DataStore 异步回写前先同步选中态，避免重建布局后短暂显示旧选项
        bindThemeSelection(theme)
    }

    private fun collectState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state -> renderState(state) }
            }
        }
    }

    private fun renderState(state: SettingsUiState) {
        bindThemeSelection(state.appTheme)
    }

    /** 主题二选一，复用分段胶囊样式；应用主题由应用内配置，不跟随系统 */
    private fun bindThemeSelection(theme: AppTheme) {
        val selectedColor = ContextCompat.getColor(this, R.color.accent)
        val normalColor = ContextCompat.getColor(this, R.color.text_secondary)
        val lightSelected = theme == AppTheme.LIGHT
        binding.themeLight.isSelected = lightSelected
        binding.themeLight.setBackgroundResource(if (lightSelected) R.drawable.bg_segment_selected else 0)
        binding.themeLight.setTextColor(if (lightSelected) selectedColor else normalColor)

        binding.themeDark.isSelected = !lightSelected
        binding.themeDark.setBackgroundResource(if (!lightSelected) R.drawable.bg_segment_selected else 0)
        binding.themeDark.setTextColor(if (!lightSelected) selectedColor else normalColor)
    }
}
