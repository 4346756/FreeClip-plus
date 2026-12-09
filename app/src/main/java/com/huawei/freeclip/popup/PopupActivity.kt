package com.huawei.freeclip.popup

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 原生电量弹窗：底部卡片形式显示 FreeClip 左右耳与充电盒电量。
 * 约 6 秒后自动收起，点击卡片外部立即关闭。
 * 不依赖任何 MIUI / Compose 组件。
 */
class PopupActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private val dismissRunnable = Runnable { finish() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.apply {
            addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
            addFlags(WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD)
            addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
            )
        }

        val name = intent.getStringExtra(HookEntry.EXTRA_NAME) ?: "HUAWEI FreeClip"
        // 0 是华为协议「该耳未取出」的哨兵值，不是 0% 电量，统一显示为未知。
        val left = intent.getIntExtra(HookEntry.EXTRA_LEFT, -1).let { if (it == 0) -1 else it }
        val leftCharging = intent.getBooleanExtra(HookEntry.EXTRA_LEFT_CHARGING, false)
        val right = intent.getIntExtra(HookEntry.EXTRA_RIGHT, -1).let { if (it == 0) -1 else it }
        val rightCharging = intent.getBooleanExtra(HookEntry.EXTRA_RIGHT_CHARGING, false)
        val case = intent.getIntExtra(HookEntry.EXTRA_CASE, -1)
        val caseCharging = intent.getBooleanExtra(HookEntry.EXTRA_CASE_CHARGING, false)

        val root = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
            setOnClickListener { finish() }
        }

        val card = buildCard(name, left, leftCharging, right, rightCharging, case, caseCharging)
        val cardParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM,
        ).apply {
            leftMargin = dp(16)
            rightMargin = dp(16)
            bottomMargin = dp(28)
        }
        root.addView(card, cardParams)

        setContentView(root)
        handler.postDelayed(dismissRunnable, AUTO_DISMISS_MS)
    }

    private fun buildCard(
        name: String,
        left: Int, leftCharging: Boolean,
        right: Int, rightCharging: Boolean,
        case: Int, caseCharging: Boolean,
    ): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(Color.parseColor("#F5F5F7"))
                cornerRadii = floatArrayOf(
                    dp(28).toFloat(), dp(28).toFloat(),
                    dp(28).toFloat(), dp(28).toFloat(),
                    dp(28).toFloat(), dp(28).toFloat(),
                    dp(28).toFloat(), dp(28).toFloat(),
                )
            }
            elevation = dp(12).toFloat()
            setPadding(dp(24), dp(22), dp(24), dp(24))
        }

        // 顶部：图片占位 + 名称 + 已连接
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val icon = ImageView(this).apply {
            setImageResource(R.drawable.ic_earbuds)
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(56))
        }
        val titleBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(14)
            }
        }
        val title = TextView(this).apply {
            text = name
            textSize = 19f
            setTextColor(Color.parseColor("#1C1C1E"))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        val subtitle = TextView(this).apply {
            text = "已连接"
            textSize = 13f
            setTextColor(Color.parseColor("#8E8E93"))
            setPadding(0, dp(3), 0, 0)
        }
        titleBox.addView(title)
        titleBox.addView(subtitle)
        header.addView(icon)
        header.addView(titleBox)
        card.addView(header)

        // 电量区域
        val batteryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(22) }
        }
        val cellL = buildBatteryCell("左耳", left, leftCharging)
        val cellR = buildBatteryCell("右耳", right, rightCharging)
        val cellC = buildBatteryCell("充电盒", case, caseCharging)
        batteryRow.addView(cellL)
        batteryRow.addView(cellR)
        batteryRow.addView(cellC)
        card.addView(batteryRow)

        // 提示文字
        val hint = TextView(this).apply {
            text = "点击空白处关闭"
            textSize = 12f
            setTextColor(Color.parseColor("#AEAEB2"))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(18) }
        }
        card.addView(hint)
        return card
    }

    private fun buildBatteryCell(label: String, level: Int, charging: Boolean): LinearLayout {
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setBackgroundColor(Color.parseColor("#FFFFFF"))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(Color.WHITE)
                cornerRadii = FloatArray(8) { dp(18).toFloat() }
            }
            setPadding(dp(8), dp(16), dp(8), dp(16))
        }

        val levelText = TextView(this).apply {
            text = if (level >= 0) "$level%" else "--"
            textSize = 22f
            setTextColor(Color.parseColor("#1C1C1E"))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }

        val barBg = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(7)).apply { topMargin = dp(10) }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(Color.parseColor("#E5E5EA"))
                cornerRadius = dp(4).toFloat()
            }
        }
        val fillWidth = if (level >= 0) (dp(64) * level / 100f).toInt().coerceAtLeast(dp(4)) else 0
        val barFill = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(fillWidth, dp(7)).apply { topMargin = dp(10) }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(
                    when {
                        level in 0..20 -> Color.parseColor("#FF453A")
                        charging -> Color.parseColor("#30D158")
                        else -> Color.parseColor("#34C759")
                    }
                )
                cornerRadius = dp(4).toFloat()
            }
        }
        // 用 FrameLayout 叠加，简单起见直接改成相对布局容器
        val barContainer = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
            addView(barBg)
            addView(barFill)
        }

        val labelText = TextView(this).apply {
            text = if (charging && level >= 0) "$label · 充电中" else label
            textSize = 12f
            setTextColor(Color.parseColor("#8E8E93"))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
        }

        cell.addView(levelText)
        cell.addView(barContainer)
        cell.addView(labelText)
        return cell
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        handler.removeCallbacks(dismissRunnable)
        super.onDestroy()
    }

    override fun onBackPressed() {
        finish()
    }

    companion object {
        private const val AUTO_DISMISS_MS = 6_000L
    }
}
