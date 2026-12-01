package com.huawei.freeclip.popup

import android.app.NotificationManager
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper

/**
 * 前台服务：响应蓝牙连接，负责「先弹卡片、后台补电量」。
 *
 * 用前台服务的原因：读电量可能耗时数秒，普通广播接收器进程在此期间
 * 会被系统回收，悬浮窗视图会随进程销毁而消失。前台服务能保活。
 */
class PopupService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        XposedLog.init(this)
        val device = extractDevice(intent)
        val name = intent?.getStringExtra(EXTRA_NAME)?.takeIf { it.isNotBlank() }
            ?: runCatching { device?.name }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: "HUAWEI FreeClip"
        val inCase = intent?.getBooleanExtra(EXTRA_IN_CASE, false) ?: false
        XposedLog.i("PopupService: start name=$name inCase=$inCase addr=${runCatching { device?.address }.getOrNull()}")

        val title = if (inCase) "🎧 $name 已放入充电盒" else "🎧 $name 已连接"
        val subtitle = if (inCase) "已放入充电盒 · 充电中" else "已连接"

        // 1) 立刻前台化：保活 + 给用户即时反馈
        foreground(title, if (inCase) "正在充电" else "正在读取电量…")

        // 2) 卡片立刻弹出，绝不等待电量读取。
        //    入盒时用上次缓存的电量（耳机已断开无法实时读取）。
        val canDraw = FloatingCard.canDraw(this)
        XposedLog.i("PopupService: canDraw=$canDraw")
        val cached = if (inCase) BatteryCache.load(this) else null
        if (canDraw) {
            FloatingCard.show(
                this, name, cached, autoHideMs = 18_000L,
                subtitle = subtitle, inCase = inCase,
            )
        } else {
            Notifier.show(this, "⚠️ 需要悬浮窗权限", "打开 App 点『授予悬浮窗权限』，否则只能显示通知")
        }

        // 入盒场景无需再读电量（已断开），直接用缓存刷新一次并收尾
        if (inCase) {
            updateForeground(title, buildSummary(name, cached, inCase = true))
            if (canDraw) FloatingCard.update(cached, autoHideMs = 8_000L, inCase = true)
            // 入盒播报（用缓存电量）
            VoiceAnnouncer.announce(this, cached, inCase = true)
            Handler(Looper.getMainLooper()).postDelayed({
                runCatching { @Suppress("DEPRECATION") stopForeground(true) }
                stopSelf(startId)
            }, 3_000L)
            return START_NOT_STICKY
        }

        // 3) 后台读电量（带总超时），读完更新卡片和通知
        Thread({
            val battery = try {
                device?.let { RfcommClient.readBattery(it) }
            } catch (t: Throwable) {
                XposedLog.i("PopupService: read failed ${t.javaClass.simpleName}: ${t.message}")
                null
            }
            XposedLog.i("PopupService: battery=$battery")
            if (battery != null) BatteryCache.save(this, battery)
            val summary = buildSummary(name, battery)
            updateForeground("🎧 $name 已连接", summary)
            if (canDraw) {
                // 原地刷新电量（不重建视图 / 不重放入场动画，避免闪屏），重新计时
                FloatingCard.update(battery, autoHideMs = 8_000L)
            }
            // 连接播报（读到电量后）
            VoiceAnnouncer.announce(this, battery, inCase = false)
            // 卡片显示一会儿后再收掉服务
            Handler(Looper.getMainLooper()).postDelayed({
                runCatching { @Suppress("DEPRECATION") stopForeground(true) }
                stopSelf(startId)
            }, 3_000L)
        }, "freeclip-popup-reader").start()

        return START_NOT_STICKY
    }

    private fun extractDevice(intent: Intent?): BluetoothDevice? = runCatching {
        if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra<BluetoothDevice>(EXTRA_DEVICE)
        }
    }.getOrNull()

    private fun foreground(title: String, text: String) {
        val notification = Notifier.build(this, title, text)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFY_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            @Suppress("DEPRECATION")
            startForeground(NOTIFY_ID, notification)
        }
    }

    private fun updateForeground(title: String, text: String) {
        runCatching {
            getSystemService(NotificationManager::class.java)
                ?.notify(NOTIFY_ID, Notifier.build(this, title, text))
        }
    }

    private fun buildSummary(name: String, b: Battery?, inCase: Boolean = false): String {
        if (b == null) {
            return if (inCase) "已放入充电盒 · 无缓存电量" else "已连接 · 电量读取失败（卡片显示 --）"
        }
        fun pod(p: Pod, label: String) =
            if (p.battery >= 0) "$label ${p.battery}%${if (p.charging || inCase) " ⚡" else ""}" else "$label --"
        return "${pod(b.left, "左耳")}   ${pod(b.right, "右耳")}   ${pod(b.case, "充电盒")}"
    }

    companion object {
        const val EXTRA_NAME = "fc_name"
        const val EXTRA_DEVICE = "fc_device"
        const val EXTRA_IN_CASE = "fc_in_case"
        private const val NOTIFY_ID = 0x46430010
    }
}
