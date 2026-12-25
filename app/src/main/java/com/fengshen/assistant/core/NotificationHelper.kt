package com.fengshen.assistant.core

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.fengshen.assistant.R
import com.fengshen.assistant.feature.settings.SettingsActivity

/**
 * 前台服务通知：低重要性、常驻、点击回到设置页。
 * 使用低重要性和 onlyAlertOnce，避免每次启动反复响铃打断驾驶。
 */
object NotificationHelper {
    // 换新渠道 ID 以便老版本已创建的渠道也能应用“不显示角标”配置
    const val CHANNEL_ID = "assistant_service"
    private const val LEGACY_CHANNEL_ID = "assistant"
    const val NOTIFICATION_ID = 1

    /** Android 8+ 必须先建通知渠道，否则前台通知不会显示；关闭角标避免桌面图标右上角出现小圆点 */
    fun createChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        // 清理旧渠道，避免设置页残留两个同名通知类别
        runCatching { manager.deleteNotificationChannel(LEGACY_CHANNEL_ID) }
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    /** 服务 onCreate 后立即用于 startForeground，满足尽快进入前台的要求 */
    fun build(context: Context) =
        NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.notification_title))
            .setContentText(context.getString(R.string.notification_text))
            .setContentIntent(
                PendingIntent.getActivity(
                    context,
                    0,
                    Intent(context, SettingsActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
}
