package com.example.carhud.ble

import java.util.UUID

/**
 * 存储所有 BLE 通信、GATT Services 和 Characteristic 相关的常量定义，规避代码硬编码问题。
 */
object BleConstants {
    // 匹配的设备广播名称
    const val TARGET_DEVICE_NAME = "CarHUD"

    // 基础主服务 UUID
    val SERVICE_UUID: UUID = UUID.fromString("6A500001-87F4-4A7D-9C52-123456789001")

    // 读和 Notify 使用的特征 UUID
    val CHARACTERISTIC_UUID: UUID = UUID.fromString("6A500002-87F4-4A7D-9C52-123456789001")

    // Client Characteristic Configuration Descriptor (CCCD) 的标准 UUID (2902)
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    // 扫描超时时间（毫秒）
    const val SCAN_TIMEOUT_MS = 15000L
}

/**
 * 详细定义 BLE 客户端的状态机
 */
enum class BleConnectionState {
    DISCONNECTED,  // 未连接/断开
    SCANNING,      // 正在扫描搜索 Windows 主机广播的 CarHUD BLE 设备
    CONNECTING,    // 查找到设备，正在握手建立 BLE GATT 连接
    DISCOVERING,   // 已连接，正在发现服务与特征值描述符
    CONNECTED      // 服务开启 & 特征值 Notify CCCD 已经使能成功，进行实时传输中
}
