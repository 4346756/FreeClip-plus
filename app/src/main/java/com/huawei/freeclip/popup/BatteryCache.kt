package com.huawei.freeclip.popup

import android.content.Context

/**
 * 缓存最后一次成功读取的电量。
 * 耳机入盒后蓝牙会断开，无法再实时读电量，入盒弹窗用这里的上次电量展示。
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

    fun save(context: Context, b: Battery) {
        runCatching {
            context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().apply {
                putInt(K_LEFT, b.left.battery)
                putBoolean(K_LEFT_CHG, b.left.charging)
                putInt(K_RIGHT, b.right.battery)
                putBoolean(K_RIGHT_CHG, b.right.charging)
                putInt(K_CASE, b.case.battery)
                putBoolean(K_CASE_CHG, b.case.charging)
                putLong(K_TIME, System.currentTimeMillis())
                apply()
            }
        }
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
