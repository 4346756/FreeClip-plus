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
        // 无论入盒还是连接，都先用缓存（含兜底）预填，卡片一弹出来就显示电量数字，
        // 不再先显示「--」干等后台读取。读取完成后再原地刷新成最新值。
        val cached = BatteryCache.merged(this, null)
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

        // 3) 后台读电量：首次用短预算尽快出数字，避免默认 20s 把用户干等。
        Thread({
            val raw = try {
                device?.let { RfcommClient.readBattery(it, FIRST_READ_BUDGET_MS) }
            } catch (t: Throwable) {
                XposedLog.i("PopupService: read failed ${t.javaClass.simpleName}: ${t.message}")
                null
            }
            XposedLog.i("PopupService: raw battery=$raw")
            if (raw != null) BatteryCache.save(this, raw)
            var battery = BatteryCache.merged(this, raw)
            XposedLog.i("PopupService: display battery=$battery")
            updateForeground("🎧 $name 已连接", buildSummary(name, battery))
            if (canDraw) FloatingCard.update(battery, autoHideMs = 8_000L)
            VoiceAnnouncer.announce(this, battery, inCase = false)

            // 4) 状态跟踪：FreeClip 两只耳共用一个蓝牙连接，用户「再拿出另一只」时
            //    系统不会再发连接广播，卡片原本会永远停在第一次的快照。
            //    这里在卡片存活期间用短预算轮询采样，只要电量/充电状态变了就原地刷新，
            //    让「一只充电一只拿出 → 两只都拿出」的状态实时反映到卡片上。
            if (device != null) {
                trackStateChanges(device, name, battery, canDraw) { latest ->
                    battery = latest
                    updateForeground("🎧 $name 已连接", buildSummary(name, latest))
                    // 只在卡片仍显示时原地刷新；卡片已消失就不再重弹，
                    // 状态变化仅更新通知与缓存，避免打断用户当前操作。
                    if (canDraw && FloatingCard.isShowing()) {
                        FloatingCard.update(latest, autoHideMs = 8_000L)
                    }
                }
            }

            // 卡片显示一会儿后再收掉服务
            Handler(Looper.getMainLooper()).postDelayed({
                runCatching { @Suppress("DEPRECATION") stopForeground(true) }
                stopSelf(startId)
            }, 3_000L)
        }, "freeclip-popup-reader").start()

        return START_NOT_STICKY
    }

    /**
     * 在 [windowMs] 内周期性短预算读取电量，状态变化时回调 [onChanged]。
     * 用短预算避免长时间占用 RFCOMM；一旦两耳都读到有效值（都拿出来了）就提前结束。
     */
    private fun trackStateChanges(
        device: BluetoothDevice,
        name: String,
        initial: Battery?,
        canDraw: Boolean,
        onChanged: (Battery) -> Unit,
    ) {
        var last = initial
        val deadline = System.nanoTime() + TRACK_WINDOW_MS * 1_000_000L
        var round = 0
        while (System.nanoTime() < deadline && round < TRACK_MAX_ROUNDS) {
            // 卡片已消失就不再重弹，也就没必要继续轮询占着 RFCOMM 通道
            if (canDraw && !FloatingCard.isShowing()) {
                XposedLog.i("PopupService: card gone, stop tracking")
                break
            }
            try {
                Thread.sleep(TRACK_INTERVAL_MS)
                val raw = RfcommClient.readBattery(device, TRACK_READ_BUDGET_MS)
                if (raw != null) {
                    BatteryCache.save(this, raw)
                    val merged = BatteryCache.merged(this, raw)
                    XposedLog.i("PopupService: track round ${round + 1} -> $merged")
                    if (merged != null && merged != last) {
                        last = merged
                        onChanged(merged)
                        // 两耳都有真实电量 = 两只都拿出来了，状态已稳定，可停止跟踪
                        if (merged.left.battery > 0 && merged.right.battery > 0) break
                    }
                }
            } catch (t: Throwable) {
                XposedLog.i("PopupService: track round ${round + 1} failed: ${t.message}")
            }
            round++
        }
        XposedLog.i("PopupService: trackStateChanges done after ${round + 1} rounds")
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
        fun pod(p: Pod, label: String, isEarbud: Boolean): String {
            val level = p.effectiveLevel(isEarbud)
            return if (level >= 0) {
                "$label $level%${if (p.charging || inCase) " ⚡" else ""}"
            } else "$label --"
        }
        return "${pod(b.left, "左耳", true)}   ${pod(b.right, "右耳", true)}   ${pod(b.case, "充电盒", false)}"
    }

    companion object {
        const val EXTRA_NAME = "fc_name"
        const val EXTRA_DEVICE = "fc_device"
        const val EXTRA_IN_CASE = "fc_in_case"
        private const val NOTIFY_ID = 0x46430010
        // 首次读取用短预算：卡片已用缓存即时预填，这里尽快把真实数字补上，
        // 不再用默认 20s 让用户干等（这正是「首次弹窗太久」的直接原因）。
        private const val FIRST_READ_BUDGET_MS = 5_000L
        // 状态跟踪窗口：卡片约 18s 消失，窗口略短；短预算轮询，状态一变就原地刷新。
        private const val TRACK_WINDOW_MS = 15_000L
        private const val TRACK_INTERVAL_MS = 1_500L
        private const val TRACK_READ_BUDGET_MS = 3_500L
        private const val TRACK_MAX_ROUNDS = 9
    }
}
