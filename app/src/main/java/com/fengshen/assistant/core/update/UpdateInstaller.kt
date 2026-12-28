package com.fengshen.assistant.core.update

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.fengshen.assistant.core.LocalAdb
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 已授权未知来源时优先拉起系统安装器；未授权时走本机 ADB 的 pm install -r 静默安装，
 * 本机 ADB 不可用时再跳到系统授权页让用户手动开启。
 * 不主动用 appops 修改 REQUEST_INSTALL_PACKAGES，避免授权变更触发系统立即杀死当前进程。
 */
object UpdateInstaller {
    private const val SILENT_INSTALL_TIMEOUT_MS = 120_000

    sealed interface Result {
        data object InstallerOpened : Result
        data object PermissionSettingsOpened : Result
        data object SilentInstalled : Result
        data class Failed(val failure: UpdateFailure = UpdateFailure.PACKAGE) : Result
    }

    suspend fun install(activity: Activity, apkFile: File): Result = withContext(Dispatchers.IO) {
        if (!apkFile.exists()) return@withContext Result.Failed(UpdateFailure.PACKAGE)
        val context = activity.applicationContext
        val packageName = context.packageName
        val packageManager = context.packageManager
        val uri = runCatching {
            FileProvider.getUriForFile(context, "$packageName.fileprovider", apkFile)
        }.getOrNull() ?: return@withContext Result.Failed(UpdateFailure.PACKAGE)
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val hasSystemInstaller = installIntent.resolveActivity(packageManager) != null
        if (hasSystemInstaller && packageManager.canRequestPackageInstalls()) {
            val started = withContext(Dispatchers.Main) {
                runCatching { activity.startActivity(installIntent) }.isSuccess
            }
            if (started) return@withContext Result.InstallerOpened
        }
        val output = LocalAdb.execShell(
            "pm install -r ${shellQuote(apkFile.absolutePath)}",
            SILENT_INSTALL_TIMEOUT_MS,
        ).getOrNull().orEmpty()
        if (output.contains("Success", ignoreCase = true)) {
            return@withContext Result.SilentInstalled
        }
        if (hasSystemInstaller) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:$packageName"),
            )
            val opened = withContext(Dispatchers.Main) {
                runCatching { activity.startActivity(settingsIntent) }.isSuccess
            }
            if (opened) return@withContext Result.PermissionSettingsOpened
        }
        Result.Failed(UpdateFailure.PACKAGE)
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
