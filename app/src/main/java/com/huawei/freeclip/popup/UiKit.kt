package com.huawei.freeclip.popup

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

/** 设置页共用的行组件（仿原项目设置列表样式）。 */
internal object UiKit {

    private val MATCH = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT,
    )

    fun dp(ctx: Context, v: Int): Int =
        (v * ctx.resources.displayMetrics.density).toInt()

    /** 顶部留白：状态栏高度 + 额外空白（给挖孔摄像头让位）。 */
    fun topInset(ctx: Context): Int {
        val res = ctx.resources
        val id = res.getIdentifier("status_bar_height", "dimen", "android")
        val sb = if (id > 0) res.getDimensionPixelSize(id) else dp(ctx, 28)
        return sb + dp(ctx, 26)
    }

    /** 底部留白：导航手势条高度，避免内容被遮挡。 */
    fun bottomInset(ctx: Context): Int {
        val res = ctx.resources
        val id = res.getIdentifier("navigation_bar_height", "dimen", "android")
        val nav = if (id > 0) res.getDimensionPixelSize(id) else dp(ctx, 12)
        return nav + dp(ctx, 8)
    }

    /**
     * 给页面根布局套上显示区域避让：
     * Android 15 强制全面屏（内容绘制到状态栏下方 = 摄像头区域），
     * 顶部留白给摄像头，底部留白给手势导航条。
     */
    fun fitDisplay(view: android.view.ViewGroup) {
        val ctx = view.context
        view.setPadding(0, topInset(ctx), 0, bottomInset(ctx))
        view.clipToPadding = false
    }

    /**
     * 窗口层强制不透明白底（最终保险）。
     *
     * 无论 Activity 用的是哪个主题——哪怕误用了 `windowIsTranslucent=true` 的
     * 弹窗主题——只要窗口背景是不透明的白色 ColorDrawable，就不会有任何一个
     * 像素透出下层界面（桌面）。「页面下半部分是透明的」这类问题由此根除。
     */
    fun applyOpaqueWindow(activity: Activity) {
        val w = activity.window
        runCatching { w.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0xFFFFFFFF.toInt())) }
        runCatching { w.statusBarColor = 0xFFFFFFFF.toInt() }
        runCatching { w.navigationBarColor = 0xFFFFFFFF.toInt() }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            runCatching {
                var flags = w.decorView.systemUiVisibility or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    flags = flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                }
                w.decorView.systemUiVisibility = flags
            }
        }
    }

    /**
     * 不透明整页容器：白色底 + 内容在不足一屏时被拉伸铺满。
     *
     * 专门解决「页面下方露出一段透明 / 能看见桌面」的问题：
     * 半透明窗口下若只给内容布局上背景色，ScrollView 自身没有背景、内容又不足
     * 一屏时，空白区域会直接透出下层界面。这里给 ScrollView 本体也上白底，
     * 并用 fillViewport 把内容撑到整屏。
     */
    fun opaquePage(ctx: Context, content: android.view.ViewGroup): android.widget.ScrollView {
        content.setBackgroundColor(0xFFFFFFFF.toInt())
        return android.widget.ScrollView(ctx).apply {
            setBackgroundColor(0xFFFFFFFF.toInt())
            isFillViewport = true
            addView(
                content,
                android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
    }

    /** 状态徽标行：彩色圆点 + 文案（用于展示当前播报状态）。 */
    fun statusPill(ctx: Context, dotColor: Int, text: String): View =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 16), dp(ctx, 12), dp(ctx, 16), dp(ctx, 12))
            addView(View(ctx).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(dotColor)
                }
                layoutParams = LinearLayout.LayoutParams(dp(ctx, 9), dp(ctx, 9)).apply {
                    marginEnd = dp(ctx, 10)
                }
            })
            addView(TextView(ctx).apply {
                this.text = text
                textSize = 14f
                setTextColor(0xFF3A3A3C.toInt())
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }

    /** 页面头部：返回箭头 + 标题。 */
    fun header(activity: Activity, title: String, onBack: () -> Unit): View {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(activity, 8), dp(activity, 14), dp(activity, 16), dp(activity, 14))
        }
        val back = TextView(activity).apply {
            text = "‹"
            textSize = 30f
            setTextColor(0xFF0A84FF.toInt())
            setPadding(dp(activity, 8), 0, dp(activity, 12), 0)
            setOnClickListener { onBack() }
        }
        val tv = TextView(activity).apply {
            text = title
            textSize = 24f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(0xFF1C1C1E.toInt())
        }
        row.addView(back)
        row.addView(tv)
        return row
    }

    /** 大标题（无返回）。 */
    fun pageTitle(ctx: Context, title: String): View = TextView(ctx).apply {
        text = title
        textSize = 26f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(0xFF1C1C1E.toInt())
        setPadding(dp(ctx, 20), dp(ctx, 20), dp(ctx, 16), dp(ctx, 10))
    }

    /** 分组标题。 */
    fun sectionTitle(ctx: Context, text: String): View = TextView(ctx).apply {
        this.text = text
        textSize = 13f
        setTextColor(0xFF8E8E93.toInt())
        setPadding(dp(ctx, 20), dp(ctx, 18), dp(ctx, 16), dp(ctx, 6))
    }

    /** 说明文字。 */
    fun note(ctx: Context, text: String): View = TextView(ctx).apply {
        this.text = text
        textSize = 12.5f
        setTextColor(0xFF8E8E93.toInt())
        setPadding(dp(ctx, 20), dp(ctx, 8), dp(ctx, 20), dp(ctx, 8))
    }

    /**
     * 分类行（图标 + 标题 + 副标题 + 箭头），对应原项目截图的一级设置项。
     */
    fun categoryRow(
        ctx: Context,
        emoji: String,
        iconColor: Int,
        title: String,
        subtitle: String,
        rightText: String? = null,
        onClick: () -> Unit,
    ): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 16), dp(ctx, 12), dp(ctx, 12), dp(ctx, 12))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        row.addView(iconView(ctx, emoji, iconColor))
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 12), 0, dp(ctx, 8), 0)
        }
        col.addView(TextView(ctx).apply {
            text = title
            textSize = 16.5f
            setTextColor(0xFF1C1C1E.toInt())
        })
        col.addView(TextView(ctx).apply {
            text = subtitle
            textSize = 13f
            setTextColor(0xFF8E8E93.toInt())
            setPadding(0, dp(ctx, 2), 0, 0)
        })
        row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        if (rightText != null) {
            row.addView(TextView(ctx).apply {
                text = rightText
                textSize = 14f
                setTextColor(0xFF8E8E93.toInt())
            })
        }
        row.addView(TextView(ctx).apply {
            text = "›"
            textSize = 22f
            setTextColor(0xFFC7C7CC.toInt())
            setPadding(dp(ctx, 4), 0, dp(ctx, 4), 0)
        })
        return row
    }

    /** 大板块卡片（主页两大入口：耳机弹窗 / 通知播报）。 */
    fun featureCard(
        ctx: Context,
        emoji: String,
        iconColor: Int,
        title: String,
        subtitle: String,
        rightText: String,
        onClick: () -> Unit,
    ): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 18), dp(ctx, 18), dp(ctx, 14), dp(ctx, 18))
            isClickable = true
            isFocusable = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(ctx, 14).toFloat()
                setColor(0xFFF2F2F7.toInt())
            }
            setOnClickListener { onClick() }
        }
        row.addView(TextView(ctx).apply {
            text = emoji
            textSize = 26f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(ctx, 12).toFloat()
                setColor(iconColor)
            }
            val s = dp(ctx, 50)
            layoutParams = LinearLayout.LayoutParams(s, s)
        })
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 14), 0, dp(ctx, 8), 0)
        }
        col.addView(TextView(ctx).apply {
            text = title
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(0xFF1C1C1E.toInt())
        })
        col.addView(TextView(ctx).apply {
            text = subtitle
            textSize = 13f
            setTextColor(0xFF8E8E93.toInt())
            setPadding(0, dp(ctx, 3), 0, 0)
        })
        row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(TextView(ctx).apply {
            text = rightText
            textSize = 13f
            setTextColor(0xFF0A84FF.toInt())
        })
        row.addView(TextView(ctx).apply {
            text = "›"
            textSize = 24f
            setTextColor(0xFFC7C7CC.toInt())
            setPadding(dp(ctx, 6), 0, dp(ctx, 4), 0)
        })
        val wrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dp(ctx, 16)
                marginEnd = dp(ctx, 16)
                topMargin = dp(ctx, 10)
            }
            addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ))
        }
        return wrap
    }

    private fun iconView(ctx: Context, emoji: String, color: Int): View =
        TextView(ctx).apply {
            text = emoji
            textSize = 18f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(ctx, 10).toFloat()
                setColor(color)
            }
            val s = dp(ctx, 38)
            layoutParams = LinearLayout.LayoutParams(s, s)
        }

    /** 带开关的行。 */
    fun switchRow(
        ctx: Context,
        title: String,
        subtitle: String,
        checked: Boolean,
        onToggle: (Boolean) -> Unit,
    ): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 20), dp(ctx, 12), dp(ctx, 16), dp(ctx, 12))
        }
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(ctx).apply {
            text = title
            textSize = 16f
            setTextColor(0xFF1C1C1E.toInt())
        })
        if (subtitle.isNotEmpty()) {
            col.addView(TextView(ctx).apply {
                text = subtitle
                textSize = 12.5f
                setTextColor(0xFF8E8E93.toInt())
                setPadding(0, dp(ctx, 2), 0, 0)
            })
        }
        row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(Switch(ctx).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, b -> onToggle(b) }
        })
        return row
    }

    /** 可点击的「标题 —— 值」行（打开选择对话框等）。 */
    fun valueRow(ctx: Context, title: String, value: String, onClick: () -> Unit): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 20), dp(ctx, 14), dp(ctx, 16), dp(ctx, 14))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        row.addView(TextView(ctx).apply {
            text = title
            textSize = 16f
            setTextColor(0xFF1C1C1E.toInt())
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(TextView(ctx).apply {
            text = value
            textSize = 15f
            setTextColor(0xFF8E8E93.toInt())
        })
        row.addView(TextView(ctx).apply {
            text = "›"
            textSize = 20f
            setTextColor(0xFFC7C7CC.toInt())
            setPadding(dp(ctx, 6), 0, dp(ctx, 2), 0)
        })
        return row
    }

    /** 分隔线。 */
    fun divider(ctx: Context): View = View(ctx).apply {
        setBackgroundColor(0xFFE5E5EA.toInt())
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            Math.max(1, (ctx.resources.displayMetrics.density * 0.5).toInt()),
        )
        val lp = LinearLayout.LayoutParams(layoutParams as LinearLayout.LayoutParams)
        lp.marginStart = dp(ctx, 16)
        layoutParams = lp
    }

    /** 卡片容器（浅色圆角背景）。 */
    fun card(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(0xFFF2F2F7.toInt())
        setPadding(dp(ctx, 0), dp(ctx, 4), dp(ctx, 0), dp(ctx, 4))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            marginStart = dp(ctx, 12)
            marginEnd = dp(ctx, 12)
            topMargin = dp(ctx, 8)
        }
    }
}
