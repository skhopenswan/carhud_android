package com.example.carhud.ble

import java.util.UUID

/**
 * 存储 BLE GATT Services 和 Characteristic 的全局 UUID 常量。
 * V1.5: 新增 命令特征(6A500003, WRITE) 与 板端IP应答特征(6A500004, READ+NOTIFY)。
 */
object BleConstants {
    // 默认设备名（仅作默认值）
    const val DEFAULT_DEVICE_NAME = "CarHUD"

    // 主服务 UUID
    val SERVICE_UUID: UUID = UUID.fromString("6A500001-87F4-4A7D-9C52-123456789001")

    // 车况数据特征（READ + NOTIFY）：OBD 数据流
    val CHARACTERISTIC_UUID: UUID = UUID.fromString("6A500002-87F4-4A7D-9C52-123456789001")

    // 命令写入特征（WRITE，带应答）：手机 → 板端查询命令
    val COMMAND_CHARACTERISTIC_UUID: UUID = UUID.fromString("6A500003-87F4-4A7D-9C52-123456789001")

    // 板端 IP 应答特征（READ + NOTIFY，带 CCCD）：板端 → 手机 IPv4 信息
    val IP_INFO_CHARACTERISTIC_UUID: UUID = UUID.fromString("6A500004-87F4-4A7D-9C52-123456789001")

    // CCCD 描述符标准 UUID (2902)
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    // 扫描超时（毫秒）
    const val SCAN_TIMEOUT_MS = 15000L

    // 板端 IP 查询命令（UTF-8 JSON）
    const val CMD_GET_IP = """{"ver":1,"cmd":"get_ip"}"""

    // 手动刷新板端 IP 的应答超时（毫秒）
    const val IP_REQUEST_TIMEOUT_MS = 2000L
}

/**
 * BLE 客户端连接状态机
 */
enum class BleConnectionState {
    DISCONNECTED,  // 未连接/断开
    SCANNING,      // 正在扫描搜索板端/BLE 设备
    CONNECTING,    // 查找到设备，正在握手建立 BLE GATT 连接
    DISCOVERING,   // 已连接，正在发现服务与特征值描述符
    CONNECTED      // 服务开启 & Notify CCCD 使能成功，实时传输中
}
