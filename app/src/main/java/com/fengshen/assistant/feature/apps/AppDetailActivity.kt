package com.fengshen.assistant.feature.apps

import android.os.Bundle
import android.view.View
import android.widget.CompoundButton
import android.widget.Toast
import androidx.activity.viewModels
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fengshen.assistant.R
import com.fengshen.assistant.core.applyAppThemeSystemBars
import com.fengshen.assistant.databinding.ActivityAppDetailBinding
import com.fengshen.assistant.databinding.ItemSettingToggleBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

/** 单个应用详情：启动、强停、清数据、卸载以及权限与休眠保活 */
class AppDetailActivity : AppCompatActivity() {
    private lateinit var binding: ActivityAppDetailBinding
    private val viewModel: AppDetailViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAppDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyAppThemeSystemBars()

        val packageName = intent.getStringExtra(EXTRA_PACKAGE_NAME).orEmpty()
        viewModel.setPackage(packageName)

        binding.backButton.setOnClickListener { finish() }
        bindStaticRows()
        bindListeners()
        collectEvents()
        collectState()
    }

    override fun onResume() {
        super.onResume()
        viewModel.refresh()
    }

    private fun bindStaticRows() {
        bindToggleRow(
            row = binding.rowBootStart,
            iconRes = R.drawable.ic_setting_apps,
            titleRes = R.string.app_detail_permission_boot_start,
        )
        bindToggleRow(
            row = binding.rowOverlay,
            iconRes = R.drawable.ic_setting_float_ball,
            titleRes = R.string.app_detail_permission_overlay,
        )
        bindToggleRow(
            row = binding.rowBackground,
            iconRes = R.drawable.ic_setting_apps,
            titleRes = R.string.app_detail_permission_background,
        )
        bindToggleRow(
            row = binding.rowDeviceIdle,
            iconRes = R.drawable.ic_setting_adb,
            titleRes = R.string.app_detail_permission_deviceidle,
        )
        bindToggleRow(
            row = binding.rowAccessibility,
            iconRes = R.drawable.ic_menu_settings,
            titleRes = R.string.app_detail_permission_accessibility,
        )
        bindToggleRow(
            row = binding.rowIpo,
            iconRes = R.drawable.ic_setting_apps,
            titleRes = R.string.app_detail_permission_ipo,
        )
        binding.rowOverlay.rowDescription.setText(R.string.app_detail_permission_overlay_desc)
        binding.rowBackground.rowDescription.setText(R.string.app_detail_permission_background_desc)
        binding.rowDeviceIdle.rowDescription.setText(R.string.app_detail_permission_deviceidle_desc)
        binding.rowIpo.rowDescription.setText(R.string.app_detail_permission_ipo_desc)
    }

    private fun bindToggleRow(
        row: ItemSettingToggleBinding,
        iconRes: Int,
        @StringRes titleRes: Int,
    ) {
        row.icon.setImageResource(iconRes)
        row.rowTitle.setText(titleRes)
    }

    private fun bindListeners() {
        binding.rowBootStart.rowSwitch.setOnCheckedChangeListener { _: CompoundButton, checked: Boolean ->
            viewModel.onBootStartToggled(checked)
        }
        binding.rowOverlay.rowSwitch.setOnCheckedChangeListener { _: CompoundButton, checked: Boolean ->
            viewModel.onOverlayToggled(checked)
        }
        binding.rowBackground.rowSwitch.setOnCheckedChangeListener { _: CompoundButton, checked: Boolean ->
            viewModel.onBackgroundToggled(checked)
        }
        binding.rowDeviceIdle.rowSwitch.setOnCheckedChangeListener { _: CompoundButton, checked: Boolean ->
            viewModel.onDeviceIdleToggled(checked)
        }
        binding.rowAccessibility.rowSwitch.setOnCheckedChangeListener { _: CompoundButton, checked: Boolean ->
            viewModel.onAccessibilityToggled(checked)
        }
        binding.rowIpo.rowSwitch.setOnCheckedChangeListener { _: CompoundButton, checked: Boolean ->
            viewModel.onIpoToggled(checked)
        }
        bindRowClick(binding.rowBootStart)
        bindRowClick(binding.rowOverlay)
        bindRowClick(binding.rowBackground)
        bindRowClick(binding.rowDeviceIdle)
        bindRowClick(binding.rowAccessibility)
        bindRowClick(binding.rowIpo)

        binding.buttonLaunch.setOnClickListener { viewModel.onLaunchRequested() }
        binding.buttonForceStop.setOnClickListener {
            confirm(
                R.string.app_detail_force_stop,
                R.string.app_detail_force_stop_confirm,
            ) { viewModel.onForceStopRequested() }
        }
        binding.buttonClearData.setOnClickListener {
            confirm(
                R.string.app_detail_clear_data,
                R.string.app_detail_clear_confirm,
            ) { viewModel.onClearDataRequested() }
        }
        binding.buttonUninstall.setOnClickListener {
            confirm(
                R.string.app_detail_uninstall,
                R.string.app_detail_uninstall_confirm,
            ) { viewModel.onUninstallRequested() }
        }
    }

    private fun bindRowClick(row: ItemSettingToggleBinding) {
        row.root.setOnClickListener {
            if (row.rowSwitch.isEnabled) row.rowSwitch.toggle()
        }
    }

    private fun collectEvents() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.events.collect { event ->
                    when (event) {
                        is AppDetailEvent.ShowMessage -> {
                            Toast.makeText(this@AppDetailActivity, event.messageRes, Toast.LENGTH_SHORT).show()
                        }

                        is AppDetailEvent.LaunchApp -> startActivity(event.intent)
                        AppDetailEvent.Finished -> finish()
                    }
                }
            }
        }
    }

    private fun collectState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state -> render(state) }
            }
        }
    }

    private fun render(state: AppDetailUiState) {
        binding.appLabel.text = state.label
        binding.appPackage.text = state.packageName
        binding.appIcon.setImageDrawable(
            state.icon ?: ContextCompat.getDrawable(this, R.drawable.ic_setting_apps),
        )
        binding.appStateText.setText(
            if (state.stopped) R.string.app_detail_state_stopped else R.string.app_detail_state_normal,
        )
        binding.detailHint.setText(
            if (state.isCoreSystem) R.string.app_detail_core_system_hint else R.string.adb_unavailable_hint,
        )
        binding.detailHint.setTextColor(
            getColor(if (state.isCoreSystem) R.color.text_secondary else R.color.error),
        )
        binding.detailHint.visibility = if (!state.loading && (state.isCoreSystem || !state.adbAvailable)) {
            View.VISIBLE
        } else {
            View.GONE
        }

        val canOperate = state.installed && !state.isCoreSystem && !state.saving
        binding.buttonLaunch.isEnabled = state.installed && !state.saving
        binding.buttonForceStop.isEnabled = state.adbAvailable && canOperate
        binding.buttonClearData.isEnabled = state.adbAvailable && canOperate
        binding.buttonUninstall.visibility = if (state.isSystem) View.GONE else View.VISIBLE
        binding.buttonUninstall.isEnabled = state.adbAvailable && canOperate

        val canPermission = state.adbAvailable && canOperate
        bindSwitch(
            binding.rowBootStart,
            state.bootStartEnabled,
            canPermission && state.hasBootReceiver,
        )
        binding.rowBootStart.rowDescription.setText(
            if (state.hasBootReceiver) {
                R.string.app_detail_permission_boot_start_desc
            } else {
                R.string.app_detail_permission_boot_start_unavailable
            },
        )
        bindSwitch(binding.rowOverlay, state.overlayAllowed, canPermission)
        bindSwitch(binding.rowBackground, state.backgroundAllowed, canPermission)
        bindSwitch(binding.rowDeviceIdle, state.deviceIdleWhitelisted, canPermission)
        bindSwitch(
            binding.rowAccessibility,
            state.accessibilityEnabled,
            canPermission && state.hasAccessibilityService,
        )
        binding.rowAccessibility.rowDescription.setText(
            if (state.hasAccessibilityService) {
                R.string.app_detail_permission_accessibility_desc
            } else {
                R.string.app_detail_permission_accessibility_unavailable
            },
        )
        bindSwitch(binding.rowIpo, state.ipoWhitelisted, state.adbAvailable && !state.isCoreSystem && !state.saving)
    }

    private fun bindSwitch(row: ItemSettingToggleBinding, checked: Boolean, enabled: Boolean) {
        val contentAlpha = if (enabled) 1f else 0.5f
        row.rowSwitch.setOnCheckedChangeListener(null)
        row.rowSwitch.isChecked = checked
        row.rowSwitch.isEnabled = enabled
        row.root.isEnabled = enabled
        row.icon.alpha = contentAlpha
        row.rowTitle.alpha = contentAlpha
        row.rowDescription.alpha = contentAlpha
    }

    private fun confirm(
        @StringRes titleRes: Int,
        @StringRes messageRes: Int,
        onConfirm: () -> Unit,
    ) {
        val label = viewModel.uiState.value.label
        MaterialAlertDialogBuilder(this)
            .setTitle(titleRes)
            .setMessage(getString(messageRes, label))
            .setPositiveButton(R.string.common_confirm) { _, _ -> onConfirm() }
            .setNegativeButton(R.string.common_cancel, null)
            .show()
    }

    companion object {
        const val EXTRA_PACKAGE_NAME = "package_name"
    }
}
