package com.huawei.freeclip.popup

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * 隐藏 / 恢复桌面图标。
 *
 * 原理：把 `MAIN` / `LAUNCHER` 入口放在 `<activity-alias>`（LauncherAlias）上，
 * 再用 [PackageManager.setComponentEnabledSetting] 启用 / 禁用这个别名：
 *
 * - 禁用后：桌面、应用抽屉、应用列表里都不再出现本应用的入口；
 * - **应用本体与后台能力完全不受影响**（蓝牙广播、通知监听、前台服务照旧）；
 * - 隐藏**不产生**任何悬浮窗、常驻通知、常驻服务，也不需要额外权限。
 *
 * 隐藏后怎么回来（三条路，都是系统 / LSPosed 原生入口）：
 * 1. LSPosed 管理器 → 本模块页面 → 右下角 ▶（由 SettingsAlias 的
 *    `de.robv.android.xposed.category.MODULE_SETTINGS` 过滤器提供，
 *    与 LauncherAlias 完全独立，隐藏图标不影响它）；
 * 2. 系统 设置 → 应用 → FreeClip 连接弹窗 → 打开（由 InfoAlias 的 CATEGORY_INFO 提供）；
 * 3. 重新安装 APK。
 *
 * 注意：无 root / 无设备管理员权限时，系统「设置 → 应用」的完整应用列表里
 * 仍能按包名找到本应用，这一点无法绕过；本功能隐藏的是**桌面入口**。
 */
internal object IconHider {

    private const val ALIAS = "com.huawei.freeclip.popup.LauncherAlias"
    private const val KEY_HIDDEN = "icon_hidden"

    private fun alias(ctx: Context) = ComponentName(ctx.packageName, ALIAS)

    /** 当前桌面图标是否已隐藏。 */
    fun isHidden(ctx: Context): Boolean {
        val state = runCatching {
            ctx.packageManager.getComponentEnabledSetting(alias(ctx))
        }.getOrNull()
        return when (state) {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> false
            else -> AppSettings.getBoolean(ctx, KEY_HIDDEN, false)
        }
    }

    /** 隐藏（true）/ 恢复（false）桌面图标。返回是否写入成功。 */
    fun setHidden(ctx: Context, hidden: Boolean): Boolean {
        val state = if (hidden) {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        val ok = runCatching {
            // DONT_KILL_APP：改组件状态不杀进程，当前页面不会闪退
            ctx.packageManager.setComponentEnabledSetting(
                alias(ctx), state, PackageManager.DONT_KILL_APP,
            )
            true
        }.getOrDefault(false)
        if (!ok) {
            XposedLog.i("IconHider: setComponentEnabledSetting failed (hidden=$hidden)")
            return false
        }
        AppSettings.setBoolean(ctx, KEY_HIDDEN, hidden)
        XposedLog.i("IconHider: hidden=$hidden")
        return true
    }
}
