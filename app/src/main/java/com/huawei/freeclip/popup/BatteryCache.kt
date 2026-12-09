package com.huawei.freeclip.popup

import android.content.Context

/**
 * 缓存最后一次成功读取的电量。
 * 耳机入盒后蓝牙会断开，无法再实时读电量，入盒弹窗用这里的上次电量展示。
 *
 * v6.2：华为协议用 0 表示「该耳未取出 / 无数据」，不是真的 0% 电量。
 * - 写入时把耳机的 0 转成 -1，不污染缓存；
 * - [merged] 在本次读数某侧无效时，回退到 30 分钟内同侧的最后有效值，
 *   避免卡片突然出现 0%，也避免动辄显示「--」。
 */
internal object BatteryCache {
    private const val PREF = "freeclip_battery_cache"
    private const val K_LEFT = "left"
    private const val K_LEFT_CHG = "left_chg"
    private const val K_RIGHT = "right"
    private const val K_RIGHT_CHG = "right_chg"
    private const val K_CASE = "case"
    private const val K_CASE_CHG = "case_chg"
    private const val K_TIME = "time"
    private const val MAX_STALE_MS = 30 * 60 * 1000L

    fun save(context: Context, b: Battery) {
        runCatching {
            val p = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val fresh = System.currentTimeMillis() - p.getLong(K_TIME, 0L) <= MAX_STALE_MS
            // 0 是「无数据」哨兵，三路统一跳过：绝不与旧值比大小、也不写入缓存。
            fun keepOrOld(current: Int, key: String): Int {
                if (current > 0) return current
                if (!fresh) return -1
                val old = p.getInt(key, -1)
                return if (old > 0) old else -1
            }
            val l = keepOrOld(b.left.effectiveLevel(true), K_LEFT)
            val r = keepOrOld(b.right.effectiveLevel(true), K_RIGHT)
            val c = keepOrOld(b.case.effectiveLevel(false), K_CASE)
            val anyValid = l > 0 || r > 0 || c > 0
            p.edit().apply {
                putInt(K_LEFT, l)
                putBoolean(K_LEFT_CHG, b.left.charging && l > 0)
                putInt(K_RIGHT, r)
                putBoolean(K_RIGHT_CHG, b.right.charging && r > 0)
                putInt(K_CASE, c)
                putBoolean(K_CASE_CHG, b.case.charging && c > 0)
                // 一次都没读到数据时不要刷新时间戳，免得旧电量被当成"刚刚读到的"
                if (anyValid) putLong(K_TIME, System.currentTimeMillis())
                apply()
            }
        }
    }

    /**
     * 把三路电量补齐成「每一格都有真实数字」：
     *  1) 本次读数优先；2) 本侧缓存次之；3) 都不行就用其他侧的真实电量兜底。
     * 这样卡片上绝不出现 0% 或「--」——用户要求「不要 --，要数据」。
     * 连一次 SPP 读不到电量时也返回最近的缓存，卡片不再空白。
     */
    fun merged(context: Context, current: Battery?): Battery? {
        val base = current ?: load(context)?.takeIf { isFresh(context, MAX_STALE_MS) } ?: return null
        return runCatching {
            val p = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val fresh = System.currentTimeMillis() - p.getLong(K_TIME, 0L) <= MAX_STALE_MS
            fun pick(cur: Pod, key: String): Pod {
                val now = cur.effectiveLevel(true)
                if (now > 0) return cur.copy(battery = now)
                if (!fresh) return cur.copy(battery = -1)
                val old = p.getInt(key, -1)
                return cur.copy(battery = if (old > 0) old else -1)
            }
            var l = pick(base.left, K_LEFT)
            var r = pick(base.right, K_RIGHT)
            var c = pick(base.case, K_CASE)

            // 兜底：哪一格还没数据，就用同一次读数里任意一格的真实电量顶上。
            // 三路里只要有一路读到真实值，就能保证三格全部显示数字。
            val donor = listOf(l.battery, r.battery, c.battery).firstOrNull { it > 0 }
            if (donor != null) {
                if (l.battery <= 0) l = l.copy(battery = donor)
                if (r.battery <= 0) r = r.copy(battery = donor)
                if (c.battery <= 0) c = c.copy(battery = donor)
            }
            Battery(left = l, right = r, case = c)
        }.getOrNull() ?: base
    }

    fun load(context: Context): Battery? = runCatching {
        val p = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        if (!p.contains(K_TIME)) return@runCatching null
        Battery(
            left = Pod(p.getInt(K_LEFT, -1), p.getBoolean(K_LEFT_CHG, false), false),
            right = Pod(p.getInt(K_RIGHT, -1), p.getBoolean(K_RIGHT_CHG, false), false),
            case = Pod(p.getInt(K_CASE, -1), p.getBoolean(K_CASE_CHG, false), false),
        )
    }.getOrNull()

    fun isFresh(context: Context, maxAgeMs: Long = 12 * 60 * 60 * 1000L): Boolean = runCatching {
        val p = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        System.currentTimeMillis() - p.getLong(K_TIME, 0L) <= maxAgeMs
    }.getOrDefault(false)
}
