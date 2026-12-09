package com.huawei.freeclip.popup

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 通过经典蓝牙 SPP/RFCOMM 向华为耳机发送电量查询帧并读取响应。
 * 这段逻辑移植自 Nshpiter/HuaweiPods 的 HuaweiL2capAncController，
 * 只保留电量查询，且去掉了所有 HyperOS 依赖。
 *
 * 供电量查询帧（已实机抓包确认）：
 *   5A 00 09 00 01 08 01 00 02 00 03 00 FB B9
 */
internal object RfcommClient {
    private const val TAG = "FreeClipPopup"
    private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val QUERY = byteArrayOf(
        0x5A.toByte(), 0x00, 0x09, 0x00, 0x01, 0x08,
        0x01, 0x00, 0x02, 0x00, 0x03, 0x00, 0xFB.toByte(), 0xB9.toByte(),
    )

    /** 已知不属于耳机电量控制的服务 UUID，建立 SPP 连接时排除（对齐上游服务策略）。 */
    private val AUDIO_UUID_PREFIXES = listOf(
        "00001108", "0000110a", "0000110b", "0000110c", "0000110d",
        "0000110e", "0000110f", "00001112", "0000111e", "0000111f", "00001132",
    )

    // 恢复到上一版的快速窗口：跨帧合并已经解决「真实电量被 0 覆盖」，
    // 不再需要靠拉长超时来等数据。二次查询与更多候选 UUID 保留作为「偶尔读不到」的兜底。
    private const val CONNECT_TIMEOUT_MS = 3_000L
    private const val READ_TIMEOUT_MS = 1_600L
    private const val SILENCE_GAP_MS = 250L

    /**
     * 至少有一路真正读到电量才算成功。
     * 旧代码用 `>= 0`，于是「两只耳朵都在盒里（协议上报 0）」也被当成读取成功，
     * 卡片直接显示 0% 且不再重试 —— 这正是「经常有一只耳朵 0%」的成因之一。
     */
    private fun isUsable(b: Battery?): Boolean =
        b != null && (b.left.battery > 0 || b.right.battery > 0 || b.case.battery > 0)

    fun readBattery(device: BluetoothDevice, totalBudgetMs: Long = 20_000L): Battery? {
        val deadline = System.nanoTime() + totalBudgetMs * 1_000_000L
        for (candidate in candidates(device)) {
            if (System.nanoTime() >= deadline) {
                XposedLog.i("$TAG readBattery: total budget exhausted, stop trying")
                break
            }
            var socket: BluetoothSocket? = null
            try {
                socket = candidate.create() ?: continue
                if (!connectWithTimeout(socket, CONNECT_TIMEOUT_MS)) {
                    closeQuietly(socket)
                    continue
                }
                val out = socket.outputStream
                val input = socket.inputStream
                var response = ByteArray(0)

                // 同一条 SPP 连接上最多问两次，但「两只耳都读到真实电量」就立刻返回：
                //  - 两耳都就绪的最常见场景，一次查询即走，弹出最快；
                //  - 缺一路时再问一次，把第二帧并进 response，靠跨帧合并补齐另一只耳，
                //    减少「某只耳 -- / 0%」。这比 v6.2 无条件问两次更快。
                val battery = run {
                    repeat(2) { attempt ->
                        out.write(QUERY)
                        out.flush()
                        val chunk = collectResponse(input, READ_TIMEOUT_MS)
                        if (chunk.isNotEmpty()) response = response + chunk
                        val parsed = BatteryParser.parse(response)
                        val bothEarbuds = parsed != null && parsed.left.battery > 0 && parsed.right.battery > 0
                        if (bothEarbuds || isUsable(parsed) && attempt == 1) return@run parsed
                        XposedLog.i("$TAG candidate ${candidate.label} attempt ${attempt + 1}: L=${parsed?.left?.battery} R=${parsed?.right?.battery} case=${parsed?.case?.battery}")
                    }
                    BatteryParser.parse(response)
                }
                if (isUsable(battery)) {
                    val b = battery!!
                    XposedLog.i("$TAG battery read ok via ${candidate.label}: L=${b.left.battery} R=${b.right.battery} case=${b.case.battery}")
                    return battery
                }
            } catch (t: Throwable) {
                XposedLog.i("$TAG candidate ${candidate.label} failed: ${t.message}")
            } finally {
                closeQuietly(socket)
            }
        }
        return null
    }

    private fun candidates(device: BluetoothDevice): List<Candidate> {
        val list = mutableListOf<Candidate>()
        list += Candidate("spp-secure") { device.createRfcommSocketToServiceRecord(SPP_UUID) }
        list += Candidate("spp-insecure") { device.createInsecureRfcommSocketToServiceRecord(SPP_UUID) }

        val sdpUuids = runCatching { device.uuids?.mapNotNull { it?.uuid } }.getOrNull().orEmpty()
        sdpUuids
            .filter { uuid ->
                uuid != SPP_UUID && AUDIO_UUID_PREFIXES.none { prefix ->
                    uuid.toString().lowercase().contains(prefix)
                }
            }
            .forEach { uuid ->
                list += Candidate("sdp-$uuid") { device.createRfcommSocketToServiceRecord(uuid) }
            }

        for (channel in 1..8) {
            list += Candidate("ch$channel-secure") { hiddenChannelSocket(device, channel, true) }
            list += Candidate("ch$channel-insecure") { hiddenChannelSocket(device, channel, false) }
        }
        return list
    }

    private fun hiddenChannelSocket(device: BluetoothDevice, channel: Int, secure: Boolean): BluetoothSocket? =
        runCatching {
            val name = if (secure) "createRfcommSocket" else "createInsecureRfcommSocket"
            val method = device.javaClass.getMethod(name, Int::class.javaPrimitiveType)
            method.invoke(device, channel) as BluetoothSocket
        }.getOrNull()

    private fun connectWithTimeout(socket: BluetoothSocket, timeoutMs: Long): Boolean {
        val done = AtomicBoolean(false)
        val ok = AtomicBoolean(false)
        val thread = Thread {
            try {
                socket.connect()
                ok.set(true)
            } catch (_: Throwable) {
            } finally {
                done.set(true)
            }
        }
        thread.isDaemon = true
        thread.start()
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (!done.get() && System.nanoTime() < deadline) {
            Thread.sleep(20L)
        }
        if (!done.get()) {
            closeQuietly(socket)
            thread.interrupt()
        }
        return ok.get()
    }

    private fun collectResponse(input: InputStream, timeoutMs: Long): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(4 * 1024)
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        var lastReadAt = 0L
        while (System.nanoTime() < deadline) {
            val available = runCatching { input.available() }.getOrDefault(0)
            if (available > 0) {
                val read = input.read(buffer, 0, minOf(buffer.size, available))
                if (read > 0) {
                    output.write(buffer, 0, read)
                    lastReadAt = System.nanoTime()
                }
                continue
            }
            if (lastReadAt > 0L && System.nanoTime() - lastReadAt >= SILENCE_GAP_MS * 1_000_000L) break
            Thread.sleep(20L)
        }
        return output.toByteArray()
    }

    private fun closeQuietly(socket: BluetoothSocket?) {
        runCatching { socket?.close() }
    }

    private data class Candidate(val label: String, val create: () -> BluetoothSocket?)
}
