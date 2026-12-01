package com.huawei.freeclip.popup

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

/** 语音与音量：语速、音量增强、TTS 引擎。 */
class VoiceSettingsActivity : Activity() {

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
        content.addView(UiKit.header(this, "语音与音量") { finish() })

        val card = UiKit.card(this)
        card.addView(UiKit.valueRow(this, "语速",
            "${AppSettings.getInt(this, AppSettings.KEY_SPEECH_RATE, 95)}%") {
            pickSpeechRate()
        })
        card.addView(UiKit.divider(this))
        card.addView(UiKit.switchRow(
            this, "音量增强", "播报时临时提升音量，播完恢复，不改你的日常音量",
            AppSettings.getBoolean(this, AppSettings.KEY_VOLUME_BOOST, true),
        ) { AppSettings.setBoolean(this, AppSettings.KEY_VOLUME_BOOST, it) })
        card.addView(UiKit.divider(this))
        card.addView(UiKit.valueRow(this, "增强幅度",
            "最大音量的 ${AppSettings.getInt(this, AppSettings.KEY_VOLUME_PERCENT, 100)}%") {
            pickVolumePercent()
        })
        card.addView(UiKit.divider(this))
        card.addView(UiKit.valueRow(this, "TTS 引擎", engineLabel()) {
            pickEngine()
        })
        content.addView(card)

        content.addView(UiKit.sectionTitle(this, "试听"))
        val card2 = UiKit.card(this)
        card2.addView(UiKit.valueRow(this, "测试语音播报", "绕过播报条件，立即试听") {
            VoiceAnnouncer.announceTest(this)
            Toast.makeText(this, "开始试听…", Toast.LENGTH_SHORT).show()
        })
        content.addView(card2)

        content.addView(UiKit.note(
            this,
            "\n提示：声音从当前音频输出设备播放，连接 FreeClip 时会从耳机出声。\n" +
                "没有中文语音包时不会发声，请在系统设置里安装 Google TTS 中文（或其他中文引擎）。",
        ))
    }

    private fun pickSpeechRate() {
        val dialogView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiKit.dp(this@VoiceSettingsActivity, 24), 16,
                UiKit.dp(this@VoiceSettingsActivity, 24), 8)
        }
        val value = TextView(this).apply {
            textSize = 15f
            setTextColor(0xFF1C1C1E.toInt())
        }
        val seek = SeekBar(this).apply { max = 150 } // 50% ~ 200%
        var rate = AppSettings.getInt(this, AppSettings.KEY_SPEECH_RATE, 95)
        seek.progress = rate - 50
        value.text = "语速：$rate%"
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                rate = p + 50
                value.text = "语速：$rate%"
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        dialogView.addView(value)
        dialogView.addView(seek)
        AlertDialog.Builder(this)
            .setTitle("语速")
            .setView(dialogView)
            .setPositiveButton("确定") { _, _ ->
                AppSettings.setInt(this, AppSettings.KEY_SPEECH_RATE, rate)
                VoiceAnnouncer.invalidateEngine()
                render()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun pickVolumePercent() {
        val options = intArrayOf(60, 75, 90, 100)
        val labels = options.map { "最大音量的 $it%" }.toTypedArray()
        val current = options.indexOf(
            AppSettings.getInt(this, AppSettings.KEY_VOLUME_PERCENT, 100),
        ).let { if (it >= 0) it else 3 }
        AlertDialog.Builder(this)
            .setTitle("增强幅度")
            .setSingleChoiceItems(labels, current) { d, which ->
                AppSettings.setInt(this, AppSettings.KEY_VOLUME_PERCENT, options[which])
                d.dismiss()
                render()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun engineLabel(): String {
        val pkg = AppSettings.getString(this, AppSettings.KEY_TTS_ENGINE, "")
        if (pkg.isEmpty()) return "系统默认"
        return installedEngines().find { it.second == pkg }?.first ?: pkg
    }

    /** (显示名, 包名) 列表。 */
    private fun installedEngines(): List<Pair<String, String>> {
        val pm = packageManager
        val intent = Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
        return pm.queryIntentServices(intent, 0).mapNotNull {
            val label = runCatching {
                pm.getApplicationLabel(it.serviceInfo.applicationInfo).toString()
            }.getOrDefault(it.serviceInfo.packageName)
            label to it.serviceInfo.packageName
        }.sortedBy { it.first.lowercase() }
    }

    private fun pickEngine() {
        val engines = installedEngines()
        if (engines.isEmpty()) {
            Toast.makeText(this, "未找到已安装的 TTS 引擎", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = mutableListOf("系统默认")
        labels.addAll(engines.map { it.first })
        val currentPkg = AppSettings.getString(this, AppSettings.KEY_TTS_ENGINE, "")
        val current = (engines.indexOfFirst { it.second == currentPkg } + 1)
            .let { if (it >= 0) it else 0 }
        AlertDialog.Builder(this)
            .setTitle("TTS 引擎")
            .setSingleChoiceItems(labels.toTypedArray(), current) { d, which ->
                val pkg = if (which == 0) "" else engines[which - 1].second
                AppSettings.setString(this, AppSettings.KEY_TTS_ENGINE, pkg)
                VoiceAnnouncer.invalidateEngine()
                d.dismiss()
                render()
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
