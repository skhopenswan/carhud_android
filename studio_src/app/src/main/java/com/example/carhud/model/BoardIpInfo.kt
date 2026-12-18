package com.example.carhud.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 板端 IPv4 信息报文（来自 BLE 特征 6A500004 Notify）。
 * 板端执行 ifconfig 获取 eth0 / wlan0 的 IPv4 地址。
 * 无地址 / 接口不存在 / 字段缺失时，统一显示 "0.0.0.0"。
 */
@Serializable
data class BoardIpInfo(
    @SerialName("ver") val ver: Int = 1,
    @SerialName("ts") val ts: Long = 0L,
    @SerialName("eth0") val eth0: String = "0.0.0.0",
    @SerialName("wlan0") val wlan0: String = "0.0.0.0",
    @SerialName("status") val status: String = "OK"
)
