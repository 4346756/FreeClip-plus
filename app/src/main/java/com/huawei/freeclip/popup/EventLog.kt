package com.huawei.freeclip.popup

import android.content.Context
import android.content.SharedPreferences

/** 纯 App 事件日志：接收器写、自检页读，不依赖 Xposed。 */
internal object EventLog {
    private const val PREF = "freeclip_events"
    private const val KEY = "lines"

    private fun sp(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun add(ctx: Context, msg: String) {
        try {
            val s = sp(ctx)
            val old = s.getString(KEY, "").orEmpty()
            val ts = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
                .format(java.util.Date())
            val line = "$ts $msg\n"
            s.edit().putString(KEY, (old + line).takeLast(12000)).apply()
        } catch (_: Throwable) {}
    }

    fun readAll(ctx: Context): String =
        try { sp(ctx).getString(KEY, "").orEmpty() } catch (_: Throwable) { "" }

    fun clear(ctx: Context) {
        try { sp(ctx).edit().putString(KEY, "").apply() } catch (_: Throwable) {}
    }
}
