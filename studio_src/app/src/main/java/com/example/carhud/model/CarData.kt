package com.example.carhud.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 对应 Python OBD 报文的 Kotlin 数据结构。
 * kotlinx.serialization 会将接收到的 JSON 映射为此类。
 * 原生支持多余字段忽略，保证极佳的向下兼容性。
 */
@Serializable
data class CarData(
    @SerialName("speed") val speed: Int = 0,
    @SerialName("rpm") val rpm: Int = 0,
    @SerialName("gear") val gear: Int = 0,
    @SerialName("throttle") val throttle: Float = 0.0f,
    @SerialName("boost") val boost: Float = 0.0f,
    @SerialName("coolant") val coolant: Int = 0,
    @SerialName("iat") val intakeTemp: Int = 0,
    @SerialName("battery") val battery: Float = 0.0f,
    @SerialName("engine_load") val engineLoad: Float = 0.0f,
    @SerialName("maf") val maf: Float = 0.0f,
    @SerialName("fuel_level") val fuelLevel: Float = 0.0f,
    @SerialName("ts") val timestamp: Long = 0L
)
