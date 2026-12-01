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
        fun pod(p: Pod, label: String) = if (p.battery >= 0) {
            "$label ${p.battery}%${if (p.charging) " ⚡" else ""}"
        } else "$label --"
        return "${pod(b.left, "左耳")}  ${pod(b.right, "右耳")}  ${pod(b.case, "充电盒")}"
    }

    private fun readAndShow(context: Context, device: BluetoothDevice, name: String) {
        worker.execute {
            val shown = AtomicBoolean(false)
            val doPopup = { b: Battery? ->
                if (shown.compareAndSet(false, true)) {
                    Diag.log("showPopup battery=$b")
                    mainHandler.post {
                        Notifier.show(context, "🎧 $name 已连接", buildSummary(name, b))
                        showPopup(context, device, name, b)
                    }
                }
            }
            worker.execute {
                Thread.sleep(WATCHDOG_MS)
                if (!shown.get()) { Diag.log("watchdog -> popup (no battery)"); doPopup(null) }
            }
            Thread.sleep(INITIAL_DELAY_MS)
            var battery: Battery? = null
            repeat(READ_RETRIES) { attempt ->
                battery = RfcommClient.readBattery(device)
                if (battery != null) { doPopup(battery); return@repeat }
                Diag.log("battery attempt ${attempt + 1} failed")
                Thread.sleep(RETRY_DELAY_MS)
            }
            doPopup(battery)
        }
    }

    private fun showPopup(context: Context, device: BluetoothDevice, name: String, battery: Battery?) {
        try {
            val intent = Intent(context, PopupActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                putExtra(EXTRA_NAME, name)
                putExtra(EXTRA_LEFT, battery?.left?.battery ?: -1)
                putExtra(EXTRA_LEFT_CHARGING, battery?.left?.charging ?: false)
                putExtra(EXTRA_RIGHT, battery?.right?.battery ?: -1)
                putExtra(EXTRA_RIGHT_CHARGING, battery?.right?.charging ?: false)
                putExtra(EXTRA_CASE, battery?.case?.battery ?: -1)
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
