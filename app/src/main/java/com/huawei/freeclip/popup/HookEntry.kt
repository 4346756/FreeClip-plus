package com.huawei.freeclip.popup

import android.app.Application
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 模块入口 v1.5：
 *  - 在 handleLoadPackage 最入口就写诊断（不依赖任何 hook 成功）
 *  - 用 Application.onCreate 作为通用注入入口，绕开 Android 15 蓝牙内部类混淆
 *  - 在进程 onCreate 时注册标准蓝牙连接广播监听
 */
class HookEntry : IXposedHookLoadPackage {

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        // 入口第一行无条件写日志（所有进程都记），据此可判断框架到底注入了哪些进程
        Diag.early("handleLoadPackage: pkg=${lpparam.packageName} isFirstApp=${lpparam.isFirstApplication}")
        if (lpparam.packageName != BT_PACKAGE) return
        Diag.early(">>> TARGET MATCHED: $BT_PACKAGE <<<")

        try {
            hookApplicationOnCreate(lpparam.classLoader)
            Diag.early("Application.onCreate hook installed")
        } catch (t: Throwable) {
            Diag.early("Application.onCreate hook FAILED: ${t.javaClass.simpleName}: ${t.message}")
        }
        // 同时保留旧的蓝牙内部类 hook 作为补充（失败也不影响主路径）
        try { hookConnectionCallbacks(lpparam.classLoader) } catch (t: Throwable) {
            Diag.early("hookConnectionCallbacks error: ${t.message}")
        }
    }

    /**
     * 路径 MAIN：hook android.app.Application.onCreate。
     * 这是每个被注入进程启动时必然调用的方法，与蓝牙内部类名无关。
     */
    private fun hookApplicationOnCreate(cl: ClassLoader) {
        XposedHelpers.findAndHookMethod(
            Application::class.java,
            "onCreate",
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val app = param.thisObject as? Context ?: return
                    Diag.bind(app)
                    val pkg = app.packageName
                    Diag.log("APP onCreate: pkg=$pkg")
                    if (pkg != BT_PACKAGE) return
                    Diag.log("=== BLUETOOTH PROCESS ALIVE: module fully injected ===")
                    registerConnectionReceiver(app)
                    Notifier.show(app, "FreeClipPopup 已加载", "模块已注入蓝牙进程，等待耳机连接")
                }
            },
        )
    }

    /** 在蓝牙进程注册标准连接广播。 */
    private fun registerConnectionReceiver(ctx: Context) {
        if (receiverRef != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (context == null || intent == null) return
                val action = intent.action ?: return
                val state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
                val device = runCatching {
                    intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                }.getOrNull()
                Diag.log("broadcast: action=$action state=$state name=${device?.name}")
                if (state == BluetoothProfile.STATE_CONNECTED && device != null) {
                    onDeviceConnected(context, device, "broadcast")
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction("android.bluetooth.a2dp.action.CONNECTION_STATE_CHANGED")
            addAction("android.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED")
            addAction("android.bluetooth.action.CONNECTION_STATE_CHANGED")
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                ctx.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                ctx.registerReceiver(receiver, filter)
            }
            receiverRef = receiver
            Diag.log("receiver registered OK")
        } catch (t: Throwable) {
            Diag.log("receiver register FAILED: ${t.message}")
        }
    }

    /** 补充路径：hook 蓝牙内部 A2DP 回调（Android 15 上可能类名变化，失败正常）。 */
    private fun hookConnectionCallbacks(cl: ClassLoader) {
        val hostClasses = listOf(
            "com.android.bluetooth.a2dp.A2dpService",
            "com.android.bluetooth.hfp.HeadsetService",
        )
        val methodNames = listOf("handleConnectionStateChanged", "connectionStateChanged")
        var hooked = 0
        for (className in hostClasses) {
            val c = try { cl.loadClass(className) } catch (t: Throwable) { null }
            if (c == null) { Diag.log("class missing: $className"); continue }
            for (mn in methodNames) {
                val methods = runCatching { c.declaredMethods.filter { it.name == mn } }.getOrDefault(emptyList())
                for (m in methods) {
                    val types = m.parameterTypes
                    if (types.isEmpty() || types[0].name != "android.bluetooth.BluetoothDevice") continue
                    if (types.size !in 2..3) continue
                    try {
                        XposedBridge.hookMethod(m, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val args = param.args ?: return
                                val device = args.firstOrNull { it is BluetoothDevice } as? BluetoothDevice ?: return
                                val state = args.filterIsInstance<Int>().lastOrNull() ?: return
                                Diag.log("internal callback state=$state name=${device.name}")
                                if (state == BluetoothProfile.STATE_CONNECTED) {
                                    val ctx = param.thisObject as? Context ?: currentApplication() ?: return
                                    onDeviceConnected(ctx, device, "internal")
                                }
                            }
                        })
                        hooked++
                        Diag.log("HOOKED $className#$mn")
                    } catch (t: Throwable) {
                        Diag.log("hook $className#$mn failed: ${t.message}")
                    }
                }
            }
        }
        Diag.log("internal hook summary: $hooked")
    }

    private fun onDeviceConnected(context: Context, device: BluetoothDevice, from: String) {
        val name = runCatching { device.name }.getOrNull().orEmpty()
        val address = runCatching { device.address }.getOrNull().orEmpty()
        Diag.log("[$from] CONNECTED name='$name' addr=$address")

        val now = System.currentTimeMillis()
        val last = lastShown[address] ?: 0L
        if (now - last < DEDUPE_MS) { Diag.log("[$from] skip dedupe"); return }
        lastShown[address] = now
        readAndShow(context, device, name)
    }

    private fun buildSummary(name: String, b: Battery?): String {
        if (b == null) return "已连接，$name\n电量读取中或未获取到"
        fun pod(p: Pod, label: String, isEarbud: Boolean): String {
            val level = p.effectiveLevel(isEarbud)
            return if (level >= 0) {
                "$label $level%${if (p.charging) " ⚡" else ""}"
            } else "$label --"
        }
        return "${pod(b.left, "左耳", true)}  ${pod(b.right, "右耳", true)}  ${pod(b.case, "充电盒", false)}"
    }

    /**
     * v6.4：不再在蓝牙进程自己读 RFCOMM + 弹 PopupActivity。
     *
     * 两个致命问题：
     *  1) 本进程是 com.android.bluetooth，从这里启动本 App 未导出的 Activity 会被系统拒绝，
     *     原来的读电量 + 弹窗链路经常白忙一场；
     *  2) 更严重：它与 App 进程的 PopupService 同时去读「同一副耳机」的同一条 RFCOMM/SPP
     *     通道，两边互相抢占 —— 一边连上另一边就失败，这正是「首次读不到 / 弹出慢、
     *     要等很久才出数字」的根因。
     *
     * 现在统一：这里只负责把连接事件转发给 App 进程的前台服务，
     * 由 PopupService 独占读取、弹卡片、并在状态变化时原地刷新。
     */
    private fun readAndShow(context: Context, device: BluetoothDevice, name: String) {
        val intent = Intent(context, PopupService::class.java).apply {
            putExtra(PopupService.EXTRA_NAME, name)
            putExtra(PopupService.EXTRA_DEVICE, device)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                @Suppress("DEPRECATION")
                context.startService(intent)
            }
            Diag.log("forward -> PopupService OK (no local RFCOMM read)")
        } catch (t: Throwable) {
            Diag.log("forward -> PopupService FAILED: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun showPopup(context: Context, device: BluetoothDevice, name: String, battery: Battery?) {
        try {
            val intent = Intent(context, PopupActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                putExtra(EXTRA_NAME, name)
                putExtra(EXTRA_LEFT, battery?.left?.effectiveLevel(true) ?: -1)
                putExtra(EXTRA_LEFT_CHARGING, battery?.left?.charging ?: false)
                putExtra(EXTRA_RIGHT, battery?.right?.effectiveLevel(true) ?: -1)
                putExtra(EXTRA_RIGHT_CHARGING, battery?.right?.charging ?: false)
                putExtra(EXTRA_CASE, battery?.case?.effectiveLevel(false) ?: -1)
                putExtra(EXTRA_CASE_CHARGING, battery?.case?.charging ?: false)
            }
            context.startActivity(intent)
            Diag.log("POPUP SHOWN OK")
        } catch (t: Throwable) {
            Diag.log("POPUP FAILED: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun currentApplication(): Context? = runCatching {
        val at = Class.forName("android.app.ActivityThread")
        val app = at.getDeclaredMethod("currentApplication").apply { isAccessible = true }.invoke(null)
        app as? Context
    }.getOrNull()

    companion object {
        private const val BT_PACKAGE = "com.android.bluetooth"
        private const val DEDUPE_MS = 8_000L
        private const val INITIAL_DELAY_MS = 700L
        private const val READ_RETRIES = 2
        private const val RETRY_DELAY_MS = 700L
        // 恢复到上一版：读取窗口收紧（跨帧合并已提升成功率，不再靠拉长等待），
        // 弹出更快。看门狗回到 6s，超时就用缓存预填，不空等。
        private const val READ_BUDGET_MS = 4_000L
        private const val WATCHDOG_MS = 6_000L

        const val EXTRA_NAME = "freeclip_name"
        const val EXTRA_LEFT = "freeclip_left"
        const val EXTRA_LEFT_CHARGING = "freeclip_left_charging"
        const val EXTRA_RIGHT = "freeclip_right"
        const val EXTRA_RIGHT_CHARGING = "freeclip_right_charging"
        const val EXTRA_CASE = "freeclip_case"
        const val EXTRA_CASE_CHARGING = "freeclip_case_charging"

        @Volatile
        private var receiverRef: BroadcastReceiver? = null
        private val lastShown = ConcurrentHashMap<String, Long>()
        private val worker = Executors.newCachedThreadPool { r ->
            Thread(r, "freeclip-popup-worker").apply { isDaemon = true }
        }
        private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    }
}
