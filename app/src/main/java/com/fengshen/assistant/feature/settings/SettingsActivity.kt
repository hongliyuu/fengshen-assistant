package com.fengshen.assistant.feature.settings

import android.os.Bundle
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fengshen.assistant.R
import com.fengshen.assistant.core.FloatBallStyle
import com.fengshen.assistant.core.PermissionFlow
import com.fengshen.assistant.databinding.ActivitySettingsBinding
import kotlinx.coroutines.launch

/**
 * 设置页只承担视图职责：绑定布局、渲染 UiState、把点击转成 ViewModel 事件。
 * 权限判断、DataStore 写入和 Service 启停都不在这里完成。
 */
class SettingsActivity : AppCompatActivity() {
    private lateinit var binding: ActivitySettingsBinding
    private val viewModel: SettingsViewModel by viewModels()

    // 状态回流到 Switch 时会再次触发回调，用标记避免形成循环
    private var suppressSwitchCallback = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        bindRows()
        bindStyleOptions()
        collectEvents()
        collectState()
    }

    override fun onResume() {
        super.onResume()
        // 从系统权限页返回时刷新权限，ViewModel 会处理待开启续做
        viewModel.onScreenResumed()
    }

    private fun bindRows() {
        with(binding.rowFloatBall) {
            icon.setImageResource(R.drawable.ic_setting_float_ball)
            rowTitle.text = getString(R.string.float_ball_title)
            rowDescription.text = getString(R.string.float_ball_subtitle)
            rowSwitch.setOnCheckedChangeListener { _, checked ->
                if (suppressSwitchCallback) return@setOnCheckedChangeListener
                // 未授权时先回弹视觉开关；由 ViewModel 记录 pending 并发出跳授权事件
                if (checked && !viewModel.uiState.value.overlayPermissionGranted) {
                    suppressSwitchCallback = true
                    rowSwitch.isChecked = false
                    suppressSwitchCallback = false
                }
                viewModel.onFloatBallToggled(checked)
            }
            // 整行可点，扩大车机触控热区，实际仍走同一个开关事件
            root.setOnClickListener { rowSwitch.toggle() }
        }
        with(binding.rowOverlayPermission) {
            icon.setImageResource(R.drawable.ic_setting_overlay)
            rowTitle.text = getString(R.string.overlay_permission_title)
            rowAction.setOnClickListener { viewModel.onOverlayPermissionRequested() }
            root.setOnClickListener { viewModel.onOverlayPermissionRequested() }
        }
    }

    private fun bindStyleOptions() {
        binding.previewIos.setStyle(FloatBallStyle.IOS)
        binding.previewFengshen.setStyle(FloatBallStyle.FENGSHEN)
        binding.previewBlueStar.setStyle(FloatBallStyle.BLUE_STAR)
        binding.previewInk.setStyle(FloatBallStyle.INK)

        binding.optionIos.setOnClickListener {
            viewModel.onFloatBallStyleSelected(FloatBallStyle.IOS)
        }
        binding.optionFengshen.setOnClickListener {
            viewModel.onFloatBallStyleSelected(FloatBallStyle.FENGSHEN)
        }
        binding.optionBlueStar.setOnClickListener {
            viewModel.onFloatBallStyleSelected(FloatBallStyle.BLUE_STAR)
        }
        binding.optionInk.setOnClickListener {
            viewModel.onFloatBallStyleSelected(FloatBallStyle.INK)
        }
    }

    /** 一次性事件在 STARTED 期间收集，避免页面不可见时重复跳转或弹 Toast */
    private fun collectEvents() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.events.collect { event ->
                    when (event) {
                        SettingsEvent.RequestOverlayPermission -> {
                            startActivity(PermissionFlow.overlaySettingsIntent(this@SettingsActivity))
                        }
                        is SettingsEvent.ShowMessage -> {
                            Toast.makeText(this@SettingsActivity, event.messageRes, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
    }

    /** 渲染统一 UiState：开关、权限状态和悬浮球样式都由 ViewModel 提供 */
    private fun collectState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    suppressSwitchCallback = true
                    binding.rowFloatBall.rowSwitch.isChecked = state.floatBallEnabled
                    suppressSwitchCallback = false

                    binding.rowOverlayPermission.rowStatus.text = getString(
                        if (state.overlayPermissionGranted) {
                            R.string.permission_granted
                        } else {
                            R.string.permission_not_granted
                        },
                    )
                    binding.rowOverlayPermission.rowAction.text = getString(
                        if (state.overlayPermissionGranted) {
                            R.string.open_system_settings
                        } else {
                            R.string.grant_permission
                        },
                    )

                    bindStyleSelection(state.floatBallStyle)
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
