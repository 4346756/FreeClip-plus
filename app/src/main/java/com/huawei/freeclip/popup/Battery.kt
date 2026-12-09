package com.huawei.freeclip.popup

/** 单只耳机 / 充电盒的状态。battery 为 0..100，-1 表示无数据。 */
data class Pod(
    val battery: Int = -1,
    val charging: Boolean = false,
    val connected: Boolean = false,
)

data class Battery(
    val left: Pod = Pod(),
    val right: Pod = Pod(),
    val case: Pod = Pod(),
)

/**
 * 华为协议把 0 当作「未取出 / 无数据」的哨兵值，并不是真的 0% 电量。
 * 上游 HuaweiPods 也按此处理：0 标记为 unavailable，界面显示「--」。
 *
 * 按用户要求：左右耳、充电盒的 0 一律不作为电量显示（都不显示 0%），
 * 统一走缓存补齐 / 显示「--」。isEarbud 参数保留仅为兼容调用点。
 * 所有展示、语音播报、缓存写入都必须走这里，避免同一份数据在
 * 卡片上显示 0%、语音里念「0%」、缓存里被存成 0。
 */
internal fun Pod.effectiveLevel(isEarbud: Boolean): Int = when {
    battery < 0 -> -1
    battery == 0 -> -1
    else -> battery
}
