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

    /** 已知不属于耳机电量控制的服务 UUID，建立 SPP 连接时排除。 */
    private val AUDIO_UUID_PREFIXES = listOf(
        "00001108", "0000110a", "0000110b", "0000110c", "0000110d",
        "0000110e", "0000111e", "0000111f", "00001132",
    )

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
                if (!connectWithTimeout(socket, 3_000L)) {
                    closeQuietly(socket)
                    continue
                }
                val out = socket.outputStream
                out.write(QUERY)
                out.flush()
                val response = collectResponse(socket.inputStream, 1_600L)
                val battery = BatteryParser.parse(response)
                if (battery != null && (battery.left.battery >= 0 || battery.right.battery >= 0)) {
                    XposedLog.i("$TAG battery read ok via ${candidate.label}: L=${battery.left.battery} R=${battery.right.battery} case=${battery.case.battery}")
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
            if (lastReadAt > 0L && System.nanoTime() - lastReadAt >= 250_000_000L) break
            Thread.sleep(20L)
        }
        return output.toByteArray()
    }

    private fun closeQuietly(socket: BluetoothSocket?) {
        runCatching { socket?.close() }
    }

    private data class Candidate(val label: String, val create: () -> BluetoothSocket?)
}
