package com.huawei.freeclip.popup

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * 纯 App 触发入口：静态注册，监听系统蓝牙连接广播。
 * 完全不依赖 Xposed / LSPosed。系统发广播 → 这里收到 → 弹窗。
 */
class BtConnectReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val device = runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
            }
        }.getOrNull()

        val name = device?.let { runCatching { it.name }.getOrNull() }.orEmpty()
        val state = runCatching {
            intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
        }.getOrDefault(-1)

        XposedLog.init(context)
        XposedLog.i("receiver: action=$action state=$state name='$name' addr=${device?.address}")

        // ACL_CONNECTED 没有 state 字段，视为已连接；profile 广播需判断 STATE_CONNECTED
        val isConnect = when (action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> true
            "android.bluetooth.a2dp.action.CONNECTION_STATE_CHANGED",
            "android.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED",
            "android.bluetooth.action.CONNECTION_STATE_CHANGED" -> state == BluetoothProfile.STATE_CONNECTED
            else -> false
        }
        if (!isConnect || device == null) {
            XposedLog.i("receiver: ignore (not connect or no device)")
            return
        }
        // 连接成功：只有「耳机类」设备才刷新耳机重连时间戳；手表 / 车机连接只失效缓存。
        // 否则手表一连上就把「刚断开那台耳机」误判为已重连，通知继续播、继续外放。
        val addr = runCatching { device.address }.getOrNull()
        if (isFreeClip(name) || AppSettings.allowsBtDevice(context, addr, name)) {
            HeadsetState.onConnected(addr)
        } else {
            HeadsetState.onOtherDeviceConnected(addr)
        }
        if (!isFreeClip(name)) {
            XposedLog.i("receiver: skip non-FreeClip name='$name'")
            return
        }

        val pending = goAsync()
        Thread({
            try {
                onConnected(context, device, name)
            } finally {
                pending.finish()
            }
        }, "freeclip-popup-receiver").start()
    }

    private fun onConnected(context: Context, device: BluetoothDevice, name: String) {
        val addr = runCatching { device.address }.getOrNull().orEmpty()
        val now = System.currentTimeMillis()
        val last = lastShown[addr] ?: 0L
        if (now - last < DEDUPE_MS) {
            XposedLog.i("onConnected: skip dedupe")
            return
        }
        lastShown[addr] = now
        sLastAnyPopupAt = now

        // 交给前台服务：先弹卡片，再后台读电量。广播进程只负责转发，避免读电量时被回收。
        XposedLog.i("onConnected: start PopupService")
        val intent = Intent(context, PopupService::class.java).apply {
            putExtra(PopupService.EXTRA_NAME, name)
            putExtra(PopupService.EXTRA_DEVICE, device)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
            XposedLog.i("onConnected: PopupService started")
        } catch (t: Throwable) {
            // 前台服务启动失败兜底：直接在当前进程弹卡片 + 通知
            XposedLog.i("onConnected: startService FAILED ${t.javaClass.simpleName}: ${t.message}")
            Notifier.show(context, "🎧 $name 已连接", "正在读取电量…")
            if (FloatingCard.canDraw(context)) {
                FloatingCard.show(context, name, null, autoHideMs = 12_000L)
            }
        }
    }

    private fun isFreeClip(name: String): Boolean {
        val n = name.lowercase().filter { it.isLetterOrDigit() }
        return n.contains("freeclip") || n.contains("free") && n.contains("clip")
    }

    companion object {
        private const val DEDUPE_MS = 8_000L
        private val lastShown = java.util.concurrent.ConcurrentHashMap<String, Long>()
        @Volatile
        private var sLastAnyPopupAt: Long = 0L

        /** 最近一次连接弹窗的时间，供入盒接收器做冷却判断（避免连接/断开抖动重复弹）。 */
        fun lastAnyPopupAt(): Long = sLastAnyPopupAt
    }
}
