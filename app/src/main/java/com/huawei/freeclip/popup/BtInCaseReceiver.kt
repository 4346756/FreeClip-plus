package com.huawei.freeclip.popup

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * 入盒触发入口：监听蓝牙断开广播。
 * 把耳机摘下放进充电盒后，耳机进入充电模式并断开蓝牙，
 * 这里识别到 FreeClip 断开，就弹出「已放入充电盒」卡片。
 *
 * 注意：ACL 物理链路断开是最可靠的入盒信号；A2DP/HFP 断开作为辅助，
 * 两者都做去重，避免同一次入盒弹出多张卡片。
 */
class BtInCaseReceiver : BroadcastReceiver() {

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
        XposedLog.i("inCaseReceiver: action=$action state=$state name='$name'")

        val isDisconnect = when (action) {
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> true
            "android.bluetooth.a2dp.action.CONNECTION_STATE_CHANGED",
            "android.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED",
            "android.bluetooth.action.CONNECTION_STATE_CHANGED" -> state == BluetoothProfile.STATE_DISCONNECTED
            else -> false
        }
        if (!isDisconnect) return

        // 无论是不是 FreeClip，先开断开静默窗：系统输出设备列表在断开后会有残留，
        // 静默窗内一律不播报通知（这是「断开耳机后仍然外放」的第一道闸门）。
        // 名字取不到时（没有「附近的设备」权限）按耳机处理，宁可多拦一次也不外放。
        val addr = runCatching { device?.address }.getOrNull()
        val maybeHeadset = isFreeClip(name) || name.isEmpty()
        if (maybeHeadset || action != BluetoothDevice.ACTION_ACL_DISCONNECTED) {
            HeadsetState.onDisconnected(context, addr)
        } else {
            HeadsetState.noteDisconnected(addr)
        }

        if (device == null) return
        if (!isFreeClip(name)) {
            XposedLog.i("inCaseReceiver: skip non-FreeClip name='$name'")
            return
        }

        val pending = goAsync()
        Thread({
            try {
                onInCase(context, device, name)
            } finally {
                pending.finish()
            }
        }, "freeclip-incase-receiver").start()
    }

    private fun onInCase(context: Context, device: BluetoothDevice, name: String) {
        val addr = runCatching { device.address }.getOrNull().orEmpty()
        val now = System.currentTimeMillis()
        // 与「连接」接收器共存：若刚刚弹过连接卡片，跳过，避免连接/断开抖动时重复弹
        if (now - BtConnectReceiver.lastAnyPopupAt() < COOLDOWN_AFTER_CONNECT_MS) {
            XposedLog.i("inCaseReceiver: skip, too soon after connect")
            return
        }
        val last = lastShown[addr] ?: 0L
        if (now - last < DEDUPE_MS) {
            XposedLog.i("inCaseReceiver: skip dedupe")
            return
        }
        lastShown[addr] = now

        XposedLog.i("inCaseReceiver: start PopupService IN_CASE")
        val intent = Intent(context, PopupService::class.java).apply {
            putExtra(PopupService.EXTRA_NAME, name)
            putExtra(PopupService.EXTRA_DEVICE, device)
            putExtra(PopupService.EXTRA_IN_CASE, true)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        } catch (t: Throwable) {
            XposedLog.i("inCaseReceiver: startService FAILED ${t.javaClass.simpleName}: ${t.message}")
            Notifier.show(context, "🎧 $name 已放入充电盒", "正在充电")
            if (FloatingCard.canDraw(context)) {
                val cached = BatteryCache.load(context)
                FloatingCard.show(
                    context, name, cached, autoHideMs = 12_000L,
                    subtitle = "已放入充电盒 · 充电中", inCase = true,
                )
            }
        }
    }

    private fun isFreeClip(name: String): Boolean {
        val n = name.lowercase().filter { it.isLetterOrDigit() }
        return n.contains("freeclip") || n.contains("free") && n.contains("clip")
    }

    companion object {
        private const val DEDUPE_MS = 9_000L
        private const val COOLDOWN_AFTER_CONNECT_MS = 3_000L
        private val lastShown = java.util.concurrent.ConcurrentHashMap<String, Long>()
    }
}
