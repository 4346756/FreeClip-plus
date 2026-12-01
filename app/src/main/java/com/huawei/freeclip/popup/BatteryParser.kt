package com.huawei.freeclip.popup

/**
 * 华为 RFCOMM 电量响应解析 —— 移植自 Nshpiter/HuaweiPods 的
 * HuaweiRfcommResponseParser，仅保留电量部分。
 *
 * 帧结构: [0x5A 0x00][len lo][len hi][service][cmd][TLV...][checksum x2]
 * 电量服务 = 0x01, 命令 = 0x08 / 0x27
 * TLV 0x02 = 左/右/盒电量, TLV 0x03 = 充电状态
 */
internal object BatteryParser {
    private const val HEADER_SIZE = 5
    private const val CHECKSUM_SIZE = 2
    private const val BATTERY_SERVICE = 0x01
    private val BATTERY_COMMANDS = setOf(0x08, 0x27)
    private const val FIELD_LEVELS = 0x02
    private const val FIELD_CHARGING = 0x03

    fun parse(stream: ByteArray): Battery? {
        var latest: Battery? = null
        frames(stream).forEach { frame ->
            if (frame.u8(4) != BATTERY_SERVICE || frame.u8(5) !in BATTERY_COMMANDS) return@forEach
            val fields = parseFields(frame, 6, frame.size - CHECKSUM_SIZE)
            val levels = fields[FIELD_LEVELS] ?: return@forEach
            if (levels.size < 2) return@forEach
            val charging = fields[FIELD_CHARGING] ?: byteArrayOf()
            latest = Battery(
                left = levels.podAt(0, charging),
                right = levels.podAt(1, charging),
                case = levels.podAt(2, charging),
            )
        }
        return latest
    }

    private fun frames(stream: ByteArray): Sequence<ByteArray> = sequence {
        var offset = 0
        while (offset + HEADER_SIZE <= stream.size) {
            if (stream.u8(offset) != 0x5A || stream.u8(offset + 1) != 0x00) {
                offset++
                continue
            }
            val payloadLength = stream.u8(offset + 2) or (stream.u8(offset + 3) shl 8)
            val frameSize = HEADER_SIZE + payloadLength
            if (frameSize <= HEADER_SIZE || offset + frameSize > stream.size) {
                offset++
                continue
            }
            yield(stream.copyOfRange(offset, offset + frameSize))
            offset += frameSize
        }
    }

    private fun parseFields(frame: ByteArray, start: Int, endExclusive: Int): Map<Int, ByteArray> {
        val fields = linkedMapOf<Int, ByteArray>()
        var offset = start
        while (offset + 2 <= endExclusive) {
            val type = frame.u8(offset)
            val length = frame.u8(offset + 1)
            val valueStart = offset + 2
            val valueEnd = valueStart + length
            if (valueEnd > endExclusive) break
            fields[type] = frame.copyOfRange(valueStart, valueEnd)
            offset = valueEnd
        }
        return fields
    }

    private fun ByteArray.podAt(index: Int, charging: ByteArray): Pod {
        val level = getOrNull(index)?.toInt()?.and(0xFF)?.takeIf { it in 0..100 } ?: return Pod()
        val chargingValue = charging.getOrNull(index)?.toInt()?.and(0xFF) ?: 0
        return Pod(
            battery = level,
            charging = chargingValue != 0,
            connected = level > 0,
        )
    }

    private fun ByteArray.u8(index: Int): Int = this[index].toInt() and 0xFF
}
