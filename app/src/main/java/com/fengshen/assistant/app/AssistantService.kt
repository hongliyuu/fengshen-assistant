package com.fengshen.assistant.app

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import com.fengshen.assistant.core.Module
import com.fengshen.assistant.core.NotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * 唯一前台服务，也是模块生命周期的唯一执行者。
 * UI 只写设置，不直接 stopService；所有模块关闭后服务自行停止，避免双方竞争。
 */
class AssistantService : Service() {
    // 模块启停集中在主线程协程，避免并发切换同一模块
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // 只记录真正 onStart 成功的模块；失败模块不进入集合，后续可因设置变化重试
    private val running = mutableSetOf<String>()
    private var observeJob: Job? = null

    private val modules: List<Module>
        get() = (application as AssistantApp).graph.modules

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        // Android 要求 startForegroundService 后尽快进入前台，通知渠道必须先创建
        NotificationHelper.createChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 每次 startForegroundService 都要调用 startForeground，服务已在前台时重复启动也不能省略
        startForeground(NotificationHelper.NOTIFICATION_ID, NotificationHelper.build(this))
        // 重复 start 时复用已有观察协程，避免同一份模块状态被多次收集
        if (observeJob == null) {
            observeJob = scope.launch { observeModules() }
        }
        // START_STICKY：被系统回收后按原 Intent 重建服务，模块再由设置流重新拉起
        return START_STICKY
    }

    /**
     * 监听所有模块的 enabled 流，按配置增量启停。
     * 单个模块失败只记录日志并保持未运行，不影响其他模块和服务存活。
     */
    private suspend fun observeModules() {
        val current = modules
        if (current.isEmpty()) return
        val flows = current.map { it.enabled }
        combine(*flows.toTypedArray()) { states -> states.toList() }
            .collect { states ->
                current.forEachIndexed { index, module ->
                    val shouldRun = states[index]
                    val isRunning = module.id in running
                    if (shouldRun && !isRunning) {
                        runCatching { module.onStart() }
                            .onSuccess { running += module.id }
                            .onFailure { Log.w(TAG, "start ${module.id} failed", it) }
                    } else if (!shouldRun && isRunning) {
                        runCatching { module.onStop() }
                        running -= module.id
                    }
                }
                // 无任何模块启用时自行停止，UI 不直接 stopService
                if (states.none { it }) {
                    stopSelf()
                }
            }
    }

    /** 注销前停掉仍运行的模块，同时移除前台通知 */
    override fun onDestroy() {
        observeJob = null
        scope.cancel()
        modules.forEach { module ->
            if (running.remove(module.id)) {
                runCatching { module.onStop() }
            }
        }
        // 仅当前实例仍有效时移除前台通知，避免旧实例销毁时清掉新实例的前台标志
        if (activeInstance === this) {
            activeInstance = null
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "AssistantService"

        @Volatile
        private var activeInstance: AssistantService? = null

        /** 设置写入 true 或开机检查通过后，由此启动前台服务 */
        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, AssistantService::class.java),
            )
        }
    }
}
