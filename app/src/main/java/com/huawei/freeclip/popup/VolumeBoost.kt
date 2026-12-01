package com.huawei.freeclip.popup

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager

/**
 * 播报期间临时提升音量，播完恢复（移植自 XWWP/HeadsetNotifier 的 VolumeBoost）。
 *
 * 守住四个点：
 * 1. 改哪条流由播报实际使用的 AudioAttributes 决定（USAGE_ASSISTANT → 助手流）；
 * 2. setStreamVolume 静默丢弃时读回校验；
 * 3. 只在目标高于当前时动手，绝不主动压低用户音量；
 * 4. 恢复前要求当前音量仍等于写入值：用户中途调过就尊重用户。
 */
internal class VolumeBoost(context: Context) {

    private val audioManager: AudioManager? =
        context.applicationContext.getSystemService(AudioManager::class.java)

    private var saved = -1
    private var stream = -1
    private var appliedTarget = -1

    /** 有未恢复的提升时为 true。 */
    fun isActive(): Boolean = saved >= 0

    /**
     * 按 percent（占最大音量百分比）提升音量。
     * @return true 表示写入生效并已登记，调用方需要在播完后调用 [restore]
     */
    fun boost(attributes: AudioAttributes, percent: Int): Boolean {
        val am = audioManager ?: return false
        if (saved >= 0) return true // 上一批还没恢复：沿用原基准
        if (percent <= 0) return false
        val targetStream = resolveStream(attributes)
        val max = am.getStreamMaxVolume(targetStream)
        if (max <= 0) return false
        val current = am.getStreamVolume(targetStream)
        val target = maxOf(1, Math.round(max * percent / 100f))
        if (target <= current) return false

        saved = current
        stream = targetStream
        appliedTarget = target
        try {
            am.setStreamVolume(targetStream, target, 0)
        } catch (t: RuntimeException) {
            reset()
            return false
        }
        if (am.getStreamVolume(targetStream) != target) {
            // 写入被丢弃：不留基准，避免后续在错误的数值上"恢复"
            reset()
            return false
        }
        XposedLog.i("VolumeBoost: $current -> $target (max $max, stream $targetStream)")
        return true
    }

    /** 恢复原音量。用户中途改过就放弃写回。 */
    fun restore() {
        if (saved < 0) return
        val am = audioManager
        if (am == null || stream < 0) {
            reset()
            return
        }
        if (am.getStreamVolume(stream) != appliedTarget) {
            XposedLog.i("VolumeBoost: restore skipped, user changed it")
            reset()
            return
        }
        try {
            am.setStreamVolume(stream, saved, 0)
        } catch (t: RuntimeException) {
            XposedLog.i("VolumeBoost: restore failed ${t.javaClass.simpleName}")
        }
        if (am.getStreamVolume(stream) != saved) {
            runCatching { am.setStreamVolume(stream, saved, 0) }
        }
        XposedLog.i("VolumeBoost: restored to $saved")
        reset()
    }

    private fun reset() {
        saved = -1
        stream = -1
        appliedTarget = -1
    }

    private fun resolveStream(attributes: AudioAttributes): Int {
        try {
            return attributes.volumeControlStream
        } catch (t: RuntimeException) {
        }
        return AudioManager.STREAM_MUSIC
    }
}
