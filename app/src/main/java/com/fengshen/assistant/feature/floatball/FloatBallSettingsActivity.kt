package com.fengshen.assistant.feature.floatball

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.viewModels
import com.fengshen.assistant.core.BaseActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fengshen.assistant.R
import com.fengshen.assistant.core.FloatBallStyle
import com.fengshen.assistant.core.applyAppThemeSystemBars
import com.fengshen.assistant.databinding.ActivityFloatBallSettingsBinding
import com.fengshen.assistant.feature.shortcuts.ShortcutManagerActivity
import com.google.android.material.slider.Slider
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 悬浮球功能页，只负责渲染悬浮球模块自己的状态和转发操作。
 * 权限校验、DataStore 写入和服务启停由 ViewModel 与模块处理。
 */
class FloatBallSettingsActivity : BaseActivity() {
    private lateinit var binding: ActivityFloatBallSettingsBinding
    private val viewModel: FloatBallSettingsViewModel by viewModels()

    // 状态回流到 Switch 时会再次触发回调，用标记避免形成循环
    private var suppressSwitchCallback = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFloatBallSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyAppThemeSystemBars()

        binding.backButton.setOnClickListener { finish() }
        bindRows()
        bindStyleOptions()
        collectEvents()
        collectState()
    }

    override fun onResume() {
        super.onResume()
        viewModel.onScreenResumed()
    }

    private fun bindRows() {
        with(binding.rowFloatBall) {
            icon.setImageResource(R.drawable.ic_setting_float_ball)
            rowTitle.text = getString(R.string.float_ball_title)
            rowDescription.text = getString(R.string.float_ball_subtitle)
            rowSwitch.setOnCheckedChangeListener { _, checked ->
                if (suppressSwitchCallback) return@setOnCheckedChangeListener
                // 未授权时先回弹视觉开关；ViewModel 会尝试本机 ADB 自授权，成功后由状态回流开启
                if (checked && !viewModel.uiState.value.overlayPermissionGranted) {
                    suppressSwitchCallback = true
                    rowSwitch.isChecked = false
                    suppressSwitchCallback = false
                }
                viewModel.onFloatBallToggled(checked)
            }
            root.setOnClickListener { rowSwitch.toggle() }
        }
        with(binding.rowShortcutMenu) {
            icon.setImageResource(R.drawable.ic_setting_apps)
            rowTitle.text = getString(R.string.shortcut_menu_title)
            root.setOnClickListener { viewModel.onShortcutManagerRequested() }
        }
    }

    private fun bindStyleOptions() {
        binding.previewIos.setStyle(FloatBallStyle.IOS)
        binding.previewFengshen.setStyle(FloatBallStyle.FENGSHEN)
        binding.previewBlueStar.setStyle(FloatBallStyle.BLUE_STAR)
        binding.previewInk.setStyle(FloatBallStyle.INK)

        binding.optionIos.setOnClickListener { viewModel.onFloatBallStyleSelected(FloatBallStyle.IOS) }
        binding.optionFengshen.setOnClickListener { viewModel.onFloatBallStyleSelected(FloatBallStyle.FENGSHEN) }
        binding.optionBlueStar.setOnClickListener { viewModel.onFloatBallStyleSelected(FloatBallStyle.BLUE_STAR) }
        binding.optionInk.setOnClickListener { viewModel.onFloatBallStyleSelected(FloatBallStyle.INK) }

        binding.ballSizeSlider.addOnChangeListener { _, value, fromUser ->
            if (fromUser) viewModel.onFloatBallSizeChanged(value.roundToInt())
        }
        binding.ballSizeSlider.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) = Unit

            override fun onStopTrackingTouch(slider: Slider) {
                viewModel.onFloatBallSizeChangeFinished(slider.value.roundToInt())
            }
        })
        binding.ballOpacitySlider.addOnChangeListener { _, value, fromUser ->
            if (fromUser) viewModel.onFloatBallAlphaChanged(value.roundToInt())
        }
        binding.ballOpacitySlider.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) = Unit

            override fun onStopTrackingTouch(slider: Slider) {
                viewModel.onFloatBallAlphaChangeFinished(slider.value.roundToInt())
            }
        })
    }

    private fun collectEvents() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.events.collect { event ->
                    when (event) {
                        FloatBallSettingsEvent.OpenShortcutManager -> {
                            startActivity(Intent(this@FloatBallSettingsActivity, ShortcutManagerActivity::class.java))
                        }
                        is FloatBallSettingsEvent.OpenSystemSettings -> {
                            startActivity(event.intent)
                        }
                        is FloatBallSettingsEvent.ShowMessage -> {
                            Toast.makeText(this@FloatBallSettingsActivity, event.messageRes, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
    }

    private fun collectState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    suppressSwitchCallback = true
                    binding.rowFloatBall.rowSwitch.isChecked = state.floatBallEnabled
                    suppressSwitchCallback = false

                    binding.rowShortcutMenu.rowStatus.text = if (state.shortcutCount == 0) {
                        getString(R.string.shortcut_menu_empty)
                    } else {
                        getString(R.string.shortcut_menu_count, state.shortcutCount)
                    }

                    bindStyleSelection(state.floatBallStyle)
                    if (binding.ballSizeSlider.value != state.floatBallSizeDp.toFloat()) {
                        binding.ballSizeSlider.value = state.floatBallSizeDp.toFloat()
                    }
                    if (binding.ballOpacitySlider.value != state.floatBallAlphaPercent.toFloat()) {
                        binding.ballOpacitySlider.value = state.floatBallAlphaPercent.toFloat()
                    }
                    val previewAlpha = state.floatBallAlphaPercent / 100f
                    binding.previewIos.alpha = previewAlpha
                    binding.previewFengshen.alpha = previewAlpha
                    binding.previewBlueStar.alpha = previewAlpha
                    binding.previewInk.alpha = previewAlpha
                }
            }
        }
    }

    /** 选中样式用外圈和强调色文字标记，避免只靠颜色区分，也便于车机上一眼识别 */
    private fun bindStyleSelection(selected: FloatBallStyle) {
        binding.previewIos.isSelected = selected == FloatBallStyle.IOS
        binding.previewFengshen.isSelected = selected == FloatBallStyle.FENGSHEN
        binding.previewBlueStar.isSelected = selected == FloatBallStyle.BLUE_STAR
        binding.previewInk.isSelected = selected == FloatBallStyle.INK

        binding.labelIos.setTextColor(getColor(if (selected == FloatBallStyle.IOS) R.color.accent else R.color.text_primary))
        binding.labelFengshen.setTextColor(getColor(if (selected == FloatBallStyle.FENGSHEN) R.color.accent else R.color.text_primary))
        binding.labelBlueStar.setTextColor(getColor(if (selected == FloatBallStyle.BLUE_STAR) R.color.accent else R.color.text_primary))
        binding.labelInk.setTextColor(getColor(if (selected == FloatBallStyle.INK) R.color.accent else R.color.text_primary))
    }
}
