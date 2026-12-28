package com.fengshen.assistant.feature.adb

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.viewModels
import com.fengshen.assistant.core.BaseActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fengshen.assistant.R
import com.fengshen.assistant.core.LocalAdb
import com.fengshen.assistant.core.applyAppThemeSystemBars
import com.fengshen.assistant.databinding.ActivityAdbManagerBinding
import kotlinx.coroutines.launch

/**
 * ADB 管理页：展示本机 ADB 5555、无线 ADB、权限与命令执行。
 * 所有系统修改只在用户明确点击后执行，状态由 ViewModel 单向下发。
 */
class AdbManagerActivity : BaseActivity() {
    private lateinit var binding: ActivityAdbManagerBinding
    private val viewModel: AdbManagerViewModel by viewModels()
    private var suppressSwitchCallbacks = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAdbManagerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyAppThemeSystemBars()

        binding.backButton.setOnClickListener { finish() }
        bindListeners()
        collectEvents()
        collectState()
    }

    override fun onResume() {
        super.onResume()
        viewModel.refresh()
    }

    private fun bindListeners() {
        binding.adbSwitch.setOnCheckedChangeListener { _, checked ->
            if (!suppressSwitchCallbacks) viewModel.onAdbEnabledChanged(checked)
        }
        binding.wirelessSwitch.setOnCheckedChangeListener { _, checked ->
            if (!suppressSwitchCallbacks) viewModel.onWirelessEnabledChanged(checked)
        }
        binding.buttonGrantPermissions.setOnClickListener { viewModel.onGrantPermissionsRequested() }
        binding.buttonRunCommand.setOnClickListener {
            viewModel.onCommandRunRequested(binding.commandInput.text?.toString().orEmpty())
        }
        binding.buttonClearCommand.setOnClickListener {
            binding.commandInput.text?.clear()
            viewModel.onCommandOutputCleared()
        }
    }

    private fun collectEvents() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.events.collect { event ->
                    when (event) {
                        is AdbManagerEvent.OpenSystemSettings -> startActivity(event.intent)
                        is AdbManagerEvent.ShowMessage -> {
                            Toast.makeText(this@AdbManagerActivity, event.messageRes, Toast.LENGTH_SHORT).show()
                        }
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

    private fun render(state: AdbManagerUiState) {
        binding.adbErrorText.visibility = when {
            state.loading || state.adbState == LocalAdb.State.OK || state.hasRoot -> View.GONE
            else -> View.VISIBLE
        }
        binding.adbErrorText.setText(
            if (state.adbState == LocalAdb.State.AUTH_REQUIRED) {
                R.string.adb_auth_hint
            } else {
                R.string.adb_unavailable_hint
            },
        )

        if (!state.toggleInProgress) {
            suppressSwitchCallbacks = true
            binding.adbSwitch.isChecked = state.adbEnabled
            binding.wirelessSwitch.isChecked = state.wirelessEnabled
            suppressSwitchCallbacks = false
        }
        val canToggle = state.hasRoot && !state.loading && !state.toggleInProgress
        binding.adbSwitch.isEnabled = canToggle
        binding.wirelessSwitch.isEnabled = canToggle
        binding.adbSwitchHint.setText(
            if (state.hasRoot) R.string.adb_switch_hint else R.string.adb_root_unavailable_hint,
        )

        binding.wirelessStatus.text = if (state.wirelessEnabled) {
            getString(R.string.adb_wireless_status_enabled, LocalAdb.PORT)
        } else {
            getString(R.string.adb_wireless_status_disabled)
        }
        binding.wirelessAddresses.text = when {
            !state.wirelessEnabled -> getString(R.string.adb_wireless_disabled_hint)
            state.lanEndpoint.isBlank() -> getString(R.string.adb_no_addresses)
            else -> getString(R.string.adb_lan_connect_command, state.lanEndpoint)
        }

        binding.permissionStatus.text = getString(
            R.string.adb_permissions_status,
            getString(if (state.overlayGranted) R.string.adb_granted else R.string.adb_not_granted),
            getString(if (state.accessibilityGranted) R.string.adb_accessibility_enabled else R.string.adb_accessibility_disabled),
        )
        binding.buttonGrantPermissions.isEnabled = !state.loading

        binding.commandOutput.text = state.commandOutput
        binding.buttonRunCommand.isEnabled =
            state.adbState == LocalAdb.State.OK && !state.loading && !state.commandRunning
        binding.buttonRunCommand.setText(if (state.commandRunning) R.string.adb_command_running else R.string.adb_command_run)
        binding.buttonClearCommand.isEnabled = !state.loading && state.commandOutput.isNotEmpty()
    }
}
