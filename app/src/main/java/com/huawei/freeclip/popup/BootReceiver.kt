package com.huawei.freeclip.popup

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 开机/升级后自检：写一条事件证明 App 已被系统拉起。
 * 静态注册的 BtConnectReceiver 由系统直接唤醒，无需常驻服务。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        XposedLog.init(context)
        XposedLog.i("BOOT: ${intent.action} — FreeClipPopup 接收器已就绪")
        // 隐藏桌面图标只改了 LauncherAlias 的启用状态，系统会持久化，开机无需再处理；
        // LSPosed 模块页的 ▶ 入口由 SettingsAlias 提供，与本开关无关。
    }
}
