package com.fengshen.assistant.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.fengshen.assistant.feature.home.HomeActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 开机自启入口：悬浮球默认开启，开机时只要模块已启用就拉起前台服务。
 *
 * 注意：新装或恢复出厂后应用处于 stopped 状态，
 * 用户未手动打开过一次前系统不会投递 BOOT_COMPLETED。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            launchHomeAfterUpdate(context)
            return
        }
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val appContext = context.applicationContext
        val app = appContext as AssistantApp
        // BOOT_COMPLETED 回调在主线程，读取 DataStore 是挂起操作，必须用 goAsync 延后完成
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                // Android 11 上 BOOT_COMPLETED 是后台启动前台服务的豁免场景
                if (app.graph.settingsStore.selfBootStartEnabled.first() &&
                    app.graph.modules.any { it.enabled.first() }
                ) {
                    AssistantService.start(appContext)
                }
            } catch (error: Exception) {
                Log.w(TAG, "boot start check failed", error)
            } finally {
                // goAsync 后必须调用 finish，否则系统会判定广播超时
                pendingResult.finish()
            }
        }
    }

    /** 升级安装会结束当前进程，收到包替换广播后自动拉起首页 */
    private fun launchHomeAfterUpdate(context: Context) {
        val launchIntent = Intent(context, HomeActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        runCatching { context.startActivity(launchIntent) }
            .onFailure { Log.w(TAG, "launch home after update failed", it) }
    }

    private companion object {
        const val TAG = "BootReceiver"
    }
}
