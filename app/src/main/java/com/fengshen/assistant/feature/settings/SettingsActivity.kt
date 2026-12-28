package com.fengshen.assistant.feature.settings

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.widget.TextView
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fengshen.assistant.R
import com.fengshen.assistant.app.AssistantApp
import com.fengshen.assistant.core.AppFontScale
import com.fengshen.assistant.core.AppFontScaleRuntime
import com.fengshen.assistant.core.AppTheme
import com.fengshen.assistant.core.BaseActivity
import com.fengshen.assistant.core.applyAppThemeSystemBars
import com.fengshen.assistant.core.update.UpdateCheckException
import com.fengshen.assistant.core.update.UpdateCheckFailure
import com.fengshen.assistant.core.update.UpdateManifest
import com.fengshen.assistant.core.update.UpdateRepository
import com.fengshen.assistant.core.update.UpdateService
import com.fengshen.assistant.databinding.ActivitySettingsBinding
import com.fengshen.assistant.feature.fullscreen.FullscreenSettingsActivity
import com.fengshen.assistant.feature.update.UpdateDialogController
import kotlinx.coroutines.launch

/**
 * 应用级设置页：全局主题与全屏设置入口。
 * 悬浮球等模块权限在开启对应功能时自动处理，不再在设置页单独放入口。
 */
class SettingsActivity : BaseActivity() {
    private lateinit var binding: ActivitySettingsBinding
    private val viewModel: SettingsViewModel by viewModels()
    private var updateDialog: UpdateDialogController? = null
    private var updateChecking = false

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
        binding.fullscreenCard.setOnClickListener {
            startActivity(Intent(this, FullscreenSettingsActivity::class.java))
        }
        binding.updateCard.setOnClickListener { checkForUpdate(manual = true) }
        renderUpdateSubtitle()
        bindThemeControls()
        bindFontScaleControls()
    }

    private fun renderUpdateSubtitle() {
        binding.updateSubtitle.text = if (updateChecking) {
            getString(R.string.update_checking)
        } else {
            val versionName = UpdateRepository.currentVersion(this).second
            getString(R.string.update_current_version, versionName)
        }
    }

    private fun checkForUpdate(manual: Boolean) {
        if (updateChecking) return
        updateChecking = true
        renderUpdateSubtitle()
        lifecycleScope.launch {
            val app = application as AssistantApp
            val result = UpdateRepository.check(this@SettingsActivity)
            updateChecking = false
            if (isFinishing || isDestroyed) return@launch
            renderUpdateSubtitle()
            result.onSuccess { info ->
                app.graph.settingsStore.setLastUpdateCheckAt(System.currentTimeMillis())
                if (info.available) {
                    showUpdateDialog(info.manifest)
                } else if (manual) {
                    Toast.makeText(this@SettingsActivity, R.string.update_latest, Toast.LENGTH_SHORT).show()
                }
            }.onFailure { error ->
                if (manual) {
                    val messageRes = when ((error as? UpdateCheckException)?.failure) {
                        UpdateCheckFailure.UNAVAILABLE -> R.string.update_unavailable
                        UpdateCheckFailure.INVALID -> R.string.update_manifest_invalid
                        else -> R.string.update_check_failed
                    }
                    Toast.makeText(this@SettingsActivity, messageRes, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showUpdateDialog(manifest: UpdateManifest) {
        updateDialog?.dismiss()
        UpdateService.clearFailure()
        updateDialog = UpdateDialogController(this, manifest) { updateDialog = null }.also { it.show() }
    }

    override fun onDestroy() {
        updateDialog?.dismiss()
        updateDialog = null
        super.onDestroy()
    }

    private fun bindFontScaleControls() {
        binding.fontSmall.setOnClickListener { applyFontScale(AppFontScale.SMALL) }
        binding.fontStandard.setOnClickListener { applyFontScale(AppFontScale.STANDARD) }
        binding.fontLarge.setOnClickListener { applyFontScale(AppFontScale.LARGE) }
        binding.fontExtraLarge.setOnClickListener { applyFontScale(AppFontScale.EXTRA_LARGE) }
        bindFontScaleSelection(AppFontScaleRuntime.current)
    }

    private fun applyFontScale(fontScale: AppFontScale) {
        if (AppFontScaleRuntime.current == fontScale) return
        viewModel.onAppFontScaleSelected(fontScale)
        applyAppFontScale(fontScale)
    }

    /** 字体档位原地生效：重新加载当前页布局，不重建 Activity */
    override fun onAppFontScaleChanged() {
        inflateContent()
        renderState(viewModel.uiState.value)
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
        bindFontScaleSelection(AppFontScaleRuntime.current)
    }

    /** 主题二选一，复用分段胶囊样式；应用主题由应用内配置，不跟随系统 */
    private fun bindThemeSelection(theme: AppTheme) {
        val lightSelected = theme == AppTheme.LIGHT
        bindSegmentOption(binding.themeLight, lightSelected)
        bindSegmentOption(binding.themeDark, !lightSelected)
    }

    private fun bindFontScaleSelection(fontScale: AppFontScale) {
        bindSegmentOption(binding.fontSmall, fontScale == AppFontScale.SMALL)
        bindSegmentOption(binding.fontStandard, fontScale == AppFontScale.STANDARD)
        bindSegmentOption(binding.fontLarge, fontScale == AppFontScale.LARGE)
        bindSegmentOption(binding.fontExtraLarge, fontScale == AppFontScale.EXTRA_LARGE)
    }

    private fun bindSegmentOption(tab: TextView, selected: Boolean) {
        val selectedColor = ContextCompat.getColor(this, R.color.accent)
        val normalColor = ContextCompat.getColor(this, R.color.text_secondary)
        tab.isSelected = selected
        tab.setBackgroundResource(if (selected) R.drawable.bg_segment_selected else 0)
        tab.setTextColor(if (selected) selectedColor else normalColor)
    }
}
