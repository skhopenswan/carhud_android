package com.example.carhud.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.example.carhud.model.CarData
import com.example.carhud.repository.CarRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

/**
 * 核心 BLE 客户端管理器。负责：
 * 1. 扫描名称为 "CarHUD" 的设备
 * 2. 建立 GATT 连接并请求合理 MTU
 * 3. 订阅 Notify 接收实时 JSON 并交给 Repository
 * 4. 自动实现阶梯递增延时重连机制 (1s -> 2s -> 4s -> 8s -> 10s...)
 */
@SuppressLint("MissingPermission")
class BleManager(private val context: Context) {

    private val tag = "BleManager"

    private val bluetoothAdapter: BluetoothAdapter? by lazy {
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager
        manager?.adapter
    }

    private var bluetoothGatt: BluetoothGatt? = null
    private var isScanning = false
    private var reconnectAttempt = 0
    private var isUserDisconnect = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val coroutineScope = CoroutineScope(Dispatchers.Default)

    // JSON 解析器，采用非严格模式兼容多余未知字段
    private val jsonParser = Json {
        ignoreUnknownKeys = true
    }

    // 扫描回调
    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult?) {
            result?.device?.let { device ->
                val deviceName = result.scanRecord?.deviceName ?: device.name
                Log.d(tag, "发现蓝牙设备: $deviceName | 地址: ${device.address}")
                if (deviceName == BleConstants.TARGET_DEVICE_NAME) {
                    Log.i(tag, "已锁定 CarHUD 蓝牙发送端，开始停止扫描并建立连接...")
                    stopScan()
                    connectToDevice(device)
                }
            }
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>?) {
            results?.forEach { onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, it) }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.e(tag, "BLE 扫描失败，错误代码: $errorCode")
            CarRepository.updateConnectionState(BleConnectionState.DISCONNECTED)
            triggerReconnect()
        }
    }

    // GATT 协议连接及通信回调
    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt?, status: Int, newState: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.w(tag, "GATT 连接断连或异常，状态码: $status. 开启重连.")
                gatt?.close()
                bluetoothGatt = null
                if (!isUserDisconnect) {
                    CarRepository.updateConnectionState(BleConnectionState.DISCONNECTED)
                    triggerReconnect()
                }
                return
            }

            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    Log.i(tag, "GATT 已建立物理通道连接，接着请求 MTU 以容纳完整 JSON 字符串...")
                    reconnectAttempt = 0 // 重置重连次数
                    CarRepository.updateConnectionState(BleConnectionState.DISCOVERING)
                    // 请求 MTU = 512 (防止大字符串在默认 23字节 被截断，Android支持最大达517)
                    bluetoothGatt?.requestMtu(512)
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    Log.e(tag, "GATT 报告连接已断开")
                    gatt?.close()
                    bluetoothGatt = null
                    CarRepository.updateConnectionState(BleConnectionState.DISCONNECTED)
                    if (!isUserDisconnect) {
                        triggerReconnect()
                    }
                }
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt?, mtu: Int, status: Int) {
            Log.d(tag, "MTU 修改完成，当前 MTU 值为: $mtu | 状态: $status")
            // 请求 MTU 成功或失败后，都继续寻找服务
            bluetoothGatt?.discoverServices()
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt?, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                Log.i(tag, "GATT 服务探索成功，开始寻找目标特征...")
                val service = gatt?.getService(BleConstants.SERVICE_UUID)
                if (service != null) {
                    val characteristic = service.getCharacteristic(BleConstants.CHARACTERISTIC_UUID)
                    if (characteristic != null) {
                        Log.i(tag, "找到特征: ${characteristic.uuid}，开始使其能 Notify 通知...")
                        enableNotification(gatt, characteristic)
                    } else {
                        Log.e(tag, "严重错误: 未发现服务中匹配的特征值 UUID: ${BleConstants.CHARACTERISTIC_UUID}")
                        disconnect()
                    }
                } else {
                    Log.e(tag, "严重错误: 未发现指定的 Service UUID: ${BleConstants.SERVICE_UUID}")
                    disconnect()
                }
            } else {
                Log.e(tag, "探索 GATT 服务协议异常，状态码: $status")
                disconnect()
            }
        }

        // Android 13 以前版本的传统回调
        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(gatt: BluetoothGatt?, characteristic: BluetoothGattCharacteristic?) {
            characteristic?.let { handleCharacteristicData(it.value) }
        }

        // Android 13 引入的更安全的重载回调
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            handleCharacteristicData(value)
        }
    }

    /**
     * 开始扫描 CarHUD 广播设备
     */
    fun startScan() {
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            Log.e(tag, "开启扫描失败: 蓝牙适配器未就绪或未开启！")
            return
        }

        if (isScanning) return

        isUserDisconnect = false
        Log.i(tag, "开启 BLE 扫描寻主中...")
        CarRepository.updateConnectionState(BleConnectionState.SCANNING)

        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            Log.e(tag, "未找到有效的 BluetoothLeScanner")
            CarRepository.updateConnectionState(BleConnectionState.DISCONNECTED)
            return
        }

        // 构建扫描过滤器 (只捕获名称为 "CarHUD" 的设备)
        val filter = ScanFilter.Builder()
            .setDeviceName(BleConstants.TARGET_DEVICE_NAME)
            .build()

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        isScanning = true
        scanner.startScan(listOf(filter), settings, scanCallback)

        // 设定扫描超时器，超时未发现则过 5s 自动重新扫描或按级迭代重连
        mainHandler.postDelayed({
            if (isScanning && bluetoothGatt == null) {
                Log.w(tag, "扫描超时结束，仍未寻找到目标 CarHUD。")
                stopScan()
                CarRepository.updateConnectionState(BleConnectionState.DISCONNECTED)
                triggerReconnect()
            }
        }, BleConstants.SCAN_TIMEOUT_MS)
    }

    /**
     * 停止扫描
     */
    fun stopScan() {
        if (!isScanning) return
        Log.i(tag, "关闭 BLE 扫描.")
        isScanning = false
        bluetoothAdapter?.bluetoothLeScanner?.stopScan(scanCallback)
        mainHandler.removeCallbacksAndMessages(null)
    }

    /**
     * 连接至已发现的 BLE 外设
     */
    private fun connectToDevice(device: BluetoothDevice) {
        Log.i(tag, "开始发起连接. 设备物理地址: ${device.address}")
        CarRepository.updateConnectionState(BleConnectionState.CONNECTING)
        // 使用 AUTO CONNECT = false，以保证断线重连由我们自主接管实现
        bluetoothGatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    /**
     * 写入使能 Notify 通知
     */
    private fun enableNotification(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
        // 1. 本地使能
        gatt.setCharacteristicNotification(characteristic, true)

        // 2. 将使能状态写入蓝牙模组特征描述符中 (CCCD 0x2902)
        val descriptor = characteristic.getDescriptor(BleConstants.CCCD_UUID)
        if (descriptor != null) {
            descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            gatt.writeDescriptor(descriptor)
            Log.i(tag, "本地 Notify 使能就绪，向 CCCD 写入 ENABLE_NOTIFICATION 成功！")
            // 链路打通
            CarRepository.updateConnectionState(BleConnectionState.CONNECTED)
        } else {
            Log.e(tag, "无法获取特征通知所必需的 CCCD 描述符 0x2902！")
        }
    }

    /**
     * 处理特征接收的数据
     */
    private fun handleCharacteristicData(rawData: ByteArray) {
        try {
            val jsonString = String(rawData, Charsets.UTF_8)
            Log.d(tag, "接收原始报文: $jsonString")
            val carData = jsonParser.decodeFromString<CarData>(jsonString)
            // 更新共享仓库
            CarRepository.updateCarData(carData)
        } catch (e: Exception) {
            Log.e(tag, "解析 JSON 帧数据失败! 异常: ${e.message}")
        }
    }

    /**
     * 用户主动断开连接
     */
    fun disconnect() {
        Log.i(tag, "用户选择主动断开 BLE。")
        isUserDisconnect = true
        stopScan()
        bluetoothGatt?.disconnect()
        bluetoothGatt?.close()
        bluetoothGatt = null
        CarRepository.updateConnectionState(BleConnectionState.DISCONNECTED)
    }

    /**
     * 自动指数退避重连算法：1s -> 2s -> 4s -> 8s -> 10s... 
     */
    private fun triggerReconnect() {
        if (isUserDisconnect) return

        reconnectAttempt++
        // 最大等待重连秒数封顶为 10s
        val delaySec = when (reconnectAttempt) {
            1 -> 1
            2 -> 2
            3 -> 4
            4 -> 8
            else -> 10
        }

        Log.w(tag, "准备于 ${delaySec}秒 后，发起第 ${reconnectAttempt}次 的自动重新扫描连接...")
        coroutineScope.launch {
            delay(delaySec * 1000L)
            if (!isUserDisconnect && bluetoothGatt == null) {
                startScan()
            }
        }
    }
}
