package com.huawei.freeclip.popup

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.ArrayDeque
import java.util.Locale
import java.util.UUID

/**
 * 语音播报引擎（AirPods 风格）：
 * - 连接 / 入盒时朗读电量（可用设置关闭）；
 * - 通知播报（NotifReaderService）复用同一引擎朗读通知内容；
 * - AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK：播报时压低音乐，播完恢复；
 * - USAGE_ASSISTANT 音频属性：从蓝牙耳机正确输出；
 * - 播报前轻提示音（可关）。
 *
 * 播报限定条件（默认全部生效，测试文案除外）：
 * - 屏幕开启（亮屏）时不播报：**可在设置里关闭**（KEY_SCREEN_ON_MUTE，默认开）；
 *   开启时入队查一次、**开播前再查一次**，并监听亮屏瞬间（ACTION_SCREEN_ON /
 *   ACTION_USER_PRESENT）立即清空待播队列 / 中断正在播的句子——
 *   修复「锁屏时收到通知、解锁后仍被朗读」的时序缺陷；
 * - 勿扰时段内不播报（同样双重检查）；
 * - 测试按钮绕过所有条件，方便试听。
 *
 * 耗电约束：TTS 只在播报期间缓存，队列空闲 30 秒后自动 shutdown，无常驻轮询。
 */
internal object VoiceAnnouncer {

    private const val IDLE_SHUTDOWN_MS = 30_000L

    /** 播报期间耳机状态的轮询间隔。 */
    private const val HEADSET_WATCH_MS = 1_500L

    /** 队列项：gated = 受播报条件约束（测试文案不受约束）。
     *  requireHeadset = 必须仍有蓝牙耳机在连（通知播报为 true：断耳机后绝不能外放）。 */
    private class Speech(val text: String, val gated: Boolean, val requireHeadset: Boolean)

    private val mainHandler = Handler(Looper.getMainLooper())
    private val queue = ArrayDeque<Speech>()

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var ttsEnginePkg: String? = null
    private var initializing = false
    private var speaking = false
    private var currentUtteranceId: String? = null
    private var currentGated = false
    private var currentRequireHeadset = false

    private var appCtx: Context? = null
    private var am: AudioManager? = null
    private var focusRequest: AudioFocusRequest? = null
    private var focusHeld = false

    private val idleRunnable = Runnable { shutdown() }

    /**
     * 播报期间的耳机看门狗：个别 ROM 在 A2DP 断开时并不发
     * ACTION_BECOMING_NOISY，只靠广播会漏掉「后半句外放」。
     * 播报中每 1.5 秒实时查一次（强制绕过缓存），发现没了立即停。
     */
    private val headsetWatch = object : Runnable {
        override fun run() {
            if (!speaking || !currentRequireHeadset) return
            val ctx = appCtx ?: return
            HeadsetState.invalidate()
            if (!HeadsetState.isConnected(ctx)) {
                XposedLog.i("VoiceAnnouncer: watch -> headset gone (${HeadsetState.lastReason}), stop")
                runCatching { tts?.stop() }
                finishUtterance(boostActive = boost?.isActive() == true)
                return
            }
            mainHandler.postDelayed(this, HEADSET_WATCH_MS)
        }
    }

    private var boost: VolumeBoost? = null

    /** 解锁广播接收器：解锁瞬间丢弃待播的受约束语句并中断当前句。 */
    private var unlockReceiver: BroadcastReceiver? = null

    // ------------------------------------------------------------------
    // 对外入口
    // ------------------------------------------------------------------

    /** 电量播报入口。电池开关 / 解锁 / 勿扰任一不满足即跳过。 */
    fun announce(context: Context, battery: Battery?, inCase: Boolean = false) {
        if (!AppSettings.batterySpeakEnabled(context)) {
            XposedLog.i("VoiceAnnouncer: battery speak off, skip")
            return
        }
        if (!passesConditions(context)) return
        enqueue(context, buildScript(battery, inCase), gated = true, requireHeadset = false)
    }

    /** 通知播报入口（条件已在服务里检查过，开播前这里再复检一次）。 */
    fun announceNotification(context: Context, text: String) {
        if (!passesConditions(context)) return
        enqueue(context, text, gated = true, requireHeadset = true)
    }

    /** 测试用：绕过所有限定条件，读一句固定文案。 */
    fun announceTest(context: Context) {
        enqueue(
            context,
            "华为 FreeClip 电量播报测试，左耳百分之八十六，右耳百分之七十二，充电盒百分之百",
            gated = false,
            requireHeadset = false,
        )
    }

    /**
     * 试听用的示例正文：故意带上验证码、链接占位符和表情，
     * 这样在设置页就能直接看到文本处理规则的效果。
     */
    const val SAMPLE_BODY = "验证码 846291，五分钟内有效，请勿转发。会议材料已上传 [链接]查看链接 😀"

    /**
     * 按当前设置组装示例文案。**试听朗读与设置页预览共用这一个函数**，
     * 保证「界面上看到的」＝「耳朵里听到的」，不会出现示例不随开关变化的问题。
     */
    fun sampleText(context: Context): String = TextFormatter.compose(
        "微信",
        "张三",
        SAMPLE_BODY,
        AppSettings.getBoolean(context, AppSettings.KEY_READ_APP_NAME, true),
        AppSettings.getBoolean(context, AppSettings.KEY_READ_TITLE, true),
        AppSettings.getBoolean(context, AppSettings.KEY_READ_BODY, true),
        AppSettings.getInt(context, AppSettings.KEY_MAX_BODY_LEN, 80),
        AppSettings.getBoolean(context, AppSettings.KEY_CODE_DIGITS, true),
        context,
    )

    /** 试听播报规则：按当前设置组装示例文本并朗读（不受条件限制）。 */
    fun announceSample(context: Context) {
        val text = sampleText(context).ifEmpty { "当前设置下没有可播报的内容" }
        enqueue(context, text, gated = false, requireHeadset = false)
    }

    /**
     * 播报条件检查：
     * - **屏幕开启（亮屏）或未锁屏（已解锁）时不播报**——入队时查、开播前再查；
     *   该规则由设置项 KEY_SCREEN_ON_MUTE 控制，关闭后亮屏 / 解锁也照常朗读；
     * - 勿扰时段内不播报。
     */
    fun passesConditions(context: Context): Boolean {
        if (AppSettings.isQuietNow(context)) {
            XposedLog.i("VoiceAnnouncer: screen-on/unlocked -> silent (rule enabled)")
            return false
        }
        if (AppSettings.isInDndWindow(context)) {
            XposedLog.i("VoiceAnnouncer: in DND window, skip")
            return false
        }
        return true
    }

    // ------------------------------------------------------------------
    // 文案
    // ------------------------------------------------------------------

    private fun buildScript(b: Battery?, inCase: Boolean): String {
        val head = if (inCase) "耳机已放入充电盒。" else "华为 FreeClip 已连接。"
        fun pct(level: Int): String = if (level >= 0) "百分之$level" else "电量未知"
        val body = if (b == null) {
            "电量暂时无法读取。"
        } else {
            buildString {
                append("左耳").append(pct(b.left.effectiveLevel(true))).append("，")
                append("右耳").append(pct(b.right.effectiveLevel(true))).append("，")
                append("充电盒").append(pct(b.case.effectiveLevel(false))).append("。")
            }
        }
        return head + body
    }

    // ------------------------------------------------------------------
    // 队列 + 引擎
    // ------------------------------------------------------------------

    private fun enqueue(context: Context, text: String, gated: Boolean, requireHeadset: Boolean) {
        if (text.isBlank()) return
        XposedLog.i("VoiceAnnouncer: say '$text' (gated=$gated, headset=$requireHeadset)")
        val ctx = context.applicationContext
        mainHandler.post {
            appCtx = ctx
            if (am == null) am = ctx.getSystemService(AudioManager::class.java)
            if (boost == null) boost = VolumeBoost(ctx)
            queue.addLast(Speech(text, gated, requireHeadset))
            registerUnlockReceiver(ctx)
            drain()
        }
    }

    private fun drain() {
        val ctx = appCtx ?: return
        mainHandler.removeCallbacks(idleRunnable)

        if (queue.isEmpty()) {
            if (!speaking) {
                // 空闲一段时间后释放引擎，避免常驻耗电
                mainHandler.postDelayed(idleRunnable, IDLE_SHUTDOWN_MS)
            }
            return
        }
        if (speaking) return

        val engine = tts
        if (engine == null || !ttsReady) {
            if (!initializing) initTts(ctx)
            return
        }

        // 开播前复检条件：队列可能在锁屏时入队、解锁后才轮到这一条；
        // 耳机也可能在入队到开播之间被摘下（TTS 首次初始化要 1~2 秒），
        // 这一步是「断开后仍然外放」的最后一道闸门。
        var item = queue.pollFirst()
        while (item != null) {
            if (item.gated && !passesConditions(ctx)) {
                XposedLog.i("VoiceAnnouncer: drop queued (conditions changed): '${item.text}'")
                item = queue.pollFirst()
                continue
            }
            if (item.requireHeadset && !HeadsetState.isConnected(ctx)) {
                XposedLog.i(
                    "VoiceAnnouncer: drop queued (headset gone, ${HeadsetState.lastReason}): '${item.text}'"
                )
                item = queue.pollFirst()
                continue
            }
            break
        }
        if (item == null) {
            if (!speaking) {
                // 全部被丢弃：不留音频焦点（TRANSIENT_MAY_DUCK 持太久会压着别的 App）
                releaseFocus()
                mainHandler.postDelayed(idleRunnable, IDLE_SHUTDOWN_MS)
            }
            return
        }

        speaking = true
        currentGated = item.gated
        currentRequireHeadset = item.requireHeadset

        // 音量增强（仅抬高，从不压低用户音量；播完恢复）
        val boosted = boost?.boost(speechAttributes(), AppSettings.getInt(ctx, AppSettings.KEY_VOLUME_PERCENT, 100)) == true

        // 开口前最后一次复检：从入队到这一刻的窗口里屏幕可能已经点亮（或进入勿扰），
        // 亮屏广播的 onScreenLit() 不保证赶在 speak() 之前到达 —— 这里兜底，杜绝
        // 「屏幕已亮还在念」。
        if (item.gated && AppSettings.isQuietNow(ctx)) {
            XposedLog.i("VoiceAnnouncer: drop right before speak (screen on / unlocked)")
            finishUtterance(boosted)
            return
        }
        // 同一窗口里耳机也可能已经被摘掉：绝不能用扬声器念出来。
        if (item.requireHeadset && !HeadsetState.isConnected(ctx)) {
            XposedLog.i("VoiceAnnouncer: drop right before speak (headset gone: ${HeadsetState.lastReason})")
            finishUtterance(boosted)
            return
        }

        if (AppSettings.getBoolean(ctx, AppSettings.KEY_BEEP, true)) playBeep()

        val id = UUID.randomUUID().toString()
        currentUtteranceId = id
        val params = Bundle().apply {
            putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
        }
        val result = runCatching {
            engine.speak(item.text, TextToSpeech.QUEUE_FLUSH, params, id)
        }.getOrDefault(TextToSpeech.ERROR)
        XposedLog.i("VoiceAnnouncer: speak result=$result")
        if (result != TextToSpeech.SUCCESS) {
            finishUtterance(boosted)
        } else if (item.requireHeadset) {
            mainHandler.removeCallbacks(headsetWatch)
            mainHandler.postDelayed(headsetWatch, HEADSET_WATCH_MS)
        }
    }

    /** 注册亮屏 / 解锁 / 音频路由离开耳机 广播（仅在有播报任务期间注册，空闲即注销）。 */
    private fun registerUnlockReceiver(ctx: Context) {
        if (unlockReceiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_USER_PRESENT, Intent.ACTION_SCREEN_ON ->
                        mainHandler.post { onScreenLit() }
                    AudioManager.ACTION_AUDIO_BECOMING_NOISY ->
                        mainHandler.post { onAudioRouteLost() }
                }
            }
        }
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_SCREEN_ON)
                // 音频即将改走扬声器（拔出耳机 / A2DP 断开）——官方指定的「该暂停了」信号
                addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            }
            // Android 13+ 必须显式声明导出性，否则注册抛异常 → 亮屏中断完全失效
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ctx.registerReceiver(r, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                ctx.registerReceiver(r, filter)
            }
            unlockReceiver = r
            XposedLog.i("VoiceAnnouncer: screen-on receiver registered")
        } catch (t: Throwable) {
            XposedLog.i("VoiceAnnouncer: register screen-on receiver failed ${t.javaClass.simpleName}")
        }
    }

    private fun unregisterUnlockReceiver() {
        val r = unlockReceiver ?: return
        unlockReceiver = null
        runCatching { appCtx?.unregisterReceiver(r) }
        XposedLog.i("VoiceAnnouncer: screen-on receiver unregistered")
    }

    /**
     * 屏幕开启（亮屏 / 解锁）瞬间：丢弃所有受约束的待播语句；若当前句也受约束则立即停止。
     *
     * 两点说明：
     * 1. 只在「屏幕开启时静音」规则开启时才生效——用户在设置里关掉该规则后，
     *    亮屏 / 解锁不应再打断播报。
     * 2. 规则开启时不调用 isQuietNow 做前置判断——亮屏广播到达时屏幕状态可能尚未
     *    对外可见（时序窗口），带判断会漏掉「点亮瞬间已在播」的句子，这正是
     *    「亮屏仍继续播报」的根因。收 SCREEN_ON / USER_PRESENT 即认定静音成立。
     */
    private fun onScreenLit() {
        val ctx = appCtx
        if (ctx != null && !AppSettings.screenOnMuteEnabled(ctx)) {
            XposedLog.i("VoiceAnnouncer: screen lit but rule off, keep speaking")
            return
        }
        val dropped = queue.count { it.gated }
        if (dropped > 0) {
            queue.removeAll { it.gated }
            XposedLog.i("VoiceAnnouncer: screen lit, dropped $dropped pending")
        }
        if (speaking && currentGated) {
            XposedLog.i("VoiceAnnouncer: screen lit, stop current utterance")
            runCatching { tts?.stop() }
            finishUtterance(boostActive = boost?.isActive() == true)
        }
    }

    /**
     * 蓝牙断开 / 音频路由离开耳机：立刻掐掉「必须耳机」的语句。
     *
     * 由 [HeadsetState.onDisconnected] 在收到 ACL_DISCONNECTED（或 A2DP/HFP 断开）时调用。
     * 必须在断开瞬间就停，否则系统把音频路由切回扬声器，后半句会直接外放。
     */
    fun abortForHeadsetLoss() {
        mainHandler.post {
            HeadsetState.invalidate()
            dropHeadsetRequired("headset lost")
            // 断开瞬间还在播的，多半是刚连上时的电量播报；同样不该外放，一起停掉。
            if (speaking && currentGated) {
                XposedLog.i("VoiceAnnouncer: headset lost, stop current gated utterance")
                runCatching { tts?.stop() }
                finishUtterance(boostActive = boost?.isActive() == true)
            }
        }
    }

    /** 丢弃队列里所有「必须耳机」的语句；正在播的那条由调用方决定是否停。 */
    private fun dropHeadsetRequired(why: String) {
        val dropped = queue.count { it.requireHeadset }
        if (dropped > 0) {
            queue.removeAll { it.requireHeadset }
            XposedLog.i("VoiceAnnouncer: $why, dropped $dropped pending")
        }
    }

    /**
     * 音频路由即将离开耳机（ACTION_AUDIO_BECOMING_NOISY）：
     * 系统即将把声音切到扬声器，必须立刻停掉「必须耳机」的朗读。
     */
    private fun onAudioRouteLost() {
        HeadsetState.invalidate()
        val curNeedsHeadset = currentRequireHeadset
        dropHeadsetRequired("audio becoming noisy")
        if (speaking && curNeedsHeadset) {
            XposedLog.i("VoiceAnnouncer: audio route lost, stop current utterance")
            runCatching { tts?.stop() }
            finishUtterance(boostActive = boost?.isActive() == true)
        }
    }

    private fun initTts(ctx: Context) {
        initializing = true
        val enginePkg = AppSettings.getString(ctx, AppSettings.KEY_TTS_ENGINE, "")
        ttsEnginePkg = enginePkg
        try {
            tts = if (enginePkg.isEmpty()) {
                TextToSpeech(ctx) { status -> onTtsInit(status) }
            } else {
                TextToSpeech(ctx, { status -> onTtsInit(status) }, enginePkg)
            }
        } catch (t: Throwable) {
            XposedLog.i("VoiceAnnouncer: TTS construct failed ${t.javaClass.simpleName}: ${t.message}")
            initializing = false
            ttsReady = false
            queue.clear()
            speaking = false
        }
    }

    private fun onTtsInit(status: Int) {
        initializing = false
        val engine = tts
        if (status != TextToSpeech.SUCCESS || engine == null) {
            XposedLog.i("VoiceAnnouncer: TTS init failed status=$status")
            ttsReady = false
            queue.clear()
            speaking = false
            return
        }
        val ctx = appCtx
        val r = runCatching { engine.setLanguage(Locale.SIMPLIFIED_CHINESE) }.getOrNull()
        if (r == null || r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            XposedLog.i("VoiceAnnouncer: no Chinese voice, try default locale")
            runCatching { engine.setLanguage(Locale.getDefault()) }
        }
        val rate = if (ctx != null) AppSettings.getInt(ctx, AppSettings.KEY_SPEECH_RATE, 95) else 95
        runCatching { engine.setSpeechRate((rate / 100f).coerceIn(0.5f, 2.0f)) }
        runCatching { engine.setAudioAttributes(speechAttributes()) }
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                mainHandler.post { onUtteranceEnd(utteranceId) }
            }
            override fun onError(utteranceId: String?) {
                mainHandler.post { onUtteranceEnd(utteranceId) }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?, errorCode: Int) {
                mainHandler.post { onUtteranceEnd(utteranceId) }
            }
        })
        ttsReady = true
        XposedLog.i("VoiceAnnouncer: TTS ready, engine=${(ttsEnginePkg ?: "").ifEmpty { "default" }}")
        requestFocus()
        drain()
    }

    private fun onUtteranceEnd(utteranceId: String?) {
        if (!speaking) return
        // 过期回调（如 stop() 后旧语句的结束事件）不处理，避免误终结下一句
        val cur = currentUtteranceId
        if (utteranceId != null && cur != null && utteranceId != cur) return
        finishUtterance(boostActive = boost?.isActive() == true)
    }

    private fun finishUtterance(boostActive: Boolean) {
        mainHandler.removeCallbacks(headsetWatch)
        speaking = false
        currentGated = false
        currentRequireHeadset = false
        currentUtteranceId = null
        if (boostActive) runCatching { boost?.restore() }
        if (queue.isEmpty()) {
            releaseFocus()
            unregisterUnlockReceiver()
            mainHandler.removeCallbacks(idleRunnable)
            mainHandler.postDelayed(idleRunnable, IDLE_SHUTDOWN_MS)
        } else {
            drain()
        }
    }

    private fun shutdown() {
        if (speaking) return
        mainHandler.removeCallbacks(headsetWatch)
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null
        ttsReady = false
        initializing = false
        releaseFocus()
        unregisterUnlockReceiver()
        runCatching { boost?.restore() }
        XposedLog.i("VoiceAnnouncer: idle shutdown, tts released")
    }

    /** 引擎设置变更后调用：下次播报用新引擎/新语速。 */
    fun invalidateEngine() {
        mainHandler.post {
            if (!speaking) shutdown()
        }
    }

    // ------------------------------------------------------------------
    // 音频
    // ------------------------------------------------------------------

    private fun speechAttributes(): AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private fun requestFocus() {
        if (focusHeld || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val a = am ?: return
        try {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(speechAttributes())
                .setOnAudioFocusChangeListener { /* 短暂 duck，播完即恢复 */ }
                .build()
            val r = a.requestAudioFocus(req)
            if (r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                focusRequest = req
                focusHeld = true
            }
            XposedLog.i("VoiceAnnouncer: audio focus granted=$focusHeld")
        } catch (t: Throwable) {
            XposedLog.i("VoiceAnnouncer: requestFocus failed ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun releaseFocus() {
        val req = focusRequest
        val a = am
        if (a != null && req != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { a.abandonAudioFocusRequest(req) }
        }
        focusRequest = null
        focusHeld = false
    }

    private fun playBeep() {
        var tone: ToneGenerator? = null
        try {
            tone = ToneGenerator(AudioManager.STREAM_MUSIC, 60)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP, 100)
        } catch (t: Throwable) {
            XposedLog.i("VoiceAnnouncer: beep failed ${t.javaClass.simpleName}")
        } finally {
            mainHandler.postDelayed({ runCatching { tone?.release() } }, 400L)
        }
    }
}
