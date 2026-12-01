package com.huawei.freeclip.popup

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * 播报设备（蓝牙设备白名单）。
 *
 * 解决的场景：手机同时连着 Pixel Watch 这类支持「通话」的手表，系统会把它也算成
 * 蓝牙音频设备 —— 耳机断开了，「仅耳机连接时播报」依然成立，通知就外放到扬声器上。
 *
 * 打开开关并只勾选真正的耳机后，只有这些设备连接时才会朗读通知。
 * 白名单条目格式 `"MAC|名称"`：地址是主判据，名称用于地址取不到时兜底。
 */
class SpeakerDeviceActivity : Activity() {

    private class Dev(val name: String, val addr: String, val connected: Boolean)

    private lateinit var content: LinearLayout
    private val devices = mutableListOf<Dev>()
    private val selected = mutableSetOf<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "播报设备"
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
        selected.clear()
        selected.addAll(AppSettings.getAllowedBtEntries(this))
        loadDevices()
        seedIfNeeded()
        render()
    }

    /**
     * 首次打开时，把「看起来是耳机」的设备预先勾上（**不会**自动打开开关）。
     * 这样用户只要把开关一拨就生效，不用从一堆设备里找。
     */
    private fun seedIfNeeded() {
        if (AppSettings.getBoolean(this, KEY_SEEDED, false)) return
        AppSettings.setBoolean(this, KEY_SEEDED, true)
        if (selected.isNotEmpty()) return
        val pre = devices.filter { looksLikeHeadset(it.name) }
        if (pre.isEmpty()) return
        pre.forEach { selected.addAll(entryCandidates(it)) }
        AppSettings.setAllowedBtEntries(this, selected.toSet())
    }

    // ------------------------------------------------------------------
    // 设备枚举
    // ------------------------------------------------------------------

    private fun loadDevices() {
        devices.clear()
        val seen = HashSet<String>()

        // 1) 已配对设备（用户需要能勾选「还没连上」的那副耳机）
        val bonded = if (hasBtPermission()) {
            runCatching { getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices }
                .getOrNull().orEmpty()
        } else {
            emptySet()
        }
        for (d in bonded) {
            val addr = runCatching { d.address }.getOrNull()?.trim().orEmpty()
            val name = runCatching { d.name }.getOrNull()?.trim().orEmpty().ifEmpty { "未知设备" }
            if (addr.isNotEmpty()) seen.add(addr.uppercase())
            devices.add(Dev(name, addr, false))
        }

        // 2) 当前音频输出里的蓝牙设备（可能未配对 / 名字更准），并标记「已连接」
        val am = getSystemService(AudioManager::class.java)
        val outs = runCatching { am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull().orEmpty()
        for (o in outs) {
            if (!isBtAudio(o.type)) continue
            val addr = runCatching { o.address }.getOrNull()?.trim().orEmpty()
            val name = runCatching { o.productName?.toString() }.getOrNull()?.trim().orEmpty()
                .ifEmpty { "蓝牙设备" }
            val key = addr.uppercase()
            val existing = devices.indexOfFirst {
                (addr.isNotEmpty() && it.addr.equals(addr, true)) || (addr.isEmpty() && it.name == name)
            }
            if (existing >= 0) {
                devices[existing] = Dev(devices[existing].name, devices[existing].addr, true)
            } else if (key.isEmpty() || seen.add(key)) {
                devices.add(Dev(name, addr, true))
            }
        }

        devices.sortWith(compareByDescending<Dev> { it.connected }.thenBy { it.name.lowercase() })
    }

    private fun isBtAudio(type: Int): Boolean {
        if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            type == AudioDeviceInfo.TYPE_HEARING_AID
        ) {
            return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                type == AudioDeviceInfo.TYPE_BLE_BROADCAST
        }
        return false
    }

    // ------------------------------------------------------------------
    // 渲染
    // ------------------------------------------------------------------

    private fun render() {
        content.removeAllViews()
        content.addView(UiKit.header(this, "播报设备") { finish() })

        content.addView(UiKit.note(
            this,
            "手机同时连着智能手表时，手表常被系统当成「蓝牙音频设备」，于是耳机断开后仍会播报并外放。\n" +
                "本版已自动排除手表 / 手环（按名称 + 只支持通话的声道判定），即使不开下面的开关也不会再被手表触发。\n" +
                "打开开关并只勾选你的耳机，可进一步确保只认这一副。",
        ))

        // 已经连着的「非耳机」设备：直接点名，让用户知道它为什么不算耳机
        val suspicious = devices.filter { it.connected && !looksLikeHeadset(it.name) }
        if (suspicious.isNotEmpty() && !AppSettings.btDeviceFilterEnabled(this)) {
            val warnCard = UiKit.card(this)
            warnCard.addView(UiKit.statusPill(
                this, 0xFF34C759.toInt(),
                "已检测到「${suspicious.joinToString("、") { it.name }}」，已自动排除（它不是耳机）",
            ))
            content.addView(warnCard)
        }

        // ---- 开关 ----
        content.addView(UiKit.sectionTitle(this, "开关"))
        val switchCard = UiKit.card(this)
        switchCard.addView(UiKit.switchRow(
            this,
            "只在指定设备上播报",
            "开启后，仅下面勾选的蓝牙设备连接时才朗读通知。" +
                "需同时打开「通知播报 → 播报条件 → 仅耳机连接时播报」",
            AppSettings.btDeviceFilterEnabled(this),
        ) { on ->
            AppSettings.setBtDeviceFilterEnabled(this, on)
            HeadsetState.invalidate()
            render()
        })
        content.addView(switchCard)

        // ---- 当前状态 ----
        content.addView(UiKit.sectionTitle(this, "当前状态"))
        HeadsetState.invalidate()
        val connectedNow = HeadsetState.isConnected(this)
        val stateCard = UiKit.card(this)
        stateCard.addView(UiKit.statusPill(
            this,
            if (connectedNow) 0xFF34C759.toInt() else 0xFF8E8E93.toInt(),
            if (connectedNow) "现在可以播报" else "现在不会播报通知",
        ))
        stateCard.addView(UiKit.divider(this))
        stateCard.addView(UiKit.valueRow(this, "重新检测", "点我刷新") {
            HeadsetState.invalidate()
            render()
        })
        content.addView(stateCard)
        content.addView(UiKit.note(this, "判定依据：${HeadsetState.lastReason}"))

        // ---- 快捷按钮 ----
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(UiKit.dp(this@SpeakerDeviceActivity, 16), UiKit.dp(this@SpeakerDeviceActivity, 10),
                UiKit.dp(this@SpeakerDeviceActivity, 16), UiKit.dp(this@SpeakerDeviceActivity, 4))
        }
        btnRow.addView(smallButton("只选耳机类") { pickHeadsetLike() },
            LinearLayout.LayoutParams(0, UiKit.dp(this, 44), 1f).apply {
                marginEnd = UiKit.dp(this@SpeakerDeviceActivity, 6)
            })
        btnRow.addView(smallButton("全不选") {
            selected.clear()
            persist()
            render()
        }, LinearLayout.LayoutParams(0, UiKit.dp(this, 44), 1f).apply {
            marginStart = UiKit.dp(this@SpeakerDeviceActivity, 6)
        })
        content.addView(btnRow)

        // ---- 设备列表 ----
        content.addView(UiKit.sectionTitle(this, "蓝牙设备（${devices.size}）"))
        val listCard = UiKit.card(this)
        if (devices.isEmpty()) {
            listCard.addView(UiKit.note(
                this,
                if (hasBtPermission()) "没有已配对的蓝牙设备。先到系统设置里配对你的耳机。"
                else "没有「附近的设备」权限，看不到设备列表。请到系统设置里授予本 App 蓝牙权限。",
            ))
        } else {
            devices.forEachIndexed { i, d ->
                if (i > 0) listCard.addView(UiKit.divider(this))
                listCard.addView(deviceRow(d))
            }
        }
        content.addView(listCard)

        // ---- 汇总提示 ----
        val hint = when {
            !AppSettings.btDeviceFilterEnabled(this) ->
                "开关未开启：手表 / 手环已自动排除，其它蓝牙设备（含你的耳机）连上就会播报。"
            selected.isEmpty() ->
                "已开启但未勾选设备：目前只自动排除手表 / 手环。勾选耳机后才会严格只认这几台。"
            else ->
                "已勾选 ${selected.size} 个设备：只有它们连接时才播报，其余设备（手表等）不再触发。"
        }
        content.addView(UiKit.note(this, hint))

        content.addView(UiKit.note(
            this,
            "建议：勾选「HUAWEI FreeClip」这类耳机，不要勾选手表 / 手环 / 车机。\n" +
                "「只选耳机类」会按名称里的 buds / headphone / 耳机 等关键词自动勾选，之后可手动微调。",
        ))
    }

    /** 一行设备：勾选标记 + 名称（+已连接）+ 地址。 */
    private fun deviceRow(d: Dev): View {
        val on = isSelected(d)
        val ctx = this
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(UiKit.dp(ctx, 16), UiKit.dp(ctx, 12), UiKit.dp(ctx, 16), UiKit.dp(ctx, 12))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (on) selected.removeAll(entryCandidates(d)) else selected.addAll(entryCandidates(d))
                persist()
                render()
            }
        }
        row.addView(TextView(ctx).apply {
            text = if (on) "☑" else "☐"
            textSize = 18f
            setTextColor(if (on) 0xFF0A84FF.toInt() else 0xFF8E8E93.toInt())
            setPadding(0, 0, UiKit.dp(ctx, 12), 0)
        })
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val titleRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        titleRow.addView(TextView(ctx).apply {
            text = d.name
            textSize = 15f
            setTextColor(0xFF1C1C1E.toInt())
        })
        if (d.connected) {
            titleRow.addView(TextView(ctx).apply {
                text = "已连接"
                textSize = 11f
                setTextColor(0xFF34C759.toInt())
                setPadding(UiKit.dp(ctx, 8), 0, 0, 0)
            })
        }
        col.addView(titleRow)
        col.addView(TextView(ctx).apply {
            text = d.addr.ifEmpty { "（系统未提供地址，按名称匹配）" }
            textSize = 11.5f
            setTextColor(0xFF8E8E93.toInt())
            setPadding(0, UiKit.dp(ctx, 3), 0, 0)
        })
        row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    // ------------------------------------------------------------------
    // 选择逻辑
    // ------------------------------------------------------------------

    /** 一个设备对应的白名单条目：地址优先，无地址时退化为纯名称条目。 */
    private fun entryCandidates(d: Dev): List<String> =
        if (d.addr.isNotEmpty()) listOf("${d.addr.uppercase()}|${d.name}") else listOf("|${d.name}")

    private fun isSelected(d: Dev): Boolean {
        if (d.addr.isNotEmpty()) {
            val prefix = "${d.addr.uppercase()}|"
            return selected.any { it.startsWith(prefix) }
        }
        return selected.any { it.equals("|${d.name}", ignoreCase = true) }
    }

    private fun pickHeadsetLike() {
        selected.clear()
        devices.filter { looksLikeHeadset(it.name) }.forEach { selected.addAll(entryCandidates(it)) }
        if (selected.isEmpty()) {
            Toast.makeText(this, "没识别到耳机类设备，请手动勾选", Toast.LENGTH_SHORT).show()
        }
        persist()
        render()
    }

    private fun looksLikeHeadset(name: String): Boolean {
        val n = name.lowercase()
        return listOf(
            "freeclip", "buds", "earbud", "headphone", "headset",
            "airpod", "耳机", "耳機", "耳麦",
        ).any { n.contains(it) }
    }

    private fun persist() {
        AppSettings.setAllowedBtEntries(this, selected.toSet())
        HeadsetState.invalidate()
    }

    // ------------------------------------------------------------------

    private fun smallButton(label: String, click: () -> Unit): View =
        TextView(this).apply {
            text = label
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(0xFF0A84FF.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiKit.dp(this@SpeakerDeviceActivity, 10).toFloat()
                setColor(0xFFF2F2F7.toInt())
            }
            setOnClickListener { click() }
        }

    private fun hasBtPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    companion object {
        /** 是否已经做过「预勾选耳机类设备」的一次性初始化。 */
        private const val KEY_SEEDED = "bt_allowed_seeded"
    }
}
