package com.huawei.freeclip.popup

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * 主页：两大板块入口 + 状态速览。
 *
 * 一、🎧 耳机弹窗 —— 蓝牙连接 / 入盒时底部弹出电量卡片 + 电量语音（PopupBoardActivity）
 * 二、🔔 通知播报 —— AirPods 式朗读其他 App 通知（NotifSettingsActivity）
 *
 * 版式约束：整页必须**不透明且铺满全屏**（用 SettingsTheme + UiKit.opaquePage），
 * 不允许出现能看见桌面的透明区域。
 */
class DiagnosticActivity : Activity() {

    private lateinit var content: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "HUAWEI FreeClip增强"
        XposedLog.init(this)

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        UiKit.fitDisplay(content)
        UiKit.applyOpaqueWindow(this)
        setContentView(UiKit.opaquePage(this, content))

        ensureNotifListener()
    }

    /**
     * 主动请求重绑通知监听服务。
     *
     * 系统会回收长期闲置的通知监听，被回收后一般不会自己回来（尤其是被「强行停止」
     * 过、或被电池策略限制过），表现就是「App 在、权限在，但一条通知都不播」。
     * 每次打开主页请求一次，成本极低。
     */
    private fun ensureNotifListener() {
        if (!hasNotifAccess()) return
        runCatching {
            android.service.notification.NotificationListenerService.requestRebind(
                ComponentName(this, NotifReaderService::class.java),
            )
            XposedLog.i("Diagnostic: requestRebind notification listener")
        }
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        content.removeAllViews()
        content.addView(UiKit.pageTitle(this, "HUAWEI FreeClip增强"))
        content.addView(UiKit.note(this, "v${BuildConfig.VERSION_NAME} · 华为 FreeClip 电量卡片 + 通知播报"))

        // ============ 播报状态（静音规则当前是否命中，一眼可见） ============
        val quiet = AppSettings.isQuietNow(this)
        val statusCard = UiKit.card(this)
        statusCard.addView(UiKit.statusPill(
            this,
            if (quiet) 0xFFFF9F0A.toInt() else 0xFF34C759.toInt(),
            AppSettings.screenStateLabel(this),
        ))
        statusCard.addView(UiKit.divider(this))
        statusCard.addView(UiKit.statusPill(
            this,
            if (AppSettings.notifyEnabled(this)) 0xFF34C759.toInt() else 0xFF8E8E93.toInt(),
            if (AppSettings.notifyEnabled(this)) "通知播报：已开启" else "通知播报：已关闭",
        ))
        statusCard.addView(UiKit.divider(this))
        statusCard.addView(UiKit.statusPill(
            this,
            if (AppSettings.batterySpeakEnabled(this)) 0xFF34C759.toInt() else 0xFF8E8E93.toInt(),
            if (AppSettings.batterySpeakEnabled(this)) "电量语音：已开启" else "电量语音：已关闭",
        ))
        content.addView(statusCard)

        // ============ 板块一：耳机弹窗 ============
        content.addView(UiKit.sectionTitle(this, "板块一 · 耳机弹窗"))
        content.addView(UiKit.featureCard(
            this, "\uD83C\uDFA7", 0xFFEAF2FF.toInt(),
            "耳机弹窗",
            "连接 / 放入充电盒时底部弹出电量卡片，可开电量语音",
            if (hasOverlay()) "悬浮窗 ✓" else "悬浮窗 ✗",
        ) { startActivity(Intent(this, PopupBoardActivity::class.java)) })

        // ============ 板块二：通知播报 ============
        content.addView(UiKit.sectionTitle(this, "板块二 · 通知播报"))
        content.addView(UiKit.featureCard(
            this, "\uD83D\uDD14", 0xFFE7F8EE.toInt(),
            "通知播报",
            "像 AirPods 一样朗读通知；总开关、App 选择、播报内容都在这里",
            if (AppSettings.notifyEnabled(this)) "已开启" else "已关闭",
        ) { startActivity(Intent(this, NotifSettingsActivity::class.java)) })

        // ============ 桌面图标 ============
        content.addView(UiKit.sectionTitle(this, "桌面图标"))
        val iconCard = UiKit.card(this)
        iconCard.addView(UiKit.switchRow(
            this, "隐藏桌面图标",
            "开启后桌面、抽屉里都不再出现入口；弹窗、播报等后台能力照常。" +
                "不产生悬浮窗，也不占通知栏",
            IconHider.isHidden(this),
        ) { hide -> onToggleHideIcon(hide) })
        content.addView(iconCard)
        content.addView(UiKit.note(
            this,
            "隐藏后怎么回来（三条都是原生入口，无悬浮窗、无通知）：\n" +
                "· LSPosed 管理器 → 本模块页面 → 右下角「▶」\n" +
                "· 系统 设置 → 应用 → 查看所有应用 → HUAWEI FreeClip增强 → 打开\n" +
                "· 重新安装本 APK\n" +
                "提示：刚隐藏完，退出 LSPosed 模块页再重新进入一次，按钮就会刷新出来。",
        ))

        // ============ 状态速览 ============
        content.addView(UiKit.sectionTitle(this, "状态速览"))
        val card = UiKit.card(this)
        card.addView(statusRow("蓝牙权限", if (hasBt()) "✓ 已授予" else "✗ 未授予"))
        card.addView(UiKit.divider(this))
        card.addView(statusRow("通知权限", if (hasNotify()) "✓ 已授予" else "✗ 未授予"))
        card.addView(UiKit.divider(this))
        card.addView(statusRow("悬浮窗权限", if (hasOverlay()) "✓ 已授予" else "✗ 未授予"))
        card.addView(UiKit.divider(this))
        card.addView(statusRow("通知使用权", if (hasNotifAccess()) "✓ 已授权" else "✗ 未授权"))
        card.addView(UiKit.divider(this))
        // 耳机判定依据也显示出来：断开后仍播报 / 外放时，这一行能直接说明它当时怎么判的
        HeadsetState.invalidate()
        val headsetOn = HeadsetState.isConnected(this)
        card.addView(statusRow("耳机连接", if (headsetOn) "✓ 已连接" else "✗ 未连接"))
        content.addView(card)
        content.addView(UiKit.note(this, "耳机判定依据：${HeadsetState.lastReason}"))

        content.addView(UiKit.note(
            this,
            "「屏幕开启 / 已解锁时静音」已改为可开关规则：通知播报 → 播报条件 → 屏幕开启时静音。\n" +
                "省电说明：无后台轮询、无唤醒锁、无常驻进程；\n" +
                "仅蓝牙事件 / 通知回调时短暂运行，TTS 播完即释放。",
        ))

        // 可伸缩留白：把版本号压到页面底部（内容不足一屏时也不会浮在中间）
        content.addView(View(this), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f,
        ))

        // 版本 Footer
        content.addView(TextView(this).apply {
            text = "v${BuildConfig.VERSION_NAME}"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(0xFFC7C7CC.toInt())
            setPadding(0, UiKit.dp(this@DiagnosticActivity, 12), 0, UiKit.dp(this@DiagnosticActivity, 6))
        })
    }

    /**
     * 切换「隐藏桌面图标」。
     *
     * 只禁用桌面入口别名（LauncherAlias），**不涉及**悬浮窗、通知、常驻服务；
     * LSPosed 模块页右下角那颗 ▶ 由独立的 SettingsAlias（MODULE_SETTINGS 类别）提供，
     * 所以隐藏图标后它依旧在。
     */
    private fun onToggleHideIcon(hide: Boolean) {
        val ok = IconHider.setHidden(this, hide)
        Toast.makeText(
            this,
            when {
                !ok -> "操作失败，请重试"
                hide -> "已隐藏桌面图标；LSPosed 模块页右下角 ▶ 仍可进入设置"
                else -> "已恢复桌面图标"
            },
            Toast.LENGTH_SHORT,
        ).show()
        render()
    }

    /** 跳系统「显示在其他应用上层」授权页。 */
    private fun requestOverlay() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:$packageName"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (t: Throwable) {
            Toast.makeText(this, "请到 设置 → 应用 → 特殊应用权限 → 显示在其他应用上层 中授权", Toast.LENGTH_LONG).show()
        }
    }

    private fun statusRow(title: String, value: String): View =
        UiKit.valueRow(this, title, value) { }

    private fun hasBt(): Boolean = Build.VERSION.SDK_INT < 31 ||
        checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun hasNotify(): Boolean = Build.VERSION.SDK_INT < 33 ||
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun hasOverlay(): Boolean = FloatingCard.canDraw(this)

    private fun hasNotifAccess(): Boolean {
        val cn = ComponentName(this, NotifReaderService::class.java)
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
        return flat?.contains(cn.flattenToString()) == true ||
            flat?.contains(cn.flattenToShortString()) == true
    }
}
