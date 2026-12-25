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
import com.fengshen.assistant.core.PermissionFlow
import com.fengshen.assistant.core.applyAppThemeSystemBars
import com.fengshen.assistant.databinding.ActivitySettingsBinding
import kotlinx.coroutines.launch

/**
 * 应用级设置页：只负责主题和全局权限入口。
 * 权限判断、DataStore 写入和系统页跳转分别由 ViewModel、设置存储和事件完成。
 */
class SettingsActivity : AppCompatActivity() {
    private lateinit var binding: ActivitySettingsBinding
    private val viewModel: SettingsViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        inflateContent()
        collectEvents()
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
        bindRows()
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

    override fun onResume() {
        super.onResume()
        viewModel.onScreenResumed()
    }

    private fun bindRows() {
        with(binding.rowOverlayPermission) {
            icon.setImageResource(R.drawable.ic_setting_overlay)
            rowTitle.text = getString(R.string.overlay_permission_title)
            root.setOnClickListener { viewModel.onOverlayPermissionRequested() }
        }
        with(binding.rowAccessibility) {
            icon.setImageResource(R.drawable.ic_setting_accessibility)
            rowTitle.text = getString(R.string.accessibility_permission_title)
            root.setOnClickListener { viewModel.onAccessibilityPermissionRequested() }
        }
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

    private fun collectEvents() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.events.collect { event ->
                    when (event) {
                        SettingsEvent.RequestOverlayPermission -> {
                            startActivity(PermissionFlow.overlaySettingsIntent(this@SettingsActivity))
                        }
                        SettingsEvent.RequestAccessibilityPermission -> {
                            startActivity(PermissionFlow.accessibilitySettingsIntent())
                        }
                    }
                }
            }
        }
    }

    private fun collectState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state -> renderState(state) }
            }
        }
    }

    private fun renderState(state: SettingsUiState) {
        binding.rowOverlayPermission.rowStatus.text = getString(
            if (state.overlayPermissionGranted) {
                R.string.permission_granted
            } else {
                R.string.permission_not_granted
            },
        )
        binding.rowAccessibility.rowStatus.text = getString(
            if (state.accessibilityEnabled) {
                R.string.accessibility_permission_enabled
            } else {
                R.string.accessibility_permission_disabled
            },
        )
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
