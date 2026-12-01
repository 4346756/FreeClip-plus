package com.huawei.freeclip.popup

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 用户自定义清洗规则：按「原文 → 清洗后」做替换，可选正则表达式。
 *
 * 应用时机：在系统内置清洗（去网址、去链接占位符、去表情、去「[2条]」标记）
 * 之后执行，属于用户自己的最后一道加工。
 *
 * 例：原文 `[2条]`、清洗后留空 → 把未读条数标记整体删掉；
 *     原文 `(\d+)秒`、清洗后 `$1 秒`、勾选正则 → 支持捕获组反向引用。
 */
internal object CleanRules {

    private const val PREF = "freeclip_clean_rules"
    private const val KEY = "rules_json"

    data class Rule(
        val from: String = "",
        val to: String = "",
        val regex: Boolean = false,
        val enabled: Boolean = true,
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun load(ctx: Context): List<Rule> {
        val raw = runCatching { prefs(ctx).getString(KEY, null) }.getOrNull()
            ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val from = o.optString("from")
                if (from.isEmpty()) return@mapNotNull null
                Rule(
                    from = from,
                    to = o.optString("to"),
                    regex = o.optBoolean("regex", false),
                    enabled = o.optBoolean("enabled", true),
                )
            }
        }.getOrDefault(emptyList())
    }

    fun save(ctx: Context, rules: List<Rule>) {
        val arr = JSONArray()
        rules.forEach { r ->
            arr.put(JSONObject().apply {
                put("from", r.from)
                put("to", r.to)
                put("regex", r.regex)
                put("enabled", r.enabled)
            })
        }
        runCatching { prefs(ctx).edit().putString(KEY, arr.toString()).apply() }
    }

    /** 依次套用所有启用的规则；正则写错时跳过该条，不影响其它规则。 */
    fun apply(ctx: Context?, text: String): String {
        if (ctx == null || text.isEmpty()) return text
        var out = text
        load(ctx).forEach { r ->
            if (!r.enabled || r.from.isEmpty()) return@forEach
            out = if (r.regex) {
                runCatching { Regex(r.from).replace(out, r.to) }.getOrDefault(out)
            } else {
                out.replace(r.from, r.to)
            }
        }
        return out
    }
}
