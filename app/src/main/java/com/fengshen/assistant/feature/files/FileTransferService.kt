package com.fengshen.assistant.feature.files

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.fengshen.assistant.R
import com.fengshen.assistant.core.LanNetwork
import com.fengshen.assistant.core.NotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class FileTransferState(
    val running: Boolean = false,
    val sharedPath: String = "",
    val url: String = "",
)

/** 局域网互传前台服务：固定共享启动目录，退出文件管理不影响，直到手动停止或进程结束。 */
class FileTransferService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private var server: FileTransferServer? = null
    private var startJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        NotificationHelper.createFileTransferChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopTransfer()
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                val sharedPath = intent.getStringExtra(EXTRA_SHARED_PATH).orEmpty()
                startForeground(
                    NotificationHelper.FILE_TRANSFER_NOTIFICATION_ID,
                    NotificationHelper.buildFileTransfer(this, sharedPath),
                )
                startServer(sharedPath)
                return START_NOT_STICKY
            }
        }
        stopSelf()
        return START_NOT_STICKY
    }

    private fun startServer(sharedPath: String) {
        if (sharedPath.isBlank()) {
            stopTransfer()
            stopSelf()
            return
        }
        val ip = LanNetwork.primaryIpv4()
        if (ip.isBlank()) {
            _events.tryEmit(R.string.file_manager_transfer_no_network)
            stopTransfer()
            stopSelf()
            return
        }
        startJob?.cancel()
        synchronized(lock) {
            server?.stop()
            server = null
        }
        _state.value = FileTransferState()
        startJob = scope.launch {
            val newServer = FileTransferServer(applicationContext, sharedPath)
            val started = runCatching { newServer.start() }.isSuccess
            if (!started) {
                _events.tryEmit(R.string.file_manager_transfer_start_failed)
                withContext(Dispatchers.Main) {
                    stopTransfer()
                    stopSelf()
                }
                return@launch
            }
            synchronized(lock) {
                server?.stop()
                server = newServer
            }
            _state.value = FileTransferState(
                running = true,
                sharedPath = sharedPath,
                url = "http://$ip:${newServer.port}/",
            )
        }
    }

    private fun stopTransfer() {
        startJob?.cancel()
        startJob = null
        synchronized(lock) {
            server?.stop()
            server = null
        }
        _state.value = FileTransferState()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
    }

    override fun onDestroy() {
        stopTransfer()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.fengshen.assistant.action.FILE_TRANSFER_START"
        const val ACTION_STOP = "com.fengshen.assistant.action.FILE_TRANSFER_STOP"
        private const val EXTRA_SHARED_PATH = "shared_path"

        private val _state = MutableStateFlow(FileTransferState())
        val state: StateFlow<FileTransferState> = _state.asStateFlow()

        private val _events = MutableSharedFlow<Int>(extraBufferCapacity = 1)
        val events: SharedFlow<Int> = _events.asSharedFlow()

        fun start(context: Context, sharedPath: String) {
            val intent = Intent(context, FileTransferService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_SHARED_PATH, sharedPath)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FileTransferService::class.java))
        }
    }
}
