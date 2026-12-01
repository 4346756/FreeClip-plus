package com.huawei.freeclip.popup

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** 底部电量卡片 UI，PopupActivity 与悬浮窗共用。 */
internal object CardViewFactory {
    fun build(
        context: Context,
        name: String,
        left: Int, leftCharging: Boolean,
        right: Int, rightCharging: Boolean,
        case: Int, caseCharging: Boolean,
        subtitle: String = "已连接",
    ): LinearLayout {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(Color.parseColor("#F5F5F7"))
                cornerRadii = FloatArray(8) { dp(context, 28).toFloat() }
            }
            elevation = dp(context, 12).toFloat()
            setPadding(dp(context, 24), dp(context, 22), dp(context, 24), dp(context, 24))
            // 图标入场会短暂放大，关闭裁剪避免 C 形桥末端被切掉
            clipChildren = false
            clipToPadding = false
        }

        // 顶部：图标 + 名称 + 已连接
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleBox.addView(TextView(context).apply {
            text = name
            textSize = 19f
            setTextColor(Color.parseColor("#1C1C1E"))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        titleBox.addView(TextView(context).apply {
            text = subtitle
            textSize = 13f
            setTextColor(Color.parseColor("#8E8E93"))
            setPadding(0, dp(context, 3), 0, 0)
        })
        header.addView(titleBox)
        card.addView(header)

        // 电量区：三个格子，每格内含对应产品图 + 电量数字 + 电量条 + 标签
        val batteryRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(context, 18) }
            clipChildren = false
            clipToPadding = false
        }
        batteryRow.addView(cell(
            context, "左耳", R.drawable.earbud_black, TAG_ICON_LEFT,
            0, left, leftCharging,
        ))
        batteryRow.addView(cell(
            context, "右耳", R.drawable.earbud_black_right, TAG_ICON_RIGHT,
            1, right, rightCharging,
        ))
        batteryRow.addView(cell(
            context, "充电盒", R.drawable.case_freeclip, TAG_ICON_CASE,
            2, case, caseCharging,
        ))
        card.addView(batteryRow)

        card.addView(TextView(context).apply {
            text = "点击空白处关闭"
            textSize = 12f
            setTextColor(Color.parseColor("#AEAEB2"))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(context, 16) }
        })
        return card
    }

    private fun cell(
        context: Context, label: String, imageRes: Int, iconTag: String,
        index: Int, level: Int, charging: Boolean,
    ): LinearLayout {
        val cell = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(Color.WHITE)
                cornerRadii = FloatArray(8) { dp(context, 18).toFloat() }
            }
            setPadding(dp(context, 6), dp(context, 14), dp(context, 6), dp(context, 14))
            clipChildren = false
            clipToPadding = false
        }

        // 产品图（黑色 FreeClip 耳机 / 黑色 FreeClip 充电盒）
        // 视图框比图片实际尺寸略大，留出放大余量，避免入场回弹时 C 形桥被裁。
        val img = ImageView(context).apply {
            setImageResource(imageRes)
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            tag = iconTag
            clipBounds = null
            layoutParams = LinearLayout.LayoutParams(dp(context, 66), dp(context, 66)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        }
        cell.addView(img)

        cell.addView(TextView(context).apply {
            text = if (level >= 0) "$level%" else "--"
            textSize = 20f
            setTextColor(Color.parseColor("#1C1C1E"))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            tag = pctTag(index)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(context, 6) }
        })

        val barBg = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 60), dp(context, 7)).apply { topMargin = dp(context, 8) }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(Color.parseColor("#E5E5EA"))
                cornerRadius = dp(context, 4).toFloat()
            }
        }
        val fillWidth = if (level >= 0) (dp(context, 60) * level / 100f).toInt().coerceAtLeast(dp(context, 4)) else 0
        val barFill = View(context).apply {
            tag = barTag(index)
            layoutParams = LinearLayout.LayoutParams(fillWidth, dp(context, 7)).apply { topMargin = dp(context, 8) }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(when {
                    level in 0..20 -> Color.parseColor("#FF453A")
                    charging -> Color.parseColor("#30D158")
                    else -> Color.parseColor("#34C759")
                })
                cornerRadius = dp(context, 4).toFloat()
            }
        }
        val barContainer = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(context, 8) }
            addView(barBg)
            addView(barFill)
        }
        cell.addView(barContainer)
        cell.addView(TextView(context).apply {
            text = if (charging && level >= 0) "$label · 充电中" else label
            textSize = 12f
            setTextColor(Color.parseColor("#8E8E93"))
            gravity = Gravity.CENTER
            tag = labelTag(index)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(context, 8) }
        })
        return cell
    }

    fun dp(context: Context, v: Int) = (v * context.resources.displayMetrics.density).toInt()

    const val TAG_ICON = "freeclip_icon"
    const val TAG_ICON_LEFT = "freeclip_icon_left"
    const val TAG_ICON_RIGHT = "freeclip_icon_right"
    const val TAG_ICON_CASE = "freeclip_icon_case"
    const val TAG_BAR_FILL = "freeclip_bar_fill"

    fun pctTag(index: Int) = "freeclip_pct_$index"
    fun barTag(index: Int) = "freeclip_bar_$index"
    fun labelTag(index: Int) = "freeclip_label_$index"
}
