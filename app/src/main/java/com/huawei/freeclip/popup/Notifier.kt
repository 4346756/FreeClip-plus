package com.huawei.freeclip.popup

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build

/**
 * v1.2 主弹窗通道：高优先级悬浮通知（heads-up notification）。
 * 这是原生 Android 上从后台进程弹出卡片的唯一可靠方式，
 * 等价于参照模块在 MIUI 上用的 StrongToast。不受后台启动 Activity 限制。
 */
internal object Notifier {
    private const val CHANNEL_ID = "freeclip_popup"
    private const val CHANNEL_NAME = "HUAWEI FreeClip增强"
    private const val NOTIFY_ID = 0x46430001

    /** 构造通知对象（供 show() 与前台服务共用）。 */
    fun build(context: Context, title: String, text: String): Notification {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm != null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "连接华为 FreeClip 时显示电量弹窗"
                enableVibration(true)
                setSound(null, null)
            }
            nm.createNotificationChannel(channel)
        }
        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            Notification.Builder(context)
        }
        return builder
            .setSmallIcon(android.R.drawable.stat_sys_headset)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setPriority(Notification.PRIORITY_HIGH)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setOngoing(false)
            .build()
    }

    fun show(context: Context, title: String, text: String) {
        try {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm == null) {
                XposedLog.i("NOTIFICATION FAILED: no NotificationManager")
                return
            }
            nm.notify(NOTIFY_ID, build(context, title, text))
            XposedLog.i("NOTIFICATION POSTED: $title / $text")
        } catch (t: Throwable) {
            XposedLog.i("NOTIFICATION FAILED: ${t.javaClass.simpleName}: ${t.message}")
        }
    }
}
