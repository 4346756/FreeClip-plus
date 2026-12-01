package com.huawei.freeclip.popup

import android.content.ContentResolver
import android.content.Context
import android.provider.Settings
import de.robv.android.xposed.XposedBridge
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 自检诊断 v2：
 * 关键修复——不再依赖 hook 回调成功才写日志。
 * early() 在 handleLoadPackage 第一行调用，用反射拿 system Context 直写 Settings.Global，
 * App 面板 100% 能读到，从而真正区分"模块没被加载"与"hook 没命中"。
 */
internal object Diag {
    private const val KEY = "freeclip_popup_diag_v2"
    private val PATHS = listOf(
        "/data/local/tmp/freeclip_diag_v2.log",
        "/sdcard/Download/freeclip_diag_v2.log",
    )
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private var resolver: ContentResolver? = null
    private var earlyBound = false

    /** 反射拿 ActivityThread.getSystemContext()，不依赖任何 hook 回调。 */
    private fun bindEarly() {
        if (earlyBound) return
        earlyBound = true
        resolver = runCatching {
            val at = Class.forName("android.app.ActivityThread")
            val m = at.getDeclaredMethod("getSystemContext").apply { isAccessible = true }
            val ctx = m.invoke(null) as? Context
            ctx?.contentResolver
        }.getOrNull()
    }

    /**
     * 最早期写日志：XposedBridge.log（LSPosed 日志页可见）+ 文件 + Settings.Global 三通道。
     * 只要在 handleLoadPackage 里调到它，就一定能留下证据。
     */
    fun early(msg: String) {
        val line = "${fmt.format(Date())} $msg"
        // 通道1：Xposed 官方日志，LSPosed 管理器 → 日志 可见（最权威）
        runCatching { XposedBridge.log("[FreeClipPopup] $msg") }
        // 通道2：文件，尽量放开权限
        for (p in PATHS) {
            runCatching {
                File(p).appendText(line + "\n")
                File(p).setReadable(true, false)
                File(p).setWritable(true, false)
            }
        }
        // 通道3：Settings.Global，App 无需权限即可读
        bindEarly()
        writeSetting(line)
    }

    /** hook 拿到有效 Context 后调用，确保 resolver 可用。 */
    fun bind(ctx: Context) {
        resolver = runCatching { ctx.applicationContext.contentResolver }.getOrNull()
    }

    /** 常规日志：三通道都写。 */
    fun log(msg: String) {
        val line = "${fmt.format(Date())} $msg"
        runCatching { XposedBridge.log("[FreeClipPopup] $msg") }
        writeSetting(line)
        for (p in PATHS) {
            runCatching { File(p).appendText(line + "\n") }
        }
    }

    private fun writeSetting(line: String) {
        val cr = resolver ?: return
        runCatching {
            val old = Settings.Global.getString(cr, KEY).orEmpty()
            Settings.Global.putString(cr, KEY, (old + line + "\n").takeLast(8000))
        }
    }

    /** 面板读取：Settings.Global + 文件全部列出，并标注每个通道状态。 */
    fun readAll(cr: ContentResolver?): ReadResult {
        val sb = StringBuilder()
        var settingOk = false
        var fileOk = false

        try {
            val s = if (cr != null) Settings.Global.getString(cr, KEY) else null
            if (!s.isNullOrEmpty()) {
                settingOk = true
                sb.appendLine("【Settings.Global 通道 · 有内容】")
                sb.append(s)
            }
        } catch (_: Throwable) {}

        for (path in PATHS) {
            try {
                val f = File(path)
                if (f.exists() && f.length() > 0) {
                    fileOk = true
                    sb.appendLine()
                    sb.appendLine("【文件通道 $path】")
                    sb.append(f.readText())
                }
            } catch (t: Throwable) {
                sb.appendLine("(文件 $path 读取失败: ${t.javaClass.simpleName})")
            }
        }
        return ReadResult(text = sb.toString(), settingOk = settingOk, fileOk = fileOk)
    }

    data class ReadResult(val text: String, val settingOk: Boolean, val fileOk: Boolean)

    fun clear(cr: ContentResolver?) {
        runCatching { cr?.let { Settings.Global.putString(it, KEY, "") } }
        for (p in PATHS) runCatching { File(p).writeText("") }
    }
}
