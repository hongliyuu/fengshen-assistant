package com.fengshen.assistant.feature.update

import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fengshen.assistant.R
import com.fengshen.assistant.core.update.ApkVerifier
import com.fengshen.assistant.core.update.UpdateDownloadState
import com.fengshen.assistant.core.update.UpdateFailure
import com.fengshen.assistant.core.update.UpdateInstaller
import com.fengshen.assistant.core.update.UpdateManifest
import com.fengshen.assistant.core.update.UpdatePhase
import com.fengshen.assistant.core.update.UpdateRepository
import com.fengshen.assistant.core.update.UpdateService
import com.fengshen.assistant.databinding.DialogUpdateBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 更新弹窗：展示版本信息与更新内容，驱动前台下载服务并拉起安装 */
class UpdateDialogController(
    private val activity: AppCompatActivity,
    private val manifest: UpdateManifest,
    private val forceUpdate: Boolean,
    private val onDismissed: () -> Unit,
) {
    private enum class UiPhase { AVAILABLE, DOWNLOADING, VERIFYING, COMPLETED, FAILED, INSTALLING }

    private val binding = DialogUpdateBinding.inflate(LayoutInflater.from(activity))
    private var dialog: AlertDialog? = null
    private var observeJob: Job? = null
    private var uiPhase = UiPhase.AVAILABLE
    private var currentFailure: UpdateFailure? = null
    private var currentApkPath = ""
    private var installing = false

    fun show() {
        val currentVersion = UpdateRepository.currentVersion(activity).second
        val sizeText = Formatter.formatShortFileSize(activity, manifest.apkSize)
        binding.updateSubtitle.text = activity.getString(
            R.string.update_dialog_subtitle,
            manifest.versionName,
            sizeText,
            currentVersion,
        )
        if (manifest.changelog.isEmpty()) {
            binding.updateChangelogCard.visibility = View.GONE
        } else {
            binding.updateChangelog.text = manifest.changelog.joinToString("\n") { "· $it" }
        }
        binding.laterButton.setOnClickListener { onLaterClick() }
        binding.actionButton.setOnClickListener { onActionClick() }

        val alertDialog = MaterialAlertDialogBuilder(activity)
            .setView(binding.root)
            .create()
        alertDialog.setCanceledOnTouchOutside(false)
        alertDialog.setCancelable(!forceUpdate)
        alertDialog.setOnDismissListener {
            observeJob?.cancel()
            observeJob = null
            if (dialog === alertDialog) dialog = null
            onDismissed()
        }
        dialog = alertDialog
        alertDialog.window?.let { window ->
            window.attributes = window.attributes.apply {
                windowAnimations = R.style.Animation_Fengshen_Dialog
            }
        }
        alertDialog.show()
        alertDialog.window?.setLayout(resolveDialogWidth(), ViewGroup.LayoutParams.WRAP_CONTENT)
        render(UpdateService.state.value)
        observeState()
    }

    fun dismiss() {
        dialog?.dismiss()
    }

    private fun resolveDialogWidth(): Int {
        val resources = activity.resources
        val maxWidth = resources.getDimensionPixelSize(R.dimen.update_dialog_max_width)
        val sideMargin = resources.getDimensionPixelSize(R.dimen.space_page_horizontal)
        return minOf(resources.displayMetrics.widthPixels - sideMargin * 2, maxWidth)
    }

    private fun observeState() {
        observeJob = activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                UpdateService.state.collect { state -> render(state) }
            }
        }
    }

    private fun render(state: UpdateDownloadState) {
        if (dialog?.isShowing != true) return
        val sameVersion = state.versionCode == manifest.versionCode
        when {
            sameVersion && state.phase == UpdatePhase.DOWNLOADING -> renderDownloading(state)

            sameVersion && state.phase == UpdatePhase.VERIFYING -> renderVerifying()

            sameVersion && state.phase == UpdatePhase.COMPLETED && File(state.apkPath).exists() -> {
                if (installing) renderInstalling() else renderCompleted(state.apkPath)
            }

            sameVersion && state.phase == UpdatePhase.FAILED -> {
                if (!installing) renderFailed(state.error ?: UpdateFailure.NETWORK)
            }

            uiPhase == UiPhase.INSTALLING -> Unit
            else -> renderAvailable()
        }
    }

    private fun renderAvailable() {
        uiPhase = UiPhase.AVAILABLE
        currentFailure = null
        currentApkPath = ""
        binding.updateErrorCard.visibility = View.GONE
        binding.updateProgressCard.visibility = View.GONE
        setLaterButton(R.string.update_later, visible = !forceUpdate, enabled = true)
        binding.actionButton.visibility = View.VISIBLE
        binding.actionButton.text = activity.getString(R.string.update_now)
        binding.actionButton.isEnabled = !installing
    }

    private fun renderDownloading(state: UpdateDownloadState) {
        uiPhase = UiPhase.DOWNLOADING
        currentFailure = null
        binding.updateErrorCard.visibility = View.GONE
        binding.updateProgressCard.visibility = View.VISIBLE
        binding.updateStatusText.text = activity.getString(R.string.update_downloading_label)
        binding.updatePercentText.visibility = View.VISIBLE
        binding.updatePercentText.text = activity.getString(R.string.update_percent, state.progress)
        binding.updateProgress.visibility = View.VISIBLE
        binding.updateProgress.isIndeterminate = false
        binding.updateProgress.setProgressCompat(state.progress, true)
        binding.updateSizeText.visibility = View.VISIBLE
        binding.updateSizeText.text = activity.getString(
            R.string.update_size_progress,
            Formatter.formatShortFileSize(activity, state.downloadedBytes),
            Formatter.formatShortFileSize(activity, state.totalBytes),
        )
        setLaterButton(R.string.update_cancel_download, visible = true, enabled = true)
        binding.actionButton.visibility = View.GONE
    }

    private fun renderVerifying() {
        uiPhase = UiPhase.VERIFYING
        currentFailure = null
        binding.updateErrorCard.visibility = View.GONE
        binding.updateProgressCard.visibility = View.VISIBLE
        binding.updateStatusText.text = activity.getString(R.string.update_verifying)
        binding.updatePercentText.visibility = View.GONE
        binding.updateProgress.visibility = View.VISIBLE
        binding.updateProgress.isIndeterminate = true
        binding.updateSizeText.visibility = View.GONE
        setLaterButton(R.string.update_cancel_download, visible = true, enabled = true)
        binding.actionButton.visibility = View.GONE
    }

    private fun renderCompleted(apkPath: String) {
        uiPhase = UiPhase.COMPLETED
        currentFailure = null
        currentApkPath = apkPath
        binding.updateErrorCard.visibility = View.GONE
        binding.updateProgressCard.visibility = View.VISIBLE
        binding.updateStatusText.text = activity.getString(R.string.update_downloaded)
        binding.updatePercentText.visibility = View.GONE
        binding.updateProgress.visibility = View.GONE
        binding.updateSizeText.visibility = View.GONE
        setLaterButton(R.string.update_later, visible = !forceUpdate, enabled = true)
        binding.actionButton.visibility = View.VISIBLE
        binding.actionButton.text = activity.getString(R.string.update_install)
        binding.actionButton.isEnabled = !installing
    }

    private fun renderInstalling() {
        uiPhase = UiPhase.INSTALLING
        binding.updateErrorCard.visibility = View.GONE
        binding.updateProgressCard.visibility = View.VISIBLE
        binding.updateStatusText.text = activity.getString(R.string.update_installing)
        binding.updatePercentText.visibility = View.GONE
        binding.updateProgress.visibility = View.VISIBLE
        binding.updateProgress.isIndeterminate = true
        binding.updateSizeText.visibility = View.GONE
        setLaterButton(R.string.update_later, visible = !forceUpdate, enabled = false)
        binding.actionButton.visibility = View.GONE
    }

    private fun renderFailed(failure: UpdateFailure) {
        uiPhase = UiPhase.FAILED
        currentFailure = failure
        binding.updateProgressCard.visibility = View.GONE
        binding.updateErrorCard.visibility = View.VISIBLE
        binding.updateErrorText.text = activity.getString(failureMessageRes(failure))
        val fatal = failure == UpdateFailure.SIGNATURE || failure == UpdateFailure.PACKAGE
        setLaterButton(if (fatal) R.string.update_close else R.string.update_later, visible = true, enabled = true)
        if (fatal) {
            binding.actionButton.visibility = View.GONE
        } else {
            binding.actionButton.visibility = View.VISIBLE
            binding.actionButton.text = activity.getString(R.string.update_retry)
            binding.actionButton.isEnabled = true
        }
    }

    private fun setLaterButton(textRes: Int, visible: Boolean, enabled: Boolean) {
        binding.laterButton.visibility = if (visible) View.VISIBLE else View.GONE
        binding.laterButton.text = activity.getString(textRes)
        binding.laterButton.isEnabled = enabled
    }

    private fun onActionClick() {
        when (uiPhase) {
            UiPhase.AVAILABLE, UiPhase.FAILED -> {
                val failure = currentFailure
                if (uiPhase == UiPhase.FAILED && (failure == UpdateFailure.SIGNATURE || failure == UpdateFailure.PACKAGE)) {
                    return
                }
                UpdateService.start(activity, manifest)
                renderDownloading(
                    UpdateDownloadState(
                        phase = UpdatePhase.DOWNLOADING,
                        versionCode = manifest.versionCode,
                        versionName = manifest.versionName,
                        totalBytes = manifest.apkSize,
                    ),
                )
            }

            UiPhase.COMPLETED -> installCurrent()
            else -> Unit
        }
    }

    private fun onLaterClick() {
        when (uiPhase) {
            UiPhase.DOWNLOADING, UiPhase.VERIFYING -> {
                UpdateService.cancel(activity)
                renderAvailable()
            }

            else -> dialog?.dismiss()
        }
    }

    private fun installCurrent() {
        if (installing) return
        val path = currentApkPath
        if (path.isBlank()) return
        installing = true
        renderInstalling()
        activity.lifecycleScope.launch {
            val file = File(path)
            val verified = withContext(Dispatchers.IO) {
                ApkVerifier.verify(activity, file, manifest.versionCode)
            }
            if (verified is ApkVerifier.Result.Invalid) {
                withContext(Dispatchers.IO) { file.delete() }
                installing = false
                showToast(failureMessageRes(verified.failure))
                dialog?.dismiss()
                return@launch
            }
            val result = UpdateInstaller.install(activity, file)
            installing = false
            when (result) {
                UpdateInstaller.Result.InstallerOpened -> dialog?.dismiss()
                UpdateInstaller.Result.PermissionSettingsOpened -> {
                    showToast(R.string.update_install_permission)
                    if (dialog?.isShowing == true) render(UpdateService.state.value)
                }

                UpdateInstaller.Result.SilentInstalled -> {
                    showToast(R.string.update_installed_reopen)
                    dialog?.dismiss()
                }

                is UpdateInstaller.Result.Failed -> {
                    showToast(R.string.update_install_failed)
                    if (dialog?.isShowing == true) render(UpdateService.state.value)
                }
            }
        }
    }

    private fun showToast(res: Int) {
        if (activity.isFinishing || activity.isDestroyed) return
        Toast.makeText(activity, res, Toast.LENGTH_SHORT).show()
    }

    private fun failureMessageRes(failure: UpdateFailure): Int = when (failure) {
        UpdateFailure.NETWORK -> R.string.update_download_failed
        UpdateFailure.CHECKSUM -> R.string.update_checksum_failed
        UpdateFailure.SIGNATURE -> R.string.update_signature_mismatch
        UpdateFailure.PACKAGE -> R.string.update_package_invalid
    }
}
