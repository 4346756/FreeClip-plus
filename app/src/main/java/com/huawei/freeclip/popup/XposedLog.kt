package com.huawei.freeclip.popup

import android.content.Context
import android.util.Log

/**
 * 干净日志：不引用任何 Xposed 类（Xposed API 是 compileOnly，不打进 APK）。
 * 纯 App 进程与 Hook 进程都能安全调用。
 */
internal object XposedLog {
    private const val TAG = "FreeClipPopup"
    @Volatile private var appCtx: Context? = null

    fun init(ctx: Context) {
        appCtx = try { ctx.applicationContext } catch (_: Throwable) { null }
    }

    fun i(message: String) {
        runCatching { Log.i(TAG, message) }
        appCtx?.let { EventLog.add(it, message) }
    }
}
