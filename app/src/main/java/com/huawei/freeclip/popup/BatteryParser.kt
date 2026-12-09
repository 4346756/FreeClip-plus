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

    /**
     * 跨帧合并：一次响应里往往连续来了好几帧（状态帧 + 电量帧，或同一电量帧多发几次）。
     * 旧代码用 `latest = ...` 只保留最后一帧，而最后一帧常常是「该耳未就绪」的哨兵 0，
     * 于是前面帧里已经读到的真实电量被 0 覆盖 —— 这正是「不固定哪只耳显示 0%」的根因。
     *
     * 现在对每一路分别合并：
     *  - 左右耳、充电盒：0 都是「无数据」哨兵，一律跳过（按用户要求盒也不显示 0%），
     *    取所有帧里最后一个 >0 的真实值。
     *  - 只有真正给出过有效值的一路才算「读到」，其余留给缓存补齐。
     */
    fun parse(stream: ByteArray): Battery? {
        var left: Pod? = null
        var right: Pod? = null
        var casePod: Pod? = null
        frames(stream).forEach { frame ->
            if (frame.u8(4) != BATTERY_SERVICE || frame.u8(5) !in BATTERY_COMMANDS) return@forEach
            val fields = parseFields(frame, 6, frame.size - CHECKSUM_SIZE)
            val levels = fields[FIELD_LEVELS] ?: return@forEach
            if (levels.size < 2) return@forEach
            val charging = fields[FIELD_CHARGING] ?: byteArrayOf()

            fun merge(current: Pod?, index: Int): Pod? {
                val incoming = levels.podAt(index, charging)
                // 0 是「无数据」哨兵：左右耳、充电盒一律跳过，不显示为 0%。
                if (incoming.battery <= 0) return current
                return incoming
            }
            left = merge(left, 0)
            right = merge(right, 1)
            casePod = merge(casePod, 2)
        }
        // 三路都没给出有效值 → 这次响应没读到电量
        if (left == null && right == null && casePod == null) return null
        return Battery(
            left = left ?: Pod(),
            right = right ?: Pod(),
            case = casePod ?: Pod(),
        )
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
