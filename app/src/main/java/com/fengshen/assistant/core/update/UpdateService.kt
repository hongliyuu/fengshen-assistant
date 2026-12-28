package com.fengshen.assistant.core.update

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.fengshen.assistant.R
import com.fengshen.assistant.core.NotificationHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class UpdatePhase {
    IDLE,
    DOWNLOADING,
    VERIFYING,
    COMPLETED,
    FAILED,
}

data class UpdateDownloadState(
    val phase: UpdatePhase = UpdatePhase.IDLE,
    val versionCode: Long = 0L,
    val versionName: String = "",
    val progress: Int = 0,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val apkPath: String = "",
    val error: UpdateFailure? = null,
)

/** 更新包前台下载服务：支持切代理重试、校验、取消，退出页面后下载继续 */
class UpdateService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloadJob: Job? = null
    private var generation = 0

    override fun onCreate() {
        super.onCreate()
        NotificationHelper.createUpdateChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val manifest = intent.toManifest()
                if (manifest == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startForeground(
                    NotificationHelper.UPDATE_NOTIFICATION_ID,
                    buildNotification(
                        text = getString(
                            R.string.notification_update_downloading,
                            manifest.versionName,
                            0,
                        ),
                        percent = 0,
                        indeterminate = false,
                    ),
                )
                startDownload(manifest)
                return START_NOT_STICKY
            }

            ACTION_CANCEL -> {
                cancelDownload()
                return START_NOT_STICKY
            }
        }
        stopSelf()
        return START_NOT_STICKY
    }

    private fun startDownload(manifest: UpdateManifest) {
        downloadJob?.cancel()
        val jobGeneration = ++generation
        _state.value = UpdateDownloadState(
            phase = UpdatePhase.DOWNLOADING,
            versionCode = manifest.versionCode,
            versionName = manifest.versionName,
            totalBytes = manifest.apkSize,
        )
        downloadJob = scope.launch {
            var lastPercent = -1
            var lastNotifyAt = 0L
            try {
                val file = UpdateDownloader.download(applicationContext, manifest) { downloaded, total ->
                    val percent = if (total > 0) {
                        ((downloaded * 100) / total).toInt().coerceIn(0, 100)
                    } else {
                        0
                    }
                    val now = SystemClock.elapsedRealtime()
                    if (jobGeneration == generation && (percent != lastPercent || now - lastNotifyAt >= 500)) {
                        lastPercent = percent
                        lastNotifyAt = now
                        _state.value = UpdateDownloadState(
                            phase = UpdatePhase.DOWNLOADING,
                            versionCode = manifest.versionCode,
                            versionName = manifest.versionName,
                            progress = percent,
                            downloadedBytes = downloaded,
                            totalBytes = total,
                        )
                        notifyProgress(manifest, percent, indeterminate = false)
                    }
                }
                if (jobGeneration != generation) return@launch
                _state.value = UpdateDownloadState(
                    phase = UpdatePhase.VERIFYING,
                    versionCode = manifest.versionCode,
                    versionName = manifest.versionName,
                    progress = 100,
                    downloadedBytes = manifest.apkSize,
                    totalBytes = manifest.apkSize,
                )
                notifyProgress(manifest, 0, indeterminate = true)
                val verified = ApkVerifier.verify(applicationContext, file, manifest.versionCode)
                if (jobGeneration != generation) return@launch
                if (verified is ApkVerifier.Result.Invalid) {
                    file.delete()
                    throw UpdateException(verified.failure)
                }
                _state.value = UpdateDownloadState(
                    phase = UpdatePhase.COMPLETED,
                    versionCode = manifest.versionCode,
                    versionName = manifest.versionName,
                    progress = 100,
                    downloadedBytes = manifest.apkSize,
                    totalBytes = manifest.apkSize,
                    apkPath = file.absolutePath,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: UpdateException) {
                Log.w(TAG, "update failed: ${e.failure}", e)
                if (jobGeneration == generation) {
                    _state.value = UpdateDownloadState(
                        phase = UpdatePhase.FAILED,
                        versionCode = manifest.versionCode,
                        versionName = manifest.versionName,
                        error = e.failure,
                    )
                }
            } catch (e: Exception) {
                Log.w(TAG, "update failed unexpectedly", e)
                if (jobGeneration == generation) {
                    _state.value = UpdateDownloadState(
                        phase = UpdatePhase.FAILED,
                        versionCode = manifest.versionCode,
                        versionName = manifest.versionName,
                        error = UpdateFailure.NETWORK,
                    )
                }
            } finally {
                if (jobGeneration == generation) {
                    withContext(NonCancellable + Dispatchers.Main) {
                        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                        stopSelf()
                    }
                }
            }
        }
    }

    private fun cancelDownload() {
        generation++
        downloadJob?.cancel()
        downloadJob = null
        _state.value = UpdateDownloadState()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun notifyProgress(manifest: UpdateManifest, percent: Int, indeterminate: Boolean) {
        val text = if (indeterminate) {
            getString(R.string.notification_update_verifying)
        } else {
            getString(R.string.notification_update_downloading, manifest.versionName, percent)
        }
        val manager = getSystemService(android.app.NotificationManager::class.java)
        manager?.notify(
            NotificationHelper.UPDATE_NOTIFICATION_ID,
            buildNotification(text, percent, indeterminate),
        )
    }

    private fun buildNotification(text: String, percent: Int, indeterminate: Boolean) =
        NotificationHelper.buildUpdate(this, text, percent, indeterminate)

    override fun onDestroy() {
        generation++
        downloadJob?.cancel()
        val current = _state.value
        if (current.phase == UpdatePhase.DOWNLOADING || current.phase == UpdatePhase.VERIFYING) {
            _state.value = UpdateDownloadState()
        }
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun Intent.toManifest(): UpdateManifest? {
        val versionCode = getLongExtra(EXTRA_VERSION_CODE, 0L)
        val versionName = getStringExtra(EXTRA_VERSION_NAME).orEmpty()
        val apkUrl = getStringExtra(EXTRA_APK_URL).orEmpty()
        val apkSize = getLongExtra(EXTRA_APK_SIZE, 0L)
        val sha256 = getStringExtra(EXTRA_SHA256).orEmpty()
        if (versionCode <= 0 || versionName.isBlank() || apkUrl.isBlank() || apkSize <= 0 || sha256.isBlank()) {
            return null
        }
        return UpdateManifest(
            versionCode = versionCode,
            versionName = versionName,
            minSupportedVersionCode = 0L,
            force = false,
            apkUrl = apkUrl,
            apkSize = apkSize,
            sha256 = sha256,
            changelog = emptyList(),
            publishedAt = "",
        )
    }

    companion object {
        private const val TAG = "UpdateService"
        const val ACTION_START = "com.fengshen.assistant.action.UPDATE_START"
        const val ACTION_CANCEL = "com.fengshen.assistant.action.UPDATE_CANCEL"
        private const val EXTRA_VERSION_CODE = "version_code"
        private const val EXTRA_VERSION_NAME = "version_name"
        private const val EXTRA_APK_URL = "apk_url"
        private const val EXTRA_APK_SIZE = "apk_size"
        private const val EXTRA_SHA256 = "sha256"

        private val _state = MutableStateFlow(UpdateDownloadState())
        val state: StateFlow<UpdateDownloadState> = _state.asStateFlow()

        fun start(context: Context, manifest: UpdateManifest) {
            val intent = Intent(context, UpdateService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_VERSION_CODE, manifest.versionCode)
                .putExtra(EXTRA_VERSION_NAME, manifest.versionName)
                .putExtra(EXTRA_APK_URL, manifest.apkUrl)
                .putExtra(EXTRA_APK_SIZE, manifest.apkSize)
                .putExtra(EXTRA_SHA256, manifest.sha256)
            ContextCompat.startForegroundService(context, intent)
        }

        fun cancel(context: Context) {
            val intent = Intent(context, UpdateService::class.java).setAction(ACTION_CANCEL)
            runCatching { context.startService(intent) }
        }

        /** 重新发起检查时清掉上次失败状态，避免弹窗仍停留在旧的错误提示上 */
        fun clearFailure() {
            if (_state.value.phase == UpdatePhase.FAILED) {
                _state.value = UpdateDownloadState()
            }
        }
    }
}
