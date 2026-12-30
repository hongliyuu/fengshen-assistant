package com.fengshen.assistant.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.fengshen.assistant.core.cleanupInvalidShortcuts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** 应用被卸载后立即清理对应快捷项；覆盖安装的替换过程不清理 */
class PackageRemovedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_PACKAGE_REMOVED) return
        if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
        val app = context.applicationContext as AssistantApp
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                cleanupInvalidShortcuts(app, app.graph.settingsStore)
            } catch (error: Exception) {
                Log.w(TAG, "cleanup shortcuts after package removed failed", error)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private companion object {
        const val TAG = "PackageRemovedReceiver"
    }
}
