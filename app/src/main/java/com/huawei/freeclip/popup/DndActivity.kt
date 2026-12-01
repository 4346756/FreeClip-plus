package com.huawei.freeclip.popup

import android.app.Activity
import android.app.TimePickerDialog
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView

/** 勿扰时段：该时段内不进行任何语音播报（支持跨天区间）。 */
class DndActivity : Activity() {

    private lateinit var content: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
        render()
    }

    private fun render() {
        content.removeAllViews()
        content.addView(UiKit.header(this, "勿扰时段") { finish() })

        val enabled = AppSettings.getBoolean(this, AppSettings.KEY_DND_ENABLED, false)
        val card = UiKit.card(this)
        card.addView(UiKit.switchRow(
            this, "启用勿扰时段", "当前状态：${AppSettings.dndSummary(this)}", enabled,
        ) {
            AppSettings.setBoolean(this, AppSettings.KEY_DND_ENABLED, it)
            render()
        })
        if (enabled) {
            card.addView(UiKit.divider(this))
            card.addView(UiKit.valueRow(this, "开始时间", timeText(AppSettings.KEY_DND_START, 23 * 60)) {
                pickTime(AppSettings.KEY_DND_START, 23 * 60)
            })
            card.addView(UiKit.divider(this))
            card.addView(UiKit.valueRow(this, "结束时间", timeText(AppSettings.KEY_DND_END, 7 * 60)) {
                pickTime(AppSettings.KEY_DND_END, 7 * 60)
            })
        }
        content.addView(card)
        content.addView(UiKit.note(
            this,
            "\n勿扰时段内：连接耳机不播报电量、来了通知也不播报；" +
                "卡片弹窗不受影响，仍会正常显示。\n" +
                "支持跨天区间，例如 23:00 - 07:00。",
        ))
    }

    private fun timeText(key: String, def: Int): String {
        val m = AppSettings.getInt(this, key, def)
        return "%02d:%02d".format(m / 60, m % 60)
    }

    private fun pickTime(key: String, def: Int) {
        val m = AppSettings.getInt(this, key, def)
        TimePickerDialog(this, { _, hour, minute ->
            AppSettings.setInt(this, key, hour * 60 + minute)
            render()
        }, m / 60, m % 60, true).show()
    }
}
