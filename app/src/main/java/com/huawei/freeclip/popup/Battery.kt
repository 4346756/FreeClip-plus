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
