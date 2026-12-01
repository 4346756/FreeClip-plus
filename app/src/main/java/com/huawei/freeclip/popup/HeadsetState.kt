package com.huawei.freeclip.popup

import android.Manifest
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap

/**
 * 耳机连接状态中心 —— 播报链路里唯一的「耳机在不在」判定源。
 *
 * 为什么需要它（v5.7 的 bug）：
 * 旧实现每次在 [NotifReaderService] 里临时查一遍系统，判定过于宽松——
 * 「输出设备里没有蓝牙 → 去查 profile → profile 查不到就 return true」，
 * 于是耳机断开后只要 profile 查询失败（Pixel / Android 15 上很常见），
 * 就会被当成「耳机还在」，TTS 用扬声器念出来。
 *
 * v5.9 追加：**按设备过滤**。手机同时连着 Pixel Watch 这类支持「通话」的手表时，
 * 系统会把它也算成蓝牙音频设备，「仅耳机连接时播报」于是在耳机断开后依然成立。
 * 打开「播报设备」开关并勾选真正的耳机后，[AppSettings.allowsBtDevice] 会把
 * 其它设备挡在门外。
 *
 * v6.1 追加：**没配置白名单也要挡住手表**。手表插上后「又开始播报」的根因有三：
 * 1. 白名单没开 / 被清空时 [AppSettings.allowsBtDevice] 一律放行 → 手表被当耳机；
 * 2. 手表只支持 HFP（SCO），根本不能放音乐，却和 A2DP 一样算「蓝牙音频设备」；
 * 3. 手表连接广播被当成「耳机重连」，把刚断开那台耳机的残留误判为已重连。
 * 现在：候选必须同时是媒体型输出（A2DP / LE Audio / 助听器），并且通过
 * 设备名 / 白名单判定；手表连接只失效缓存，不再刷新「耳机重连」时间戳。
 *
 * 策略是「默认不信、必须自证」：
 * - 收到蓝牙断开广播后的 [DISCONNECT_GUARD_MS] 内，一律视为未连接（Android 的
 *   A2DP 输出设备在断开后常有数秒残留）；
 * - [AudioManager.getDevices] 能拿到输出列表时，以它为准：没有蓝牙设备就是没有，
 *   **不再往下兜底**；有蓝牙设备但不在白名单里 / 是手表，同样判否；
 * - 刚断开那台设备的残留，需要 A2DP 或「连接广播」二次确认才算重连；
 * - 全部查不出来时按未连接处理 —— 宁可少播一次，也绝不外放。
 */
internal object HeadsetState {

    /** 断开广播后的强制静默窗（覆盖系统输出设备的残留时间）。 */
    private const val DISCONNECT_GUARD_MS = 3_000L

    /** 断开后多久之内，列表里的同一台设备需要被二次确认才算「真重连」。 */
    private const val RECONNECT_CONFIRM_MS = 30_000L

    /** 判定结果缓存时间，避免一条通知里反复做 IPC。 */
    private const val CACHE_TTL_MS = 800L

    @Volatile private var lastDisconnectedAt = -1L
    @Volatile private var lastConnectedAt = -1L
    @Volatile private var lastDisconnectedAddr: String? = null
    @Volatile private var lastConnectedAddr: String? = null
    @Volatile private var cachedAt = -1L
    @Volatile private var cachedValue = false

    /** 广播维护的「已连接蓝牙地址」集合，profile 兜底判定时用。 */
    private val connectedAddrs = ConcurrentHashMap.newKeySet<String>()

    /** 最近一次判定的依据，写进播报日志 / 诊断页，出问题不用猜。 */
    @Volatile
    var lastReason: String = "未查询"
        private set

    // ------------------------------------------------------------------
    // 广播入口
    // ------------------------------------------------------------------

    /** 蓝牙连接 → 刷新状态，允许后续判定为已连接。 */
    fun onConnected(address: String? = null) {
        lastConnectedAt = SystemClock.elapsedRealtime()
        val a = normalizeAddr(address)
        if (a.isNotEmpty()) {
            lastConnectedAddr = a
            connectedAddrs.add(a)
        }
        invalidate()
        XposedLog.i("HeadsetState: connected signal addr=${a.ifEmpty { "?" }}")
    }

    /**
     * 非耳机设备（手表 / 车机等）连接：只失效缓存，**不刷新「耳机重连」时间戳**。
     *
     * 之前这里误用 [onConnected]：手表一连上就把 lastConnectedAt 更新成「刚刚」，
     * 于是「刚断开那台耳机的输出残留」被当成已确认重连，通知继续播、继续外放。
     */
    fun onOtherDeviceConnected(address: String? = null) {
        invalidate()
        XposedLog.i("HeadsetState: other device connected addr=${normalizeAddr(address).ifEmpty { "?" }} -> cache only")
    }

    /**
     * 任意蓝牙设备断开：只记时间 + 失效缓存，用于开启断开静默窗。
     * （手表、车机等断开也走这里，代价仅仅是 3 秒内不播报，不打断正在播的内容。）
     */
    fun noteDisconnected(address: String? = null) {
        lastDisconnectedAt = SystemClock.elapsedRealtime()
        val a = normalizeAddr(address)
        if (a.isNotEmpty()) {
            lastDisconnectedAddr = a
            connectedAddrs.remove(a)
        }
        cachedAt = -1L
        cachedValue = false
        lastReason = "刚收到断开广播"
    }

    /**
     * 耳机断开（ACL_DISCONNECTED / A2DP / HFP 断开）→ 立刻开静默窗，
     * 并终止正在播 / 待播的通知播报（脚本仍在队列里的那条，开播时路由已经切回扬声器）。
     */
    fun onDisconnected(@Suppress("UNUSED_PARAMETER") context: Context, address: String? = null) {
        noteDisconnected(address)
        XposedLog.i("HeadsetState: disconnected signal -> guard ${DISCONNECT_GUARD_MS}ms")
        // 断开瞬间系统输出的设备列表往往还没刷新，这里不做同步查询；
        // 关键是立刻掐掉正在播/待播的通知，避免后半句从扬声器漏出来。
        VoiceAnnouncer.abortForHeadsetLoss()
    }

    /** 丢弃缓存（音频路由变化时调用）。 */
    fun invalidate() {
        cachedAt = -1L
    }

    /** 清空记录的连接/断开时间（服务重建、测试时用）。 */
    fun reset() {
        lastDisconnectedAt = -1L
        lastConnectedAt = -1L
        lastDisconnectedAddr = null
        lastConnectedAddr = null
        connectedAddrs.clear()
        invalidate()
        lastReason = "已重置"
    }

    /** 当前所有「已知在连」的蓝牙地址（诊断用）。 */
    fun knownAddresses(): Set<String> = connectedAddrs.toSet()

    // ------------------------------------------------------------------
    // 判定
    // ------------------------------------------------------------------

    /** 当前是否有可用的蓝牙音频设备（可作为播报输出，且通过设备白名单）。 */
    fun isConnected(context: Context): Boolean {
        val now = SystemClock.elapsedRealtime()

        // 静默窗：断开广播到达后无条件判否，绕开系统输出设备的残留期
        if (lastDisconnectedAt >= 0 && now - lastDisconnectedAt < DISCONNECT_GUARD_MS) {
            lastReason = "断开后静默窗（${now - lastDisconnectedAt}ms）"
            return false
        }
        if (cachedAt >= 0 && now - cachedAt < CACHE_TTL_MS) return cachedValue

        val value = query(context)
        cachedAt = now
        cachedValue = value
        return value
    }

    private fun query(context: Context): Boolean {
        val sinceDisc = elapsedSince(lastDisconnectedAt)
        // 只看「媒体型」profile：A2DP / LE Audio。手表大多只有 HFP，不能算数。
        val profile = runCatching { profileMediaConnected(context) }.getOrNull()

        // 1) 输出设备列表：能拿到非空列表就以它为准
        val am = context.getSystemService(AudioManager::class.java)
        val outs = if (am == null) null else runCatching {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        }.getOrNull()

        if (outs != null && outs.isNotEmpty()) {
            val btOuts = outs.filter { it.type in btTypes }
            // 媒体型输出：只有这些才放得出音乐 / TTS。SCO 是通话声道，手表 / 车机常见。
            val mediaOuts = btOuts.filter { it.type in mediaTypes }
            if (mediaOuts.isNotEmpty()) {
                // 再过滤手表 / 手环 + 白名单：连着手表时只有勾选的耳机才算数
                val picked = mediaOuts.firstOrNull { dev ->
                    AppSettings.allowsBtDevice(context, addressOf(dev), nameOf(dev))
                }
                if (picked == null) {
                    lastReason =
                        "已连蓝牙设备不可播报（${mediaOuts.joinToString("、") { nameOf(it) }}）"
                    return false
                }
                // 刚断开的那台设备的残留：需要 A2DP 或连接广播二次确认
                val addr = addressOf(picked)
                val suspectStale = sinceDisc < RECONNECT_CONFIRM_MS &&
                    !reconnectedAfter(lastConnectedAt, lastDisconnectedAt) &&
                    (addr.isEmpty() || addr.equals(lastDisconnectedAddr, ignoreCase = true))
                if (suspectStale && profile != true) {
                    lastReason = "输出列表残留 ${nameOf(picked)}（未确认重连）"
                    return false
                }
                lastReason = "蓝牙输出 ${nameOf(picked)}（${typeName(picked.type)}）"
                return true
            }
            // 有蓝牙设备但都不是媒体型（手表 / 车机的通话声道）：不能放音乐，直接判否
            if (btOuts.isNotEmpty()) {
                lastReason = "已连蓝牙无媒体输出（${btOuts.joinToString("、") { nameOf(it) }}），不播报"
                return false
            }
            // 明确没有蓝牙输出：到此为止，不再兜底（外放根因就在这里）
            if (profile == true && allowsAnyKnown(context) &&
                (sinceDisc >= RECONNECT_CONFIRM_MS || reconnectedAfter(lastConnectedAt, lastDisconnectedAt))
            ) {
                lastReason = "输出列表无蓝牙，但 A2DP 已连接"
                return true
            }
            lastReason = "输出列表无蓝牙设备（${outs.size} 个输出）"
            return false
        }

        // 2) 拿不到输出列表：退回媒体 profile
        if (profile == true) {
            if (!allowsAnyKnown(context)) {
                lastReason = "A2DP 已连接，但设备不可播报"
                return false
            }
            lastReason = "A2DP 已连接（无输出列表）"
            return true
        }

        // 3) 全查不出来 / 仅 HFP：按未连接处理
        lastReason = "状态未知 → 判未连接"
        return false
    }

    /** 已知在连的设备里，是否有任何一个通过白名单。未开启过滤时恒为 true。 */
    private fun allowsAnyKnown(context: Context): Boolean {
        if (!AppSettings.btDeviceFilterEnabled(context)) return true
        val known = buildSet {
            connectedAddrs.forEach { add(it) }
            lastConnectedAddr?.let { add(it) }
        }
        if (known.isEmpty()) return false
        return known.any { AppSettings.allowsBtDevice(context, it, null) }
    }

    /**
     * 媒体型蓝牙 profile 连接状态（A2DP / LE Audio）。
     *
     * 只看这两种：手表、车机通常只有 HFP，连上了也放不出音乐，不能算「耳机在」。
     * @return null 表示查不出来（无权限 / 蓝牙关闭 / 异常）
     */
    private fun profileMediaConnected(context: Context): Boolean? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }
        val bm = context.getSystemService(BluetoothManager::class.java) ?: return null
        val adapter = bm.adapter ?: return null
        if (!adapter.isEnabled) return false
        val a2dp = adapter.getProfileConnectionState(BluetoothProfile.A2DP)
        if (a2dp == BluetoothProfile.STATE_CONNECTED) return true
        // LE Audio（API 33+，部分耳机只走这条）
        if (Build.VERSION.SDK_INT >= 33) {
            val le = runCatching {
                adapter.getProfileConnectionState(BluetoothProfile.LE_AUDIO)
            }.getOrNull()
            if (le == BluetoothProfile.STATE_CONNECTED) return true
        }
        if (a2dp == BluetoothProfile.STATE_DISCONNECTED) return false
        // 处于 CONNECTING / DISCONNECTING 等中间态
        return null
    }

    private fun addressOf(dev: AudioDeviceInfo): String =
        runCatching { dev.address }.getOrNull()?.trim()?.uppercase().orEmpty()

    private fun nameOf(dev: AudioDeviceInfo): String =
        runCatching { dev.productName?.toString() }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            ?: typeName(dev.type)

    private fun normalizeAddr(address: String?): String =
        address?.trim()?.uppercase().orEmpty()

    private fun elapsedSince(t: Long): Long =
        if (t < 0) Long.MAX_VALUE else SystemClock.elapsedRealtime() - t

    /** 断开之后是否又收到过连接广播（同毫秒也算重连成功）。 */
    private fun reconnectedAfter(connectedAt: Long, disconnectedAt: Long): Boolean =
        connectedAt > 0 && connectedAt >= disconnectedAt

    private val btTypes: Set<Int> = HashSet<Int>(6).apply {
        add(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        add(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) add(AudioDeviceInfo.TYPE_HEARING_AID)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(AudioDeviceInfo.TYPE_BLE_HEADSET)
            add(AudioDeviceInfo.TYPE_BLE_SPEAKER)
            add(AudioDeviceInfo.TYPE_BLE_BROADCAST)
        }
    }

    /** 能放音乐 / TTS 的媒体型输出（不含 SCO：那是通话声道，手表常用）。 */
    private val mediaTypes: Set<Int> = HashSet<Int>(5).apply {
        add(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) add(AudioDeviceInfo.TYPE_HEARING_AID)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(AudioDeviceInfo.TYPE_BLE_HEADSET)
            add(AudioDeviceInfo.TYPE_BLE_SPEAKER)
        }
    }

    private fun typeName(type: Int): String = when (type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "A2DP"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "SCO"
        AudioDeviceInfo.TYPE_HEARING_AID -> "助听器"
        else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            when (type) {
                AudioDeviceInfo.TYPE_BLE_HEADSET -> "LE 耳机"
                AudioDeviceInfo.TYPE_BLE_SPEAKER -> "LE 音箱"
                AudioDeviceInfo.TYPE_BLE_BROADCAST -> "LE 广播"
                else -> "type=$type"
            }
        } else {
            "type=$type"
        }
    }
}
