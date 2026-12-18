package com.example.carhud.repository

import android.content.Context
import com.example.carhud.ble.BleConnectionState
import com.example.carhud.model.BoardIpInfo
import com.example.carhud.model.CarData
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 全局共享的汽车数据及样式设置仓（线程安全单例）。
 * V1.3: 新增可配置的 BLE 目标设备名（targetDeviceName），支持持久化。
 */
object CarRepository {

    private const val PREFS_NAME = "carhud_persistent_settings"
    private var sharedPrefs: android.content.SharedPreferences? = null

    // 1. OBD 采集数据流
    private val _carData = MutableStateFlow(CarData())
    val carData: StateFlow<CarData> = _carData.asStateFlow()

    // 2. BLE 连接状态流
    private val _connectionState = MutableStateFlow(BleConnectionState.DISCONNECTED)
    val connectionState: StateFlow<BleConnectionState> = _connectionState.asStateFlow()

    // 3. 模拟测试 (Mock Data) 开关状态
    private val _isMockModeState = MutableStateFlow(false)
    val isMockMode: StateFlow<Boolean> = _isMockModeState.asStateFlow()

    // 4. UI 样式属性
    private val _overlayTransparency = MutableStateFlow(0.85f)
    val overlayTransparency: StateFlow<Float> = _overlayTransparency.asStateFlow()

    private val _fontSizeMultiplier = MutableStateFlow(1.0f)
    val fontSizeMultiplier: StateFlow<Float> = _fontSizeMultiplier.asStateFlow()

    private val _isOverlayLocked = MutableStateFlow(false)
    val isOverlayLocked: StateFlow<Boolean> = _isOverlayLocked.asStateFlow()

    private val _isNightMode = MutableStateFlow(true)
    val isNightMode: StateFlow<Boolean> = _isNightMode.asStateFlow()

    // 5. ★ 用户可配置的目标 BLE 设备名（默认 "CarHUD"，支持持久化）
    private val _targetDeviceName = MutableStateFlow("CarHUD")
    val targetDeviceName: StateFlow<String> = _targetDeviceName.asStateFlow()

    // 6. ★ 板端 IPv4 信息（来自 BLE 特征 6A500004 Notify，未获取时显示 0.0.0.0）
    private val _boardIpInfo = MutableStateFlow(BoardIpInfo())
    val boardIpInfo: StateFlow<BoardIpInfo> = _boardIpInfo.asStateFlow()

    /**
     * 初始化仓库。从 SharedPreferences 恢复全部 UI 及连接配置。
     */
    fun init(context: Context) {
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        sharedPrefs = sp

        _overlayTransparency.value = sp.getFloat("transparency", 0.85f)
        _fontSizeMultiplier.value   = sp.getFloat("font_multiplier", 1.0f).coerceIn(0.5f, 2.5f)
        _isOverlayLocked.value      = sp.getBoolean("overlay_locked", false)
        _isNightMode.value          = sp.getBoolean("night_mode", true)
        _isMockModeState.value      = sp.getBoolean("mock_mode", false)
        _targetDeviceName.value     = sp.getString("ble_device_name", "CarHUD") ?: "CarHUD"
    }

    // ── 数据修改 ──

    fun updateCarData(data: CarData) {
        _carData.value = data
    }

    fun updateConnectionState(state: BleConnectionState) {
        _connectionState.value = state
    }

    fun setMockMode(enabled: Boolean) {
        _isMockModeState.value = enabled
        sharedPrefs?.edit()?.putBoolean("mock_mode", enabled)?.apply()
    }

    fun updateTransparency(value: Float) {
        val v = value.coerceIn(0.2f, 1.0f)
        _overlayTransparency.value = v
        sharedPrefs?.edit()?.putFloat("transparency", v)?.apply()
    }

    fun updateFontSizeMultiplier(value: Float) {
        val v = value.coerceIn(0.5f, 2.5f)
        _fontSizeMultiplier.value = v
        sharedPrefs?.edit()?.putFloat("font_multiplier", v)?.apply()
    }

    fun updateOverlayLock(locked: Boolean) {
        _isOverlayLocked.value = locked
        sharedPrefs?.edit()?.putBoolean("overlay_locked", locked)?.apply()
    }

    fun updateNightMode(night: Boolean) {
        _isNightMode.value = night
        sharedPrefs?.edit()?.putBoolean("night_mode", night)?.apply()
    }

    /** ★ 更新并持久化目标 BLE 设备名 */
    fun updateTargetDeviceName(name: String) {
        val trimmed = name.trim()
        if (trimmed.isNotEmpty()) {
            _targetDeviceName.value = trimmed
            sharedPrefs?.edit()?.putString("ble_device_name", trimmed)?.apply()
        }
    }

    /** ★ 更新板端 IP 信息（空白字段统一规整为 0.0.0.0） */
    fun updateBoardIpInfo(info: BoardIpInfo) {
        _boardIpInfo.value = info.copy(
            eth0 = info.eth0.ifBlank { "0.0.0.0" },
            wlan0 = info.wlan0.ifBlank { "0.0.0.0" }
        )
    }

    /** ★ 断开连接后复位板端 IP 显示 */
    fun resetBoardIpInfo() {
        _boardIpInfo.value = BoardIpInfo()
    }
}
