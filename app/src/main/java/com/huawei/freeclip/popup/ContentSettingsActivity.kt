package com.huawei.freeclip.popup

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView

/** 播报内容：应用名 / 标题 / 正文 / 文本处理规则 / 电量语音。 */
class ContentSettingsActivity : Activity() {

    private lateinit var content: LinearLayout

    /** 示例预览文本（开关变化时就地更新，所见即所读）。 */
    private var previewView: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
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
        previewView = null
        content.addView(UiKit.header(this, "播报内容") { finish() })

        content.addView(UiKit.sectionTitle(this, "通知播报内容"))
        val card1 = UiKit.card(this)
        card1.addView(UiKit.switchRow(
            this, "读应用名", "播报前先读软件名，如「微信」",
            AppSettings.getBoolean(this, AppSettings.KEY_READ_APP_NAME, true),
        ) {
            AppSettings.setBoolean(this, AppSettings.KEY_READ_APP_NAME, it)
            updatePreview()
        })
        card1.addView(UiKit.divider(this))
        card1.addView(UiKit.switchRow(
            this, "读联系人名 / 标题", "读取通知标题或聊天对象，如「张三」",
            AppSettings.getBoolean(this, AppSettings.KEY_READ_TITLE, true),
        ) {
            AppSettings.setBoolean(this, AppSettings.KEY_READ_TITLE, it)
            updatePreview()
        })
        card1.addView(UiKit.divider(this))
        card1.addView(UiKit.switchRow(
            this, "读正文", "读取通知正文（自动去网址、表情）",
            AppSettings.getBoolean(this, AppSettings.KEY_READ_BODY, true),
        ) {
            AppSettings.setBoolean(this, AppSettings.KEY_READ_BODY, it)
            updatePreview()
        })
        content.addView(card1)

        // ============ 试听：示例随开关即时变化 ============
        content.addView(UiKit.sectionTitle(this, "试听"))
        val previewCard = UiKit.card(this)
        previewCard.addView(UiKit.valueRow(
            this, "试听当前播报规则", "播放",
        ) { VoiceAnnouncer.announceSample(this) })
        previewCard.addView(UiKit.divider(this))
        val pv = TextView(this).apply {
            textSize = 14f
            setLineSpacing(UiKit.dp(this@ContentSettingsActivity, 2).toFloat(), 1f)
            setPadding(
                UiKit.dp(this@ContentSettingsActivity, 20),
                UiKit.dp(this@ContentSettingsActivity, 12),
                UiKit.dp(this@ContentSettingsActivity, 18),
                UiKit.dp(this@ContentSettingsActivity, 12),
            )
        }
        previewCard.addView(pv)
        previewView = pv
        content.addView(previewCard)
        updatePreview()

        content.addView(UiKit.note(
            this,
            "示例按当前开关即时组装：开了哪几项就念哪几项；点一下「试听」立即朗读，" +
                "不受屏幕 / 勿扰条件限制。",
        ))

        content.addView(UiKit.sectionTitle(this, "文本处理规则"))
        val card2 = UiKit.card(this)
        card2.addView(UiKit.valueRow(this, "正文最大长度",
            "${AppSettings.getInt(this, AppSettings.KEY_MAX_BODY_LEN, 80)} 字") {
            pickBodyLength()
        })
        card2.addView(UiKit.divider(this))
        card2.addView(UiKit.switchRow(
            this, "验证码逐位朗读", "「验证码 846291」读成「8 4 6 2 9 1」",
            AppSettings.getBoolean(this, AppSettings.KEY_CODE_DIGITS, true),
        ) {
            AppSettings.setBoolean(this, AppSettings.KEY_CODE_DIGITS, it)
            updatePreview()
        })
        card2.addView(UiKit.divider(this))
        val ruleCount = CleanRules.load(this).size
        card2.addView(UiKit.valueRow(
            this, "自定义清洗规则",
            if (ruleCount == 0) "未添加  ›" else "$ruleCount 条  ›",
        ) {
            startActivity(Intent(this, CleanRulesActivity::class.java))
        })
        content.addView(card2)

        content.addView(UiKit.note(
            this,
            "· 验证码逐位念：「验证码 846291」读成「8 4 6 2 9 1」\n" +
                "· 长串网址不念：http(s)://、www.、以及 xxx.com 这类裸链接整体删除\n" +
                "· 通知正文里的「[链接]查看链接」会被剔除，表情符号也会过滤，避免 TTS 念出乱码\n" +
                "· 按句子截断：正文超过长度限制时，在句号、问号处切，不会切成「……我们明天再讨」",
        ))

        content.addView(UiKit.sectionTitle(this, "电量语音（本 App 内容）"))
        val card3 = UiKit.card(this)
        card3.addView(UiKit.switchRow(
            this, "电量语音播报", "连接 / 放入充电盒时朗读耳机电量",
            AppSettings.batterySpeakEnabled(this),
        ) {
            AppSettings.setBoolean(this, AppSettings.KEY_BATTERY_SPEAK, it)
        })
        content.addView(card3)
        content.addView(UiKit.note(
            this,
            "不想要任何电量语音（只看卡片）时，关掉上面的开关即可；\n" +
                "通知播报也始终跳过本 App 的通知，两者不会重复念。",
        ))
    }

    /** 按当前设置刷新示例预览（与试听朗读使用同一份组装逻辑）。 */
    private fun updatePreview() {
        val pv = previewView ?: return
        val sample = VoiceAnnouncer.sampleText(this)
        if (sample.isEmpty()) {
            pv.text = "当前设置下没有可播报的内容（应用名 / 标题 / 正文全部关闭）"
            pv.setTextColor(0xFFFF9500.toInt())
        } else {
            pv.text = "将播报：「$sample」"
            pv.setTextColor(0xFF0A84FF.toInt())
        }
    }

    private fun pickBodyLength() {
        val options = intArrayOf(40, 80, 120, 200)
        val labels = options.map { "$it 字" }.toTypedArray()
        val current = options.indexOf(
            AppSettings.getInt(this, AppSettings.KEY_MAX_BODY_LEN, 80),
        ).let { if (it >= 0) it else 1 }
        AlertDialog.Builder(this)
            .setTitle("正文最大长度")
            .setSingleChoiceItems(labels, current) { d, which ->
                AppSettings.setInt(this, AppSettings.KEY_MAX_BODY_LEN, options[which])
                d.dismiss()
                render()
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
