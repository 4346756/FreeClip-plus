package com.huawei.freeclip.popup

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * 自定义清洗规则（二级页面）。
 *
 * 规则成对填写「原文 → 清洗后」，在系统内置清洗之后执行：
 * 原文 `[2条]`、清洗后留空 → 「嘉[2条]嘉:1」变成「嘉:1」。
 *
 * 支持正则（可选），正则里的 `$1` 可以引用捕获组。
 */
class CleanRulesActivity : Activity() {

    private lateinit var content: LinearLayout
    private val rules = mutableListOf<CleanRules.Rule>()

    /** 测试框内容，重建视图时保留，避免输入被清掉。 */
    private var testText: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        UiKit.fitDisplay(content)
        UiKit.applyOpaqueWindow(this)
        setContentView(UiKit.opaquePage(this, content))
    }

    override fun onResume() {
        super.onResume()
        rules.clear()
        rules.addAll(CleanRules.load(this))
        render()
    }

    private fun render() {
        content.removeAllViews()
        content.addView(UiKit.header(this, "自定义清洗规则") { finish() })

        content.addView(UiKit.note(
            this,
            "在系统内置清洗之后执行（已自动去掉网址、[链接]、表情、[2条] 标记）。\n" +
                "规则成对填写：原文 → 清洗后。清洗后留空表示把这段文字直接删掉。\n" +
                "例：原文填 [2条]，清洗后留空 →「嘉[2条]嘉:1」播出「嘉：1」。",
        ))

        // ============ 规则列表 ============
        content.addView(UiKit.sectionTitle(this, "规则（按顺序依次套用）"))
        if (rules.isEmpty()) {
            content.addView(UiKit.note(this, "还没有自定义规则，点下面的「新增规则」添加。"))
        } else {
            val card = UiKit.card(this)
            rules.forEachIndexed { index, rule ->
                if (index > 0) card.addView(UiKit.divider(this))
                card.addView(ruleRow(index, rule))
            }
            content.addView(card)
        }

        val addCard = UiKit.card(this)
        addCard.addView(addRow())
        content.addView(addCard)

        // ============ 即时测试 ============
        content.addView(UiKit.sectionTitle(this, "试一下"))
        val testCard = UiKit.card(this)
        testCard.addView(TextView(this).apply {
            text = "输入一段通知正文，实时看清洗结果"
            textSize = 12.5f
            setTextColor(0xFF8E8E93.toInt())
            setPadding(
                UiKit.dp(this@CleanRulesActivity, 20),
                UiKit.dp(this@CleanRulesActivity, 10),
                UiKit.dp(this@CleanRulesActivity, 20),
                0,
            )
        })
        val input = EditText(this).apply {
            hint = "例如：[2条]嘉:1"
            textSize = 15f
            setText(testText)
            setPadding(
                UiKit.dp(this@CleanRulesActivity, 20),
                UiKit.dp(this@CleanRulesActivity, 6),
                UiKit.dp(this@CleanRulesActivity, 20),
                UiKit.dp(this@CleanRulesActivity, 6),
            )
        }
        testCard.addView(input)
        val output = TextView(this).apply {
            textSize = 14f
            setTextColor(0xFF0A84FF.toInt())
            setPadding(
                UiKit.dp(this@CleanRulesActivity, 20),
                UiKit.dp(this@CleanRulesActivity, 4),
                UiKit.dp(this@CleanRulesActivity, 20),
                UiKit.dp(this@CleanRulesActivity, 12),
            )
        }
        testCard.addView(output)
        content.addView(testCard)

        fun refreshTest() {
            val raw = input.text.toString()
            testText = raw
            if (raw.isEmpty()) {
                output.text = "→ 结果会显示在这里"
                output.setTextColor(0xFF8E8E93.toInt())
            } else {
                output.text = "→ " + CleanRules.apply(this, TextFormatter.cleanText(raw))
                output.setTextColor(0xFF0A84FF.toInt())
            }
        }
        refreshTest()
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = refreshTest()
        })

        content.addView(UiKit.note(
            this,
            "提示：规则对所有播报生效，包括「播报内容」页里的示例。改动后回上一页点「试听」即可听到效果。",
        ))
    }

    private fun ruleRow(index: Int, rule: CleanRules.Rule): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(
                UiKit.dp(this@CleanRulesActivity, 20),
                UiKit.dp(this@CleanRulesActivity, 12),
                UiKit.dp(this@CleanRulesActivity, 12),
                UiKit.dp(this@CleanRulesActivity, 12),
            )
            setOnClickListener { editDialog(index) }
        }

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = "原：" + rule.from
            textSize = 14f
            setTextColor(0xFF1C1C1E.toInt())
        })
        col.addView(TextView(this).apply {
            text = "清洗后：" + if (rule.to.isEmpty()) "（删除）" else rule.to
            textSize = 13f
            setTextColor(0xFF8E8E93.toInt())
            setPadding(0, UiKit.dp(this@CleanRulesActivity, 3), 0, 0)
        })
        if (rule.regex) {
            col.addView(TextView(this).apply {
                text = "正则匹配"
                textSize = 11f
                setTextColor(0xFF0A84FF.toInt())
                setPadding(0, UiKit.dp(this@CleanRulesActivity, 3), 0, 0)
            })
        }
        row.addView(col, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
        ))

        row.addView(TextView(this).apply {
            text = "删除"
            textSize = 13f
            setTextColor(0xFFFF3B30.toInt())
            setPadding(
                UiKit.dp(this@CleanRulesActivity, 12),
                UiKit.dp(this@CleanRulesActivity, 6),
                UiKit.dp(this@CleanRulesActivity, 8),
                UiKit.dp(this@CleanRulesActivity, 6),
            )
            setOnClickListener { confirmDelete(index) }
        })
        return row
    }

    private fun addRow(): View = TextView(this).apply {
        text = "＋ 新增规则"
        textSize = 15f
        gravity = Gravity.CENTER
        setTextColor(0xFF0A84FF.toInt())
        setPadding(0, UiKit.dp(this@CleanRulesActivity, 14), 0, UiKit.dp(this@CleanRulesActivity, 14))
        setOnClickListener { editDialog(null) }
    }

    private fun editDialog(index: Int?) {
        val cur = index?.let { rules.getOrNull(it) } ?: CleanRules.Rule()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                UiKit.dp(this@CleanRulesActivity, 20),
                UiKit.dp(this@CleanRulesActivity, 8),
                UiKit.dp(this@CleanRulesActivity, 20),
                0,
            )
        }

        box.addView(TextView(this).apply {
            text = "原文（通知里出现的文字）"
            textSize = 12f
            setTextColor(0xFF8E8E93.toInt())
        })
        val fromEt = EditText(this).apply {
            hint = "例如：[2条]"
            textSize = 15f
            setText(cur.from)
        }
        box.addView(fromEt)

        box.addView(TextView(this).apply {
            text = "清洗后（留空 = 删除这段文字）"
            textSize = 12f
            setTextColor(0xFF8E8E93.toInt())
            setPadding(0, UiKit.dp(this@CleanRulesActivity, 12), 0, 0)
        })
        val toEt = EditText(this).apply {
            hint = "例如：留空，或写成 嘉：1"
            textSize = 15f
            setText(cur.to)
        }
        box.addView(toEt)

        val regexCb = CheckBox(this).apply {
            text = "按正则表达式匹配（可用 \$1 引用分组）"
            textSize = 13f
            isChecked = cur.regex
            setPadding(0, UiKit.dp(this@CleanRulesActivity, 10), 0, 0)
        }
        box.addView(regexCb)

        AlertDialog.Builder(this)
            .setTitle(if (index == null) "新增清洗规则" else "编辑清洗规则")
            .setView(box)
            .setPositiveButton("保存") { _, _ ->
                val from = fromEt.text.toString()
                if (from.isEmpty()) {
                    toast("原文不能为空")
                    return@setPositiveButton
                }
                if (regexCb.isChecked) {
                    val err = runCatching { Regex(from) }.exceptionOrNull()
                    if (err != null) {
                        toast("正则无效：${err.message}")
                        return@setPositiveButton
                    }
                }
                val nr = CleanRules.Rule(
                    from = from,
                    to = toEt.text.toString(),
                    regex = regexCb.isChecked,
                    enabled = true,
                )
                if (index == null) rules.add(nr) else rules[index] = nr
                CleanRules.save(this, rules)
                render()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmDelete(index: Int) {
        val rule = rules.getOrNull(index) ?: return
        AlertDialog.Builder(this)
            .setTitle("删除规则")
            .setMessage("确定删除「${rule.from}」这条规则吗？")
            .setPositiveButton("删除") { _, _ ->
                rules.removeAt(index)
                CleanRules.save(this, rules)
                render()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}
