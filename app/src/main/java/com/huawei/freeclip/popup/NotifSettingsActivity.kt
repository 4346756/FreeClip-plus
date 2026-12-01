package com.huawei.freeclip.popup

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast

/**
 * 板块二「通知播报」设置页（吸收原高级设置）：
 *
 * - 通知播报总开关（关闭即停止播报任何通知）；
 * - 播报条件：屏幕开启时不播报 / 跳过本应用 / 仅耳机连接时 / 提示音；
 * - 播报 App 选择（全部应用 / 只播报勾选的应用）；
 * - 播报内容 / 语音与音量 / 勿扰时段；
 * - 通知使用权授权。
 */
class NotifSettingsActivity : Activity() {

    private lateinit var content: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "通知播报"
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

    private fun render() {
        content.removeAllViews()
        content.addView(UiKit.header(this, "通知播报") { finish() })

        val enabled = AppSettings.notifyEnabled(this)

        // ---- 总开关 ----
        content.addView(UiKit.sectionTitle(this, "总开关"))
        val masterCard = UiKit.card(this)
        masterCard.addView(UiKit.switchRow(
            this, "通知播报",
            if (enabled) "朗读其他 App 的通知（AirPods 式）"
            else "已关闭 —— 不播报任何通知（电量语音不受影响）",
            enabled,
        ) {
            AppSettings.setBoolean(this, AppSettings.KEY_NOTIFY_ENABLED, it)
            Toast.makeText(
                this,
                if (it) "通知播报已开启" else "通知播报已关闭，不再朗读任何通知",
                Toast.LENGTH_SHORT,
            ).show()
            render()
        })
        content.addView(masterCard)

        // ---- 播报 App 选择（新）----
        content.addView(UiKit.sectionTitle(this, "播报 App 选择"))
        val appCard = UiKit.card(this)
        appCard.addView(UiKit.categoryRow(
            this, "\uD83D\uDD20", 0xFFFFF3E0.toInt(),
            "选择播报的 App",
            "全部应用，或只播报勾选的应用",
            rightText = AppSettings.whitelistSummary(this),
        ) { startActivity(Intent(this, WhitelistActivity::class.java)) })
        content.addView(appCard)

        // ---- 播报条件 ----
        content.addView(UiKit.sectionTitle(this, "播报条件"))
        val condCard = UiKit.card(this)
        condCard.addView(UiKit.switchRow(
            this, "屏幕开启时静音",
            AppSettings.screenStateLabel(this),
            AppSettings.screenOnMuteEnabled(this),
        ) { on ->
            AppSettings.setScreenOnMuteEnabled(this, on)
            Toast.makeText(
                this,
                if (on) "已开启：亮屏 / 解锁时不播报" else "已关闭：亮屏 / 解锁时也会播报",
                Toast.LENGTH_SHORT,
            ).show()
            render()
        })
        condCard.addView(UiKit.divider(this))
        condCard.addView(UiKit.switchRow(
            this, "跳过本应用通知",
            "不播报本 App（蓝牙耳机电量）的内容，避免与电量语音重复",
            AppSettings.getBoolean(this, AppSettings.KEY_SKIP_SELF, true),
        ) { AppSettings.setBoolean(this, AppSettings.KEY_SKIP_SELF, it) })
        condCard.addView(UiKit.divider(this))
        condCard.addView(UiKit.switchRow(
            this, "仅耳机连接时播报",
            "连接蓝牙耳机（如 FreeClip）后才朗读通知",
            AppSettings.getBoolean(this, AppSettings.KEY_BT_ONLY, true),
        ) { AppSettings.setBoolean(this, AppSettings.KEY_BT_ONLY, it) })
        condCard.addView(UiKit.divider(this))
        // 设备白名单：手机同时连着手表时，手表会被系统当成蓝牙音频设备，
        // 导致耳机断开后仍然播报（且外放）。这里指定「只认哪几台设备」。
        condCard.addView(UiKit.categoryRow(
            this, "\uD83C\uDFA7", 0xFFEAF2FF.toInt(),
            "播报设备（只认指定耳机）",
            "勾选你的耳机；手表、手环等其它蓝牙设备不再触发播报",
            rightText = AppSettings.btDeviceSummary(this),
        ) { startActivity(Intent(this, SpeakerDeviceActivity::class.java)) })
        condCard.addView(UiKit.divider(this))
        condCard.addView(UiKit.switchRow(
            this, "播报前提示音",
            "先「嘀」一声再播",
            AppSettings.getBoolean(this, AppSettings.KEY_BEEP, true),
        ) { AppSettings.setBoolean(this, AppSettings.KEY_BEEP, it) })
        content.addView(condCard)

        // ---- 播报内容 / 语音 / 勿扰 ----
        content.addView(UiKit.sectionTitle(this, "播报内容与语音"))
        val setCard = UiKit.card(this)
        setCard.addView(UiKit.categoryRow(
            this, "\uD83D\uDCDD", 0xFFEAF2FF.toInt(),
            "播报内容", "应用名、标题、正文及文本处理规则",
        ) { startActivity(Intent(this, ContentSettingsActivity::class.java)) })
        setCard.addView(UiKit.divider(this))
        setCard.addView(UiKit.categoryRow(
            this, "\uD83D\uDD0A", 0xFFE7F8EE.toInt(),
            "语音与音量", "语速、音量增强、TTS 引擎",
        ) { startActivity(Intent(this, VoiceSettingsActivity::class.java)) })
        setCard.addView(UiKit.divider(this))
        setCard.addView(UiKit.categoryRow(
            this, "\uD83D\uDCC5", 0xFFFDECEC.toInt(),
            "勿扰时段", AppSettings.dndSummary(this),
        ) { startActivity(Intent(this, DndActivity::class.java)) })
        content.addView(setCard)

        // ---- 系统集成 ----
        content.addView(UiKit.sectionTitle(this, "系统集成"))
        val sysCard = UiKit.card(this)
        sysCard.addView(UiKit.valueRow(this, "通知使用权（必需）", accessLabel()) {
            openNotificationAccess(this)
        })
        sysCard.addView(UiKit.divider(this))
        sysCard.addView(UiKit.valueRow(this, "测试播报", "点我试听（不受条件限制）") {
            VoiceAnnouncer.announceTest(this)
        })
        content.addView(sysCard)

        content.addView(UiKit.note(
            this,
            "\n说明：\n" +
                "· 「屏幕开启时静音」现在是可开关规则（默认开启）：开启时，屏幕开启（亮屏）\n" +
                "  或未锁屏（不锁屏）不朗读，只有息屏且锁屏中才播报；关闭后亮屏 / 解锁也照常\n" +
                "  朗读。开播前会再次检查，规则开启时亮屏 / 解锁瞬间立即停止并清空待播。\n" +
                "· 测试播报用于试听，不受屏幕 / 勿扰条件限制。\n" +
                "· 通知由系统实时回调触发，TTS 播完即释放，不增加常驻耗电。",
        ))

        // ---- 播报诊断：直接看到「通知进来了没有 / 卡在哪一步」 ----
        content.addView(UiKit.sectionTitle(this, "播报诊断"))
        content.addView(diagnoseCard())
        content.addView(UiKit.note(
            this,
            "用法：锁屏息屏，用另一台设备发一条通知，回到这里看「最近判定」。" +
                "若显示「跳过：…」说明链路正常、被该条件拦下；" +
                "若「最近收到通知」一直是「从未收到」，说明系统没把通知回调给本 App（服务未绑定）。",
        ))
    }

    /** 诊断卡片：服务连接状态 + 最近一条通知的判定结果 + 原始日志。 */
    private fun diagnoseCard(): android.view.View {
        val card = UiKit.card(this)

        val bound = NotifReaderService.connected && accessLabel() == "已授权"
        card.addView(UiKit.statusPill(
            this,
            if (bound) 0xFF34C759.toInt() else 0xFFFF3B30.toInt(),
            if (bound) "系统通知服务：已连接" else "系统通知服务：未连接（点下方重新连接）",
        ))
        card.addView(UiKit.divider(this))

        val received = NotifReaderService.lastReceivedAt
        card.addView(UiKit.statusPill(
            this,
            if (received > 0L) 0xFF0A84FF.toInt() else 0xFF8E8E93.toInt(),
            if (received > 0L) {
                "最近收到通知：${timeText(received)} · ${NotifReaderService.lastReceivedInfo}"
            } else {
                "最近收到通知：从未收到"
            },
        ))
        card.addView(UiKit.divider(this))
        card.addView(UiKit.statusPill(
            this,
            0xFF8E8E93.toInt(),
            "最近判定：${NotifReaderService.lastVerdict}",
        ))
        card.addView(UiKit.divider(this))

        // 操作行：重新连接 / 清空日志
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(UiKit.dp(this@NotifSettingsActivity, 12), UiKit.dp(this@NotifSettingsActivity, 6),
                UiKit.dp(this@NotifSettingsActivity, 12), UiKit.dp(this@NotifSettingsActivity, 6))
        }
        actions.addView(actionButton("重新连接服务") {
            val ok = runCatching {
                android.service.notification.NotificationListenerService.requestRebind(
                    ComponentName(this, NotifReaderService::class.java),
                )
                true
            }.getOrDefault(false)
            Toast.makeText(
                this,
                if (ok) "已请求重新连接，2 秒后看上面的状态" else "请求失败，请检查通知使用权",
                Toast.LENGTH_SHORT,
            ).show()
            content.postDelayed({ render() }, 1500)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        actions.addView(actionButton("清空日志") {
            EventLog.clear(this)
            render()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(actions)

        // 原始日志（只挑播报相关，避免「音量增强」等噪音淹没关键信息）
        val all = EventLog.readAll(this).trim().lines().filter { it.isNotBlank() }
        val relevant = all.filter { it.contains("NotifReader") || it.contains("VoiceAnnouncer") }
        val lines = (if (relevant.isEmpty()) all else relevant).takeLast(18)
        val logView = android.widget.TextView(this).apply {
            text = if (lines.isEmpty()) "（暂无日志。打开本页后收发一条通知再看）"
            else lines.joinToString("\n")
            textSize = 10f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(0xFF3A3A3C.toInt())
            setBackgroundColor(0xFFEDEDF0.toInt())
            setPadding(
                UiKit.dp(this@NotifSettingsActivity, 10), UiKit.dp(this@NotifSettingsActivity, 8),
                UiKit.dp(this@NotifSettingsActivity, 10), UiKit.dp(this@NotifSettingsActivity, 8),
            )
            setTextIsSelectable(true)
        }
        card.addView(logView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            marginStart = UiKit.dp(this@NotifSettingsActivity, 10)
            marginEnd = UiKit.dp(this@NotifSettingsActivity, 10)
            topMargin = UiKit.dp(this@NotifSettingsActivity, 4)
            bottomMargin = UiKit.dp(this@NotifSettingsActivity, 10)
        })
        return card
    }

    private fun actionButton(label: String, onClick: () -> Unit): android.view.View =
        android.widget.TextView(this).apply {
            text = label
            textSize = 14f
            gravity = android.view.Gravity.CENTER
            setTextColor(0xFF0A84FF.toInt())
            setPadding(0, UiKit.dp(this@NotifSettingsActivity, 10), 0, UiKit.dp(this@NotifSettingsActivity, 10))
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun timeText(ms: Long): String =
        java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(ms))

    private fun accessLabel(): String {
        val cn = ComponentName(this, NotifReaderService::class.java)
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
        val granted = flat?.contains(cn.flattenToString()) == true ||
            flat?.contains(cn.flattenToShortString()) == true
        return if (granted) "已授权" else "未授权（点此授权）"
    }
}

/** 打开系统「通知使用权」授权页。 */
internal fun openNotificationAccess(activity: Activity) {
    try {
        activity.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    } catch (t: Throwable) {
        Toast.makeText(activity, "请到 设置 → 通知 → 通知使用权 中授权", Toast.LENGTH_LONG).show()
    }
}
