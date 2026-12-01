package com.huawei.freeclip.popup

import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

/**
 * 播报 App 选择（对应原项目的 AppPicker）：
 * - 模式一「全部应用」：任何 App 的通知都播报；
 * - 模式二「只播报勾选的应用」：仅勾选的应用被朗读，一个都不勾 = 全部不播。
 *
 * 列表显示应用图标 + 名称 + 包名，便于识别；勾选 / 切换模式即时保存。
 */
class WhitelistActivity : Activity() {

    private class AppItem(val label: String, val pkg: String, val icon: Drawable?)

    private val allApps = mutableListOf<AppItem>()
    private val selected = mutableSetOf<String>()
    private var mode: String = AppSettings.WL_ALL
    private lateinit var adapter: AppAdapter
    private val shown = mutableListOf<AppItem>()
    private lateinit var countView: TextView
    private lateinit var modeAllBtn: TextView
    private lateinit var modeSelBtn: TextView
    private lateinit var search: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        mode = AppSettings.whitelistMode(this)
        selected.addAll(AppSettings.getAllowedPackages(this))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        UiKit.fitDisplay(root)
        UiKit.applyOpaqueWindow(this)
        root.addView(UiKit.header(this, "播报 App 选择") { finish() })

        // ---- 模式选择：全部应用 / 只播报勾选的应用 ----
        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(UiKit.dp(this@WhitelistActivity, 16), 8,
                UiKit.dp(this@WhitelistActivity, 16), 4)
        }
        modeAllBtn = modeButton("全部应用") {
            mode = AppSettings.WL_ALL
            AppSettings.setWhitelistMode(this, mode)
            refreshModeUi()
            refreshShown(search.text.toString())
        }
        modeSelBtn = modeButton("只播报勾选的应用") {
            mode = AppSettings.WL_SELECTED
            AppSettings.setWhitelistMode(this, mode)
            refreshModeUi()
            refreshShown(search.text.toString())
        }
        modeRow.addView(modeAllBtn, LinearLayout.LayoutParams(0, UiKit.dp(this, 40), 1f))
        modeRow.addView(modeSelBtn, LinearLayout.LayoutParams(0, UiKit.dp(this, 40), 1f))
        root.addView(modeRow)

        root.addView(UiKit.note(
            this,
            "「全部应用」：任何通知都播报。\n" +
                "「只播报勾选的应用」：仅下面勾选的应用被朗读，一个都不勾 = 全部不播。\n" +
                "本应用自身始终跳过，无需勾选。",
        ))

        countView = TextView(this).apply {
            textSize = 13f
            setTextColor(0xFF8E8E93.toInt())
            setPadding(UiKit.dp(this@WhitelistActivity, 20), 4,
                UiKit.dp(this@WhitelistActivity, 20), 4)
        }
        root.addView(countView)

        // 搜索框：圆角灰底 + 放大镜，整条 46dp 高，不再是一条细下划线
        val searchBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiKit.dp(this@WhitelistActivity, 12).toFloat()
                setColor(0xFFF2F2F7.toInt())
            }
            setPadding(UiKit.dp(this@WhitelistActivity, 14), 0,
                UiKit.dp(this@WhitelistActivity, 14), 0)
        }
        searchBox.addView(ImageView(this).apply {
            setImageResource(android.R.drawable.ic_menu_search)
            setColorFilter(0xFF8E8E93.toInt())
        }, LinearLayout.LayoutParams(
            UiKit.dp(this@WhitelistActivity, 18),
            UiKit.dp(this@WhitelistActivity, 18),
        ))
        search = EditText(this).apply {
            hint = "搜索应用名称或包名"
            textSize = 15f
            setTextColor(0xFF1C1C1E.toInt())
            setHintTextColor(0xFF8E8E93.toInt())
            background = null
            isSingleLine = true
            setPadding(UiKit.dp(this@WhitelistActivity, 10), 0, 0, 0)
        }
        searchBox.addView(search, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.MATCH_PARENT, 1f,
        ))
        root.addView(searchBox, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            UiKit.dp(this, 46),
        ).apply {
            marginStart = UiKit.dp(this@WhitelistActivity, 16)
            marginEnd = UiKit.dp(this@WhitelistActivity, 16)
            topMargin = UiKit.dp(this@WhitelistActivity, 2)
            bottomMargin = UiKit.dp(this@WhitelistActivity, 2)
        })

        // 全不选 / 反选按钮：等宽、各占一半，44dp 高，不再被压扁
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(UiKit.dp(this@WhitelistActivity, 16), 8,
                UiKit.dp(this@WhitelistActivity, 16), 6)
        }
        btnRow.addView(smallButton("全不选") {
            selected.clear()
            persistSelection()
            refreshShown(search.text.toString())
        }, LinearLayout.LayoutParams(0, UiKit.dp(this, 44), 1f).apply {
            marginEnd = UiKit.dp(this@WhitelistActivity, 6)
        })
        btnRow.addView(smallButton("反选") {
            val visiblePkgs = shown.map { it.pkg }.toSet()
            val allSelected = visiblePkgs.isNotEmpty() && visiblePkgs.all { selected.contains(it) }
            shown.forEach {
                if (allSelected) selected.remove(it.pkg) else selected.add(it.pkg)
            }
            persistSelection()
            refreshShown(search.text.toString())
        }, LinearLayout.LayoutParams(0, UiKit.dp(this, 44), 1f).apply {
            marginStart = UiKit.dp(this@WhitelistActivity, 6)
        })
        root.addView(btnRow)

        adapter = AppAdapter()
        val list = ListView(this)
        list.adapter = adapter
        list.onItemClickListener = AdapterView.OnItemClickListener { _, _, position, _ ->
            val item = shown.getOrNull(position) ?: return@OnItemClickListener
            if (selected.contains(item.pkg)) selected.remove(item.pkg) else selected.add(item.pkg)
            persistSelection()
            refreshShown(search.text.toString())
        }
        root.addView(list, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f,
        ))
        setContentView(root)

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                refreshShown(s?.toString() ?: "")
            }
        })

        refreshModeUi()
        loadApps()
    }

    override fun onPause() {
        super.onPause()
        persistSelection()
    }

    private fun persistSelection() {
        AppSettings.setAllowedPackages(this, selected.toSet())
    }

    private fun modeButton(label: String, click: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, UiKit.dp(this@WhitelistActivity, 8), 0, UiKit.dp(this@WhitelistActivity, 8))
            setOnClickListener { click() }
        }

    private fun refreshModeUi() {
        val on = 0xFF0A84FF.toInt()
        val off = 0xFF8E8E93.toInt()
        fun style(btn: TextView, active: Boolean) {
            btn.setTextColor(if (active) 0xFFFFFFFF.toInt() else off)
            btn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiKit.dp(this@WhitelistActivity, 10).toFloat()
                setColor(if (active) on else 0xFFF2F2F7.toInt())
            }
            btn.setTypeface(btn.typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
        }
        style(modeAllBtn, mode == AppSettings.WL_ALL)
        style(modeSelBtn, mode == AppSettings.WL_SELECTED)
    }

    private fun smallButton(label: String, click: () -> Unit): View =
        TextView(this).apply {
            text = label
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(0xFF0A84FF.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiKit.dp(this@WhitelistActivity, 10).toFloat()
                setColor(0xFFF2F2F7.toInt())
            }
            setPadding(UiKit.dp(this@WhitelistActivity, 12), 0,
                UiKit.dp(this@WhitelistActivity, 12), 0)
            setOnClickListener { click() }
        }

    private fun loadApps() {
        Thread {
            val pm = packageManager
            val items = pm.getInstalledApplications(0)
                .filter { it.packageName != packageName }
                .map {
                    val label = runCatching { pm.getApplicationLabel(it).toString() }
                        .getOrDefault(it.packageName)
                    val icon = runCatching { pm.getApplicationIcon(it.packageName) }.getOrNull()
                    AppItem(label, it.packageName, icon)
                }
                .sortedBy { it.label.lowercase() }
            runOnUiThread {
                allApps.clear()
                allApps.addAll(items)
                refreshShown("")
            }
        }.start()
    }

    private fun refreshShown(query: String) {
        shown.clear()
        val q = query.trim().lowercase()
        shown.addAll(
            if (q.isEmpty()) allApps
            else allApps.filter {
                it.label.lowercase().contains(q) || it.pkg.lowercase().contains(q)
            },
        )
        adapter.notifyDataSetChanged()
        countView.text = when {
            mode == AppSettings.WL_ALL -> "当前：全部应用都播报（下方勾选仅在「只播报勾选」模式生效）"
            selected.isEmpty() -> "当前：只播报勾选的应用 —— 未勾选，任何通知都不会播报"
            else -> "当前：只播报勾选的 ${selected.size} 个应用"
        }
    }

    /** 应用行：勾选标记 + 应用图标 + 名称 + 包名。 */
    private inner class AppAdapter : BaseAdapter() {
        override fun getCount(): Int = shown.size
        override fun getItem(position: Int): AppItem = shown[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val item = shown[position]
            val ctx = this@WhitelistActivity
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(UiKit.dp(ctx, 16), UiKit.dp(ctx, 8), UiKit.dp(ctx, 16), UiKit.dp(ctx, 8))
            }

            // 勾选标记
            row.addView(TextView(ctx).apply {
                text = if (selected.contains(item.pkg)) "☑" else "☐"
                textSize = 18f
                setTextColor(if (selected.contains(item.pkg)) 0xFF0A84FF.toInt() else 0xFF8E8E93.toInt())
                setPadding(0, 0, UiKit.dp(ctx, 10), 0)
            })

            // 应用图标
            row.addView(ImageView(ctx).apply {
                val s = UiKit.dp(ctx, 38)
                layoutParams = LinearLayout.LayoutParams(s, s)
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageDrawable(item.icon)
            })

            // 名称 + 包名
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(UiKit.dp(ctx, 12), 0, 0, 0)
            }
            col.addView(TextView(ctx).apply {
                text = item.label
                textSize = 15f
                setTextColor(0xFF1C1C1E.toInt())
            })
            col.addView(TextView(ctx).apply {
                text = item.pkg
                textSize = 11f
                setTextColor(0xFF8E8E93.toInt())
                setPadding(0, UiKit.dp(ctx, 2), 0, 0)
            })
            row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            return row
        }
    }
}
