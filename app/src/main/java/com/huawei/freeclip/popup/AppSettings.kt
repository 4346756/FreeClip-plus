package com.huawei.freeclip.popup

import android.content.Context
import android.content.SharedPreferences

/**
 * 播报设置集中管理（对应 HeadsetNotifier 的设置体系）。
 *
 * 分组：
 * - 播报内容：应用名 / 标题 / 正文 / 文本处理规则 / 电量语音
 * - 语音与音量：语速 / 音量增强 / TTS 引擎
 * - 播报白名单：只播报指定应用，空 = 全部播报
 * - 勿扰时段：该时段内不播报
 * - 高级设置：播报条件（解锁后不播报、跳过本应用、仅耳机连接时）与系统集成
 */
internal object AppSettings {
    private const val PREF = "freeclip_settings"
    private const val OLD_PREF = "freeclip_voice_pref"

    // ---- 播报内容 ----
    const val KEY_BATTERY_SPEAK = "battery_speak"          // 电量语音播报（连接/入盒）
    const val KEY_READ_APP_NAME = "read_app_name"
    const val KEY_READ_TITLE = "read_title"
    const val KEY_READ_BODY = "read_body"
    const val KEY_MAX_BODY_LEN = "max_body_len"
    const val KEY_CODE_DIGITS = "code_digits"              // 验证码逐位朗读

    // ---- 语音与音量 ----
    const val KEY_SPEECH_RATE = "speech_rate"              // 百分比 50~200
    const val KEY_VOLUME_BOOST = "volume_boost"
    const val KEY_VOLUME_PERCENT = "volume_percent"        // 增强到最大音量的百分比
    const val KEY_TTS_ENGINE = "tts_engine"                // 空 = 系统默认引擎

    // ---- 播报白名单 ----
    const val KEY_ALLOWED_PACKAGES = "allowed_packages"    // StringSet；配合模式使用
    const val KEY_WHITELIST_MODE = "whitelist_mode"        // WL_ALL / WL_SELECTED
    const val WL_ALL = "all"                               // 全部应用都播报
    const val WL_SELECTED = "selected"                     // 只播报勾选的应用

    // ---- 勿扰时段 ----
    const val KEY_DND_ENABLED = "dnd_enabled"
    const val KEY_DND_START = "dnd_start_min"              // 一天中的分钟 0..1439
    const val KEY_DND_END = "dnd_end_min"

    // ---- 高级设置 ----
    const val KEY_NOTIFY_ENABLED = "notify_enabled"        // 通知播报总开关
    const val KEY_SKIP_SELF = "skip_self"                  // 跳过本应用通知
    const val KEY_BT_ONLY = "bt_only"                      // 仅耳机连接时播报通知
    const val KEY_BEEP = "beep_before_speech"
    const val KEY_SCREEN_ON_MUTE = "screen_on_mute"        // 屏幕开启/已解锁时静音（可开关，默认开）

    // ---- 播报设备（按蓝牙设备过滤，解决「手表被当成耳机」） ----
    const val KEY_BT_DEVICE_FILTER = "bt_device_filter"    // 只在勾选的蓝牙设备上播报
    const val KEY_BT_ALLOWED = "bt_allowed_devices"        // StringSet，条目 "MAC|名称"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun getBoolean(context: Context, key: String, def: Boolean): Boolean =
        runCatching { prefs(context).getBoolean(key, def) }.getOrDefault(def)

    fun setBoolean(context: Context, key: String, value: Boolean) {
        runCatching { prefs(context).edit().putBoolean(key, value).apply() }
    }

    fun getInt(context: Context, key: String, def: Int): Int =
        runCatching { prefs(context).getInt(key, def) }.getOrDefault(def)

    fun setInt(context: Context, key: String, value: Int) {
        runCatching { prefs(context).edit().putInt(key, value).apply() }
    }

    fun getString(context: Context, key: String, def: String): String =
        runCatching { prefs(context).getString(key, def) }.getOrNull() ?: def

    fun getLong(context: Context, key: String, def: Long): Long =
        runCatching { prefs(context).getLong(key, def) }.getOrDefault(def)

    fun setLong(context: Context, key: String, value: Long) {
        runCatching { prefs(context).edit().putLong(key, value).apply() }
    }

    fun setString(context: Context, key: String, value: String) {
        runCatching { prefs(context).edit().putString(key, value).apply() }
    }

    fun getAllowedPackages(context: Context): Set<String> =
        runCatching { prefs(context).getStringSet(KEY_ALLOWED_PACKAGES, emptySet()) ?: emptySet() }
            .getOrDefault(emptySet())

    fun setAllowedPackages(context: Context, pkgs: Set<String>) {
        runCatching { prefs(context).edit().putStringSet(KEY_ALLOWED_PACKAGES, pkgs).apply() }
    }

    /**
     * 白名单模式。未显式设置过时自动推断（兼容旧语义）：
     * 勾选过应用 = 只播报勾选的；从未勾选 = 全部应用。
     */
    fun whitelistMode(context: Context): String {
        val p = prefs(context)
        if (!p.contains(KEY_WHITELIST_MODE)) {
            return if (getAllowedPackages(context).isEmpty()) WL_ALL else WL_SELECTED
        }
        return getString(context, KEY_WHITELIST_MODE, WL_ALL)
    }

    fun setWhitelistMode(context: Context, mode: String) {
        setString(context, KEY_WHITELIST_MODE, mode)
    }

    /** 该包名的通知是否允许播报（按白名单模式判定）。 */
    fun shouldReadPackage(context: Context, pkg: String): Boolean {
        return when (whitelistMode(context)) {
            WL_SELECTED -> getAllowedPackages(context).contains(pkg)
            else -> true
        }
    }

    /** 通知播报总开关（关闭即停止播报任何通知）。 */
    fun notifyEnabled(context: Context): Boolean =
        getBoolean(context, KEY_NOTIFY_ENABLED, true)

    /** 电量语音播报开关。首次运行时迁移旧版 VoiceAnnouncer 的开关状态。 */
    fun batterySpeakEnabled(context: Context): Boolean {
        val p = prefs(context)
        if (!p.contains(KEY_BATTERY_SPEAK)) {
            val old = runCatching {
                context.applicationContext.getSharedPreferences(OLD_PREF, Context.MODE_PRIVATE)
                    .getBoolean("enabled", true)
            }.getOrDefault(true)
            p.edit().putBoolean(KEY_BATTERY_SPEAK, old).apply()
            return old
        }
        return getBoolean(context, KEY_BATTERY_SPEAK, true)
    }

    /** 当前时间是否处于勿扰时段（支持跨天区间，如 23:00~07:00）。 */
    fun isInDndWindow(context: Context): Boolean {
        if (!getBoolean(context, KEY_DND_ENABLED, false)) return false
        val now = java.util.Calendar.getInstance()
        val minute = now.get(java.util.Calendar.HOUR_OF_DAY) * 60 + now.get(java.util.Calendar.MINUTE)
        val start = getInt(context, KEY_DND_START, 23 * 60)
        val end = getInt(context, KEY_DND_END, 7 * 60)
        if (start == end) return false
        return if (start < end) minute in start until end else minute >= start || minute < end
    }

    /** 勿扰时段描述，如「已关闭」「23:00 - 07:00」。 */
    fun dndSummary(context: Context): String {
        if (!getBoolean(context, KEY_DND_ENABLED, false)) return "已关闭"
        val s = getInt(context, KEY_DND_START, 23 * 60)
        val e = getInt(context, KEY_DND_END, 7 * 60)
        return "%02d:%02d - %02d:%02d".format(s / 60, s % 60, e / 60, e % 60)
    }

    /** 白名单摘要，如「全部应用」「仅勾选 5 个」「仅勾选（未选择）」。 */
    fun whitelistSummary(context: Context): String {
        return when (whitelistMode(context)) {
            WL_SELECTED -> {
                val n = getAllowedPackages(context).size
                if (n == 0) "仅勾选（未选择）" else "仅勾选 $n 个"
            }
            else -> "全部应用"
        }
    }

    /** 「屏幕开启 / 已解锁时静音」是否启用（默认开启，保持旧行为不变）。 */
    fun screenOnMuteEnabled(context: Context): Boolean =
        getBoolean(context, KEY_SCREEN_ON_MUTE, true)

    fun setScreenOnMuteEnabled(context: Context, enabled: Boolean) {
        setBoolean(context, KEY_SCREEN_ON_MUTE, enabled)
    }

    /**
     * 当前是否处于「必须静音」状态（由 [KEY_SCREEN_ON_MUTE] 开关控制）：
     * - 开关关闭 → 永远不静音（亮屏 / 解锁也会播报）；
     * - 开关开启时：屏幕开启（亮屏 / 正在使用）→ 静音；未锁屏（已解锁）→ 静音。
     *
     * 开关开启时只有「息屏 + 锁屏中」才允许播报；拿不到系统服务按静音（宁可不播）。
     */
    fun isQuietNow(context: Context): Boolean {
        if (!screenOnMuteEnabled(context)) return false
        val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
        val screenOn = pm?.isInteractive ?: true            // 拿不到 → 当亮屏（静音）
        // 锁屏判定双重确认（isKeyguardLocked || isDeviceLocked），拿不到 → 当未锁（静音）
        val keyguardLocked = (km?.isKeyguardLocked == true) || (km?.isDeviceLocked == true)
        return screenOn || !keyguardLocked
    }

    // ------------------------------------------------------------------
    // 播报设备（蓝牙设备白名单）
    // ------------------------------------------------------------------

    /**
     * 是否启用「只在指定蓝牙设备上播报」。
     *
     * 起因：手机同时连着 Pixel Watch 这类支持「通话」的手表时，系统会把它当作
     * 蓝牙音频设备，于是「仅耳机连接时播报」在耳机断开后仍然成立 —— 通知被念到扬声器上。
     * 打开这个开关后，只有勾选的设备（真正的那副耳机）才算数。
     */
    fun btDeviceFilterEnabled(context: Context): Boolean =
        getBoolean(context, KEY_BT_DEVICE_FILTER, false)

    fun setBtDeviceFilterEnabled(context: Context, enabled: Boolean) {
        setBoolean(context, KEY_BT_DEVICE_FILTER, enabled)
    }

    /**
     * 白名单条目，格式 `"AA:BB:CC:DD:EE:FF|设备名"`。
     * 存名称是为了兜底：个别系统上 [android.media.AudioDeviceInfo.getAddress] 返回空串，
     * 这时还能按设备名匹配。
     */
    fun getAllowedBtEntries(context: Context): Set<String> =
        runCatching { prefs(context).getStringSet(KEY_BT_ALLOWED, emptySet()) ?: emptySet() }
            .getOrDefault(emptySet())

    fun setAllowedBtEntries(context: Context, entries: Set<String>) {
        runCatching { prefs(context).edit().putStringSet(KEY_BT_ALLOWED, entries).apply() }
    }

    /**
     * 手表 / 手环 / 运动表等「不能当耳机用」的设备名关键词。
     * 这类设备通常只支持 HFP（通话），不放音乐；Pixel Watch 就是典型。
     */
    private val WEARABLE_KEYWORDS = arrayOf(
        "watch", "smartwatch", "手表", "手錶", "手环", "腕表", "智慧表",
        "fitbit", "garmin", "amazfit", "mi band", "smart band", "smartband",
        "wear os", "wearos", "tracker",
    )

    /** 设备名是否像手表 / 手环。 */
    fun looksLikeWearable(name: String?): Boolean {
        val n = name?.lowercase()?.trim().orEmpty()
        if (n.isEmpty()) return false
        return WEARABLE_KEYWORDS.any { n.contains(it) }
    }

    /**
     * 该蓝牙设备是否允许触发播报。
     *
     * 两层判定：
     * 1. 「只在指定设备上播报」开启且已勾选 → **严格按白名单**（用户说了算）；
     * 2. 否则 → 自动排除手表 / 手环类设备。
     *
     * 第 2 层是关键：即使没打开上面的开关、或白名单被清空，连着手表也不会再播报，
     * 不需要用户额外配置。之前「连上手表又开始念」就是缺了这一层——白名单没开时
     * [allowsBtDevice] 一律放行，手表自然被当成耳机。
     */
    fun allowsBtDevice(context: Context, address: String?, name: String?): Boolean {
        if (btDeviceFilterEnabled(context)) {
            val entries = getAllowedBtEntries(context)
            if (entries.isNotEmpty()) {
                val a = address?.trim()?.uppercase().orEmpty()
                val n = name?.trim().orEmpty()
                return entries.any { e ->
                    val sep = e.indexOf('|')
                    val entryAddr = if (sep >= 0) e.substring(0, sep) else e
                    val entryName = if (sep >= 0) e.substring(sep + 1) else ""
                    (a.isNotEmpty() && entryAddr.equals(a, ignoreCase = true)) ||
                        (n.isNotEmpty() && entryName.isNotEmpty() && entryName.equals(n, ignoreCase = true))
                }
            }
        }
        // 未启用过滤（或启用了但一个没勾）：自动挡掉手表 / 手环
        return !looksLikeWearable(name)
    }

    /** 播报设备摘要，用于设置页右侧文字。 */
    fun btDeviceSummary(context: Context): String {
        if (!btDeviceFilterEnabled(context)) return "自动排除手表"
        val n = getAllowedBtEntries(context).size
        return if (n == 0) "已开启 · 未勾选（自动排除手表）" else "已开启 · $n 个设备"
    }

    /** 屏幕状态描述（供设置页 / 主页实时显示，随开关变化）。 */
    fun screenStateLabel(context: Context): String {
        if (!screenOnMuteEnabled(context)) return "规则已关闭 · 亮屏 / 解锁时也会播报"
        val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
        val screenOn = pm?.isInteractive ?: true
        val keyguardLocked = km?.isKeyguardLocked ?: false
        return when {
            screenOn -> "屏幕开启 → 静音"
            !keyguardLocked -> "已解锁 → 静音"
            else -> "息屏 · 锁屏中 → 正常播报"
        }
    }
}
