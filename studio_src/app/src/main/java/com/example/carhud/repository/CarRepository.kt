package com.example.carhud.repository

import android.content.Context
import com.example.carhud.ble.BleConnectionState
import com.example.carhud.model.CarData
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 全局共享的汽车数据及样式设置仓（采用线程安全的单例设计）。
 * V1.2.2:
 * 1. 使用 SharedPreferences 实现所有设置项（夜间模式、透明度、字体大小、模拟开关等）的本地持久化。
 * 2. 扩宽字体缩放比例 (Font Multiplier) 调高上限，改为 0.5f ~ 2.5f，确保分屏/宽屏或小窗状态下都能有极致的信息利用率。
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

    // 3. 模拟测试 (Mock Data) 开关状态 （支持持久化）
    private val _isMockModeState = MutableStateFlow(false)
    val isMockMode: StateFlow<Boolean> = _isMockModeState.asStateFlow()

    // 4. UI 悬浮窗样式定制属性（支持持久化）
    private val _overlayTransparency = MutableStateFlow(0.85f)
    val overlayTransparency: StateFlow<Float> = _overlayTransparency.asStateFlow()

    private val _fontSizeMultiplier = MutableStateFlow(1.0f)
    val fontSizeMultiplier: StateFlow<Float> = _fontSizeMultiplier.asStateFlow()

    private val _isOverlayLocked = MutableStateFlow(false)
    val isOverlayLocked: StateFlow<Boolean> = _isOverlayLocked.asStateFlow()

    private val _isNightMode = MutableStateFlow(true)
    val isNightMode: StateFlow<Boolean> = _isNightMode.asStateFlow()

    /**
     * 初始化仓库方法。应当在 MainActivity.onCreate 之前调用，
     * 自动从 SharedPreferences 加载上次运行时的个性化样式，确保参数重加载！
     */
    fun init(context: Context) {
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        sharedPrefs = sp

        _overlayTransparency.value = sp.getFloat("transparency", 0.85f)
        // 支持 0.5f - 2.5f 的宽广可调空间
        _fontSizeMultiplier.value = sp.getFloat("font_multiplier", 1.0f).coerceIn(0.5f, 2.5f)
        _isOverlayLocked.value = sp.getBoolean("overlay_locked", false)
        _isNightMode.value = sp.getBoolean("night_mode", true)
        _isMockModeState.value = sp.getBoolean("mock_mode", false)
    }

    // 数据及状态修改公共事件，每次 set 自动保存至本地闪存，达到持久常驻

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
        val coerced = value.coerceIn(0.2f, 1.0f)
        _overlayTransparency.value = coerced
        sharedPrefs?.edit()?.putFloat("transparency", coerced)?.apply()
    }

    fun updateFontSizeMultiplier(value: Float) {
        val coerced = value.coerceIn(0.5f, 2.5f) // 扩展可调空间
        _fontSizeMultiplier.value = coerced
        sharedPrefs?.edit()?.putFloat("font_multiplier", coerced)?.apply()
    }

    fun updateOverlayLock(locked: Boolean) {
        _isOverlayLocked.value = locked
        sharedPrefs?.edit()?.putBoolean("overlay_locked", locked)?.apply()
    }

    fun updateNightMode(nightMode: Boolean) {
        _isNightMode.value = nightMode
        sharedPrefs?.edit()?.putBoolean("night_mode", nightMode)?.apply()
    }
}
