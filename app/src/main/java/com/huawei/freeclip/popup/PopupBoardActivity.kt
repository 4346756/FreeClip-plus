package com.huawei.freeclip.popup

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * 板块一「耳机弹窗」设置页：
 * - 权限状态与一键授权（蓝牙 / 通知 / 悬浮窗）
 * - 弹窗测试（已连接 / 已入盒）
 * - 电量语音播报开关
 * - 事件日志 / 蓝牙设备
 */
class PopupBoardActivity : Activity() {

    private lateinit var content: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "耳机弹窗"
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        UiKit.fitDisplay(content)
        UiKit.applyOpaqueWindow(this)
        setContentView(UiKit.opaquePage(this, content))
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    override fun onRequestPermissionsResult(
        code: Int, permissions: Array<out String>, results: IntArray,
    ) {
        super.onRequestPermissionsResult(code, permissions, results)
        render()
    }

    private fun render() {
        content.removeAllViews()
        content.addView(UiKit.header(this, "耳机弹窗") { finish() })
        content.addView(UiKit.note(
            this,
            "蓝牙连接 FreeClip 时底部弹出电量卡片；摘下耳机放入充电盒（断开）时" +
                "弹出『已放入充电盒』卡片（电量为上次缓存值）。",
        ))

        // ---- 权限 ----
        content.addView(UiKit.sectionTitle(this, "权限"))
        val permCard = UiKit.card(this)
        permCard.addView(UiKit.valueRow(this, "蓝牙权限", if (hasBt()) "✓ 已授予" else "✗ 未授予") {
            requestAllPermissions()
        })
        permCard.addView(UiKit.divider(this))
        permCard.addView(UiKit.valueRow(this, "通知权限", if (hasNotify()) "✓ 已授予" else "✗ 未授予") {
            requestAllPermissions()
        })
        permCard.addView(UiKit.divider(this))
        permCard.addView(UiKit.valueRow(this, "悬浮窗权限（弹卡片必需）", if (hasOverlay()) "✓ 已授予" else "✗ 未授予") {
            requestOverlayPermission()
        })
        permCard.addView(UiKit.divider(this))
        permCard.addView(UiKit.valueRow(this, "应用信息页（侧载受限设置）", "打开") { openAppInfo() })
        content.addView(permCard)

        // ---- 弹窗测试 ----
        content.addView(UiKit.sectionTitle(this, "弹窗测试"))
        val testCard = UiKit.card(this)
        testCard.addView(UiKit.valueRow(this, "测试『已连接』卡片", "点我弹出") { testPopup() })
        testCard.addView(UiKit.divider(this))
        testCard.addView(UiKit.valueRow(this, "测试『已放入充电盒』卡片", "点我弹出") { testInCase() })
        testCard.addView(UiKit.divider(this))
        testCard.addView(UiKit.valueRow(this, "测试悬浮通知", "点我发送") {
            Notifier.show(this, "测试通知", "看到这条说明通知通道正常")
        })
        content.addView(testCard)

        // ---- 电量语音 ----
        content.addView(UiKit.sectionTitle(this, "电量语音"))
        val voiceCard = UiKit.card(this)
        voiceCard.addView(UiKit.switchRow(
            this, "电量语音播报",
            "连接 / 入盒时朗读电量（语音引擎、语速在板块二『语音与音量』设置）",
            AppSettings.batterySpeakEnabled(this),
        ) {
            AppSettings.setBoolean(this, AppSettings.KEY_BATTERY_SPEAK, it)
            if (it) VoiceAnnouncer.announceTest(this)
        })
        content.addView(voiceCard)

        // ---- 其他 ----
        content.addView(UiKit.sectionTitle(this, "其他"))
        val miscCard = UiKit.card(this)
        miscCard.addView(UiKit.valueRow(this, "打开本应用通知设置", "打开") { openNotificationSettings() })
        miscCard.addView(UiKit.divider(this))
        miscCard.addView(UiKit.valueRow(this, "清空事件日志", "点我清空") {
            EventLog.clear(this); render()
        })
        content.addView(miscCard)

        // ---- 蓝牙设备 + 日志 ----
        content.addView(UiKit.sectionTitle(this, "蓝牙设备"))
        val btText = TextView(this).apply {
            textSize = 13f
            setTextColor(0xFF1C1C1E.toInt())
            setPadding(dp(20), 4, dp(20), 8)
            text = bluetoothInfo()
        }
        content.addView(btText)

        content.addView(UiKit.sectionTitle(this, "事件日志"))
        val log = EventLog.readAll(this)
        val logText = TextView(this).apply {
            textSize = 12.5f
            setTextColor(0xFF8E8E93.toInt())
            setPadding(dp(20), 4, dp(20), 16)
            text = if (log.isNotEmpty()) log else "（暂无事件。开机、连接耳机后会记录在这里。）"
        }
        content.addView(logText)

        // 卡片弹窗权限提示（Android 15 侧载受限设置）
        content.addView(UiKit.note(
            this,
            "悬浮窗权限列表里找不到本应用？Android 15 对侧载 APK 启用「受限设置」，" +
                "先到应用信息页允许「受限设置」，再回到悬浮窗权限页即可看到开关。",
        ))
    }

    private fun button(label: String, click: () -> Unit) = Button(this).apply {
        text = label
        setOnClickListener { click() }
    }

    private fun hasBt(): Boolean = Build.VERSION.SDK_INT < 31 ||
        checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun hasNotify(): Boolean = Build.VERSION.SDK_INT < 33 ||
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun hasOverlay(): Boolean = FloatingCard.canDraw(this)

    /** 打开本应用的应用信息页：Android 15 侧载应用需在此先批准「受限设置」。 */
    private fun openAppInfo() {
        try {
            val i = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName"),
            )
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(i)
        } catch (t: Throwable) {
            Toast.makeText(this, "请到 设置 → 应用 → HUAWEI FreeClip增强", Toast.LENGTH_LONG).show()
        }
    }

    private fun requestOverlayPermission() {
        if (hasOverlay()) {
            Toast.makeText(this, "悬浮窗权限已授予", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val i = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName"),
            )
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(i)
        } catch (t: Throwable) {
            openAppInfo()
        }
    }

    private fun requestAllPermissions() {
        val need = mutableListOf<String>()
        if (!hasBt()) need += Manifest.permission.BLUETOOTH_CONNECT
        if (!hasNotify()) need += Manifest.permission.POST_NOTIFICATIONS
        if (need.isNotEmpty()) {
            requestPermissions(need.toTypedArray(), 1001)
        } else {
            Toast.makeText(this, "蓝牙 / 通知权限已就绪", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openNotificationSettings() {
        try {
            val i = Intent().apply {
                action = if (Build.VERSION.SDK_INT >= 26) Settings.ACTION_APP_NOTIFICATION_SETTINGS
                else Settings.ACTION_APPLICATION_DETAILS_SETTINGS
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                data = Uri.parse("package:$packageName")
            }
            startActivity(i)
        } catch (t: Throwable) {
            Toast.makeText(this, "请到系统设置中开启本应用通知", Toast.LENGTH_SHORT).show()
        }
    }

    /** 用假数据显示底部悬浮卡片，验证卡片效果。 */
    private fun testPopup() {
        if (!hasOverlay()) {
            Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_LONG).show()
            requestOverlayPermission()
            return
        }
        val fake = Battery(Pod(86, false, true), Pod(72, true, true), Pod(100, false, false))
        FloatingCard.show(this, "HUAWEI FreeClip（测试）", fake, autoHideMs = 6_000L)
        EventLog.add(this, "TEST: 测试悬浮卡片已显示")
    }

    /** 用假数据显示「已放入充电盒」卡片，验证入盒弹窗效果。 */
    private fun testInCase() {
        if (!hasOverlay()) {
            Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_LONG).show()
            requestOverlayPermission()
            return
        }
        val cached = BatteryCache.load(this)
            ?: Battery(Pod(86, true, false), Pod(72, true, false), Pod(100, false, false))
        FloatingCard.show(
            this, "HUAWEI FreeClip（测试）", cached, autoHideMs = 6_000L,
            subtitle = "已放入充电盒 · 充电中", inCase = true,
        )
        EventLog.add(this, "TEST: 测试『已入盒』卡片已显示")
    }

    private fun bluetoothInfo(): String {
        if (!hasBt()) return "（无蓝牙权限）"
        return try {
            val adapter = getSystemService(BluetoothManager::class.java)?.adapter
                ?: return "无法获取 BluetoothAdapter"
            val sb = StringBuilder()
            sb.appendLine("蓝牙开关: ${if (adapter.isEnabled) "开" else "关"}")
            val bonded: Set<BluetoothDevice> = adapter.bondedDevices
            sb.appendLine("已配对: ${bonded.size} 台")
            for (d in bonded) {
                val name = try { d.name } catch (t: Throwable) { "<读取失败>" }
                if (name.lowercase().contains("freeclip")) {
                    sb.appendLine("★ $name / ${d.address}  ← 你的耳机")
                } else {
                    sb.appendLine("  $name")
                }
            }
            sb.toString()
        } catch (t: Throwable) {
            "读取失败: ${t.message}"
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
