package com.huawei.freeclip.popup

import android.content.Context

/**
 * 播报文本清洗与格式化（移植自 XWWP/HeadsetNotifier 的 TextFormatter）。
 *
 * 解决几个实际体验问题：
 * 1. 验证码数字被念成"八十四万六千二百九十一" → 逐位朗读
 * 2. 正文里的网址被完整念出来 → 删除
 * 3. 表情符号造成发音怪异或停顿 → 剥离
 * 4. 长文本在词中间被硬切 → 按句子边界截断
 */
internal object TextFormatter {

    /** 匹配"验证码 846291"这类结构，把数字拆开逐位朗读。 */
    private val CODE_PATTERN = Regex(
        "(验证码|校验码|动态码|确认码|激活码|安全码|口令|code)[^0-9]{0,8}(\\d{4,8})",
        RegexOption.IGNORE_CASE,
    )

    /** 只吃 URL 合法字符，句子其余部分保留；同时覆盖裸域名与短链。 */
    private val URL_PATTERN = Regex(
        "(https?://|www\\.)[A-Za-z0-9./?=_&%#:+~,\\-]*" +
            "|(?:[A-Za-z0-9][A-Za-z0-9\\-]*\\.)+(?:" +
            "com|cn|net|org|io|me|co|top|xyz|info|cc|tv|app|link|vip|so|ly|gl|be|gov|edu" +
            ")(?:/[A-Za-z0-9./?=_&%#:+~,\\-]*)?",
        RegexOption.IGNORE_CASE,
    )

    /**
     * 链接占位符：「[链接]」「【链接】」「[网页链接]」「(链接)」整体剔除。
     * 微信 / 短信的通知正文不会给真 URL，只给这类占位符，念出来很怪。
     */
    private val LINK_PLACEHOLDER = Regex(
        "[\\[【(（]\\s*[^\\]】)）]{0,6}(?:链接|鏈接|网址|網址|网页|網頁|原文|全文)[^\\]】)）]{0,6}[\\]】)）]",
    )

    /**
     * 占位符后面紧跟的引导语，如「[链接]查看链接」里的「查看链接」。
     * 只收链接专用措辞，避免误删正文里正常的「查看详情」等词。
     */
    private val LINK_HINT = Regex(
        "查看链接|点击查看链接|点此查看链接|查看原文|阅读全文|查看全文",
    )

    private val MULTI_SPACE = Regex("[\\s\\u00A0]{2,}")

    /**
     * 未读条数标记：「[2条]」「【3条消息】」「（5 条）」。
     * 微信 / QQ 的会话通知常把它塞在正文最前面，念出来毫无意义。
     */
    private val COUNT_BADGE = Regex(
        "[\\[【(（]\\s*\\d+\\s*条(?:消息|新消息)?\\s*[\\]】)）]",
    )

    /** 中文后的半角冒号转全角，避免 TTS 读成「colon」；19:48 这类时间不受影响。 */
    private val CN_COLON = Regex("(?<=[\\u4e00-\\u9fff]):")

    /** 一句话结束的标点，用于按句截断。 */
    private const val SENTENCE_END = "。！？!?；;…"

    /** 清洗正文：去掉条数标记、链接占位符、网址和表情符号，压缩空白。 */
    fun cleanText(input: String?): String {
        if (input.isNullOrEmpty()) return ""
        var text = COUNT_BADGE.replace(input, " ")
        text = LINK_PLACEHOLDER.replace(text, " ")
        text = LINK_HINT.replace(text, " ")
        text = URL_PATTERN.replace(text, " ")
        text = stripEmoji(text)
        text = CN_COLON.replace(text, "：")
        text = MULTI_SPACE.replace(text, " ")
        return text.trim().trimStart('，', ',', '。', '.', '；', ';', '、', '：', ':')
    }

    /** 删除表情符号、变体选择符、零宽连接符（保留箭头等普通文字符号）。 */
    private fun stripEmoji(text: String): String {
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val n = Character.charCount(cp)
            if (!isEmojiLike(cp)) sb.appendCodePoint(cp)
            i += n
        }
        return sb.toString()
    }

    private fun isEmojiLike(cp: Int): Boolean {
        if (cp in 0xFE00..0xFE0F) return true     // 变体选择符（如 ❤️ 的 ️）
        if (cp == 0x200D || cp == 0x20E3) return true // 零宽连接符 / 键帽
        if (cp in 0x2600..0x27BF) return true     // 杂项符号 + Dingbats
        if (cp in 0x2B00..0x2BFF) return true     // 箭头、星形等
        if (cp in 0x1F000..0x1F0FF) return true   // 麻将、扑克
        if (cp in 0x1F100..0x1F1FF) return true   // 带圈字母、国旗
        if (cp in 0x1F200..0x1F2FF) return true   // 带圈表意文字
        if (cp in 0x1F300..0x1FAFF) return true   // 表情主体
        if (cp in 0xE0020..0xE007F) return true   // tag 字符（旗帜子序列）
        return false
    }

    /** 验证码场景：把数字串拆成单个数字，让 TTS 逐位朗读。 */
    fun expandVerificationCodes(text: String): String {
        return CODE_PATTERN.replace(text) { m ->
            val digits = m.groupValues[2]
            val spaced = digits.mapIndexed { i, c -> if (i == 0) "$c" else " $c" }.joinToString("")
            "${m.groupValues[1]} $spaced"
        }
    }

    /** 按句子边界截断，尽量避免切在词或句子中间。 */
    fun truncateAtSentence(text: String?, maxLength: Int): String {
        if (text.isNullOrEmpty()) return ""
        if (text.length <= maxLength) return text
        // 从前一半长度的位置开始往前找标点：范围够宽，避免「我们明天再讨」这种半句
        val floor = (maxLength / 2).coerceAtLeast(1)
        var cut = maxLength
        for (i in maxLength - 1 downTo floor) {
            val c = text[i]
            if (c in SENTENCE_END || c == '，' || c == ',') {
                cut = i + 1
                break
            }
        }
        var result = text.substring(0, cut).trim()
        if (result.isNotEmpty()) {
            val last = result[result.length - 1]
            if (last !in SENTENCE_END && last != '，' && last != ',') result += "…"
        }
        return result
    }

    /**
     * 组装最终播报文本：「应用名，联系人/标题，正文」逐段朗读。
     * 相邻段相同（如标题就是应用名）时自动去重。
     *
     * @param includeAppName 是否念应用名（软件名）
     * @param includeTitle   是否念标题（联系人名 / 会话名）
     * @param includeBody    是否念正文
     * @param maxBodyLength  正文最大长度
     * @param codeDigits     验证码是否逐位朗读
     */
    fun compose(
        appName: String?,
        title: String?,
        body: String?,
        includeAppName: Boolean,
        includeTitle: Boolean,
        includeBody: Boolean,
        maxBodyLength: Int,
        codeDigits: Boolean = true,
        context: Context? = null,
    ): String {
        val parts = ArrayList<String>(3)
        if (includeAppName && !appName.isNullOrBlank()) parts.add(appName.trim())

        // 记住标题落在 parts 的哪一个位置，供下面「正文重复标题」合并使用
        var titleIndex = -1
        if (includeTitle && !title.isNullOrBlank()) {
            val t = title.trim()
            if (parts.isEmpty() || parts.last() != t) parts.add(t)
            titleIndex = parts.lastIndex
        }

        if (includeBody && !body.isNullOrBlank()) {
            // 先清洗：去掉「[2条]」、链接占位符、网址、表情，中文冒号统一成全角
            var b = cleanText(body.trim())

            // 群聊通知常见「标题 + 冒号 + 正文」（如 嘉：[2条]嘉:1），
            // 标题已经念过就不再重复，合并成「嘉：1」而不是「嘉，嘉：1」。
            var mergedIntoTitle = false
            if (titleIndex >= 0 && b.isNotEmpty()) {
                val t = parts[titleIndex]
                if (b.startsWith(t + "：") || b.startsWith(t + ":")) {
                    b = b.substring(t.length + 1).trimStart()
                    mergedIntoTitle = true
                }
            }

            val cleaned = truncateAtSentence(b, maxBodyLength)
            if (cleaned.isNotEmpty()) {
                if (mergedIntoTitle) {
                    parts[titleIndex] = parts[titleIndex] + "：" + cleaned
                } else if (parts.isEmpty() || parts.last() != cleaned) {
                    parts.add(cleaned)
                }
            }
        }

        val text = parts.joinToString("，")
        val withCodes = if (codeDigits) expandVerificationCodes(text) else text
        // 自定义清洗规则最后执行，用户改动能覆盖前面任何一步的结果
        return CleanRules.apply(context, withCodes).trim()
    }
}
