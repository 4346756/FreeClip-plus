package com.huawei.freeclip.popup

import android.app.Notification
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * 通知播报服务（吸收自 XWWP/HeadsetNotifier 的 NotificationReaderService）。
 *
 * 过滤链（对应设置项）：
 * 1. 通知播报总开关（关闭即停止播报任何通知）；
 * 2. 跳过本应用（蓝牙耳机电量）内容 —— 避免和电量语音重复播报；
 * 3. 播报 App 选择（全部应用 / 只播报勾选的应用）；
 * 4. 勿扰时段；
 * 5. 静音规则（可开关，默认开）：屏幕开启（亮屏）或未锁屏时不播报（入队时查一次，VoiceAnnouncer 开播前复检）；
 * 6. 仅耳机连接时播报（默认开，AirPods 行为）；
 * 7. 跳过常驻通知 / 分组摘要；
 * 8. 播报内容组装（应用名 / 标题 / 正文 + 文本处理规则）；
 * 9. 短时间内同内容去重。
 *
 * 无后台轮询：只依赖系统 onNotificationPosted 回调，不增加常驻耗电。
 */
class NotifReaderService : NotificationListenerService() {

    companion object {
        /** 同一条内容在该时间窗内不重复播报。 */
        private const val DEDUP_WINDOW_MS = 60_000L

        /** 服务是否已连上系统（同进程内存态，供设置页「播报诊断」显示）。 */
        @Volatile
        var connected: Boolean = false

        /** 最近一次收到通知的时间戳（0 = 从未收到）。 */
        @Volatile
        var lastReceivedAt: Long = 0L

        /** 最近一次判定结果，如「已播报：微信，张三」/「跳过：白名单未勾选」。 */
        @Volatile
        var lastVerdict: String = "（暂无）"

        /** 最近一次收到通知的包名 + 文本摘要。 */
        @Volatile
        var lastReceivedInfo: String = "（暂无）"
    }

    /** key -> (上次播报文本, 时间) */
    private val recent = HashMap<String, Pair<String, Long>>()

    override fun onCreate() {
        super.onCreate()
        // 关键：服务被系统拉起时也要初始化日志，否则 EventLog 拿不到 Context，
        // 出问题时设置页日志是空的，等于摸黑排查。
        XposedLog.init(this)
        XposedLog.i("NotifReader: service onCreate")
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        XposedLog.init(this)
        connected = true
        XposedLog.i("NotifReader: 已连接系统通知服务")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        connected = false
        XposedLog.i("NotifReader: 已断开系统通知服务")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        try {
            handle(sbn ?: return)
        } catch (t: Throwable) {
            XposedLog.i("NotifReader: handle failed ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun reject(reason: String) {
        lastVerdict = "跳过：$reason"
        XposedLog.i("NotifReader: skip $reason")
    }

    private fun handle(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return

        lastReceivedAt = System.currentTimeMillis()
        lastReceivedInfo = pkg

        // 1. 通知播报总开关（关闭即停止播报功能）
        if (!AppSettings.notifyEnabled(this)) {
            reject("总开关已关闭")
            return
        }
        // 2. 本 App 内容不播报（电量卡片/通知已由电量语音覆盖）
        if (AppSettings.getBoolean(this, AppSettings.KEY_SKIP_SELF, true) && pkg == packageName) {
            reject("本应用通知（$pkg）")
            return
        }
        // 3. 播报 App 选择（全部应用 / 只播报勾选的应用）
        if (!AppSettings.shouldReadPackage(this, pkg)) {
            reject("App 选择未包含 $pkg")
            return
        }
        // 4. 勿扰时段
        if (AppSettings.isInDndWindow(this)) {
            reject("勿扰时段内")
            return
        }
        // 5. 静音规则（可在设置里关闭）：屏幕开启（亮屏）或未锁屏（不锁屏）时不播报
        if (AppSettings.isQuietNow(this)) {
            reject("屏幕开启/已解锁（静音规则已开启）")
            return
        }
        // 6. 仅耳机连接时播报（判定统一走 HeadsetState，含断开静默窗 + 输出设备校验）
        if (AppSettings.getBoolean(this, AppSettings.KEY_BT_ONLY, true)) {
            if (!HeadsetState.isConnected(this)) {
                reject("未检测到蓝牙耳机连接（${HeadsetState.lastReason}）")
                return
            }
        }
        // 7. 常驻通知 / 分组摘要
        val flags = sbn.notification?.flags ?: 0
        if (flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_GROUP_SUMMARY) != 0) {
            reject("常驻/分组摘要通知")
            return
        }

        // 8. 组装播报文本
        val text = createAnnouncement(sbn)
        if (text == null) {
            reject("内容为空（可能三项读取全关）")
            return
        }

        // 9. 去重
        if (isDuplicate(sbn.key, text)) {
            reject("60 秒内重复内容")
            return
        }

        lastVerdict = "已播报：$text"
        lastReceivedInfo = "$pkg · $text"
        XposedLog.i("NotifReader: announce [$pkg] '$text'")
        VoiceAnnouncer.announceNotification(this, text)
    }

    private fun createAnnouncement(sbn: StatusBarNotification): String? {
        val extras = sbn.notification?.extras ?: return null
        fun cs(key: String): String =
            (extras.getCharSequence(key) ?: "").toString().trim()

        // ---- 正文 ----
        var body = cs(Notification.EXTRA_BIG_TEXT)
        if (body.isEmpty()) body = cs(Notification.EXTRA_TEXT)
        if (body.isEmpty()) {
            val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            if (lines != null && lines.isNotEmpty()) body = (lines[lines.size - 1] ?: "").toString().trim()
        }

        // ---- 联系人 / 会话名（标题），多级回退 ----
        var title = cs(Notification.EXTRA_TITLE)
        if (title.isEmpty()) title = cs(Notification.EXTRA_CONVERSATION_TITLE)   // 会话名（聊天类）
        if (title.isEmpty()) title = cs(Notification.EXTRA_SUB_TEXT)             // 副标题
        if (title.isEmpty()) title = cs(Notification.EXTRA_TITLE_BIG)            // 大标题
        if (title.isEmpty()) title = lastMessagingSender(extras)                 // 最后一条发送者

        if (title.isEmpty() && body.isEmpty()) return null

        val appName = resolveAppLabel(sbn.packageName)
        val composed = TextFormatter.compose(
            appName,
            title,
            body,
            AppSettings.getBoolean(this, AppSettings.KEY_READ_APP_NAME, true),
            AppSettings.getBoolean(this, AppSettings.KEY_READ_TITLE, true),
            AppSettings.getBoolean(this, AppSettings.KEY_READ_BODY, true),
            AppSettings.getInt(this, AppSettings.KEY_MAX_BODY_LEN, 80),
            AppSettings.getBoolean(this, AppSettings.KEY_CODE_DIGITS, true),
            this,
        )
        return composed.ifEmpty { null }
    }

    /**
     * 从 MessagingStyle 消息数组取最后一条的发送者名（联系人名）。
     * 兼容三种载体：Bundle("sender")、Person、MessagingStyle.Message。
     */
    private fun lastMessagingSender(extras: Bundle): String {
        return try {
            val arr = extras.get(Notification.EXTRA_MESSAGES) as? Array<*> ?: return ""
            val last = arr.lastOrNull() ?: return ""
            when (last) {
                is Bundle -> (last.getCharSequence("sender") ?: "").toString().trim()
                is android.app.Person -> (last.name ?: "").toString().trim()
                else -> {
                    val sender = last.javaClass.getMethod("getSender").invoke(last)
                    when (sender) {
                        is CharSequence -> sender.toString().trim()
                        is android.app.Person -> (sender.name ?: "").toString().trim()
                        else -> ""
                    }
                }
            }
        } catch (t: Throwable) {
            ""
        }
    }

    private fun resolveAppLabel(pkg: String): String {
        // 1) 常规方式
        val label = runCatching {
            val pm = packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString().trim()
        }.getOrNull()
        if (!label.isNullOrEmpty()) return label
        // 2) 兜底：直接用通知 extra 里的应用名
        return runCatching {
            val flat = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(flat).toString().trim()
        }.getOrDefault(pkg)
    }

    private fun isDuplicate(key: String, text: String): Boolean {
        val now = System.currentTimeMillis()
        synchronized(recent) {
            if (recent.size > 200) {
                val it = recent.entries.iterator()
                while (it.hasNext()) {
                    if (now - it.next().value.second > DEDUP_WINDOW_MS) it.remove()
                }
            }
            val last = recent[key]
            if (last != null && last.first == text && now - last.second < DEDUP_WINDOW_MS) {
                return true
            }
            recent[key] = text to now
        }
        return false
    }

    // 耳机判定见 [HeadsetState]：对「断开后系统设备列表残留」「profile 查不到权限」
    // 等 Pixel / Android 15 上的常见情况做了防护，并在断开瞬间立刻掐断播报。
}
