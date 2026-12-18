package com.example.carhud.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.example.carhud.model.BoardIpInfo
import com.example.carhud.model.CarData
import com.example.carhud.repository.CarRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * 核心 BLE 客户端管理器。V1.5：
 * 1. 数据特征 6A500002（READ+NOTIFY）收 OBD 车况 JSON。
 * 2. 命令特征 6A500003（WRITE）发查询命令 {"ver":1,"cmd":"get_ip"}。
 * 3. IP 应答特征 6A500004（READ+NOTIFY）收板端 IPv4 JSON。
 * 4. 连接就绪（CCCD 全部订阅完成）后自动查询一次板端 IP；断开时复位为 0.0.0.0。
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

    // 板端 IP 查询相关特征（可选，旧板端可能不存在）
    private var commandCharacteristic: BluetoothGattCharacteristic? = null
    private var ipNotifyCharacteristic: BluetoothGattCharacteristic? = null
    private var subscribedIpNotify = false

    // 手动刷新板端 IP 的结果回调（等待应答，超时则回调 false）
    private var pendingIpRequest: ((Boolean) -> Unit)? = null
    private val ipRequestTimeoutRunnable = Runnable {
        Log.w(tag, "板端 IP 查询响应超时 (${BleConstants.IP_REQUEST_TIMEOUT_MS}ms)")
        val cb = pendingIpRequest
        pendingIpRequest = null
        cb?.invoke(false)
    }

    // JSON 解析器：忽略未知字段 + 将 null 转换为默认值
    private val jsonParser = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    // ── 扫描回调 ─────────────────────────────────────────────

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult?) {
            result?.device?.let { device ->
                val deviceName = result.scanRecord?.deviceName ?: device.name
                val targetName = CarRepository.targetDeviceName.value
                Log.d(tag, "发现蓝牙设备: $deviceName | 地址: ${device.address}")

                // 如果用户配置了目标名，精确匹配；若留空则接受所有设备（后续靠 UUID 验证）
                if (targetName.isBlank() || deviceName == targetName) {
                    Log.i(tag, "锁定候选设备: $deviceName。停止扫描并建立连接...")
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

    // ── GATT 回调（包含 UUID 二次验证 & 串行订阅） ──────────────

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt?, status: Int, newState: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.w(tag, "GATT 连接异常，状态码: $status")
                gatt?.close()
                bluetoothGatt = null
                clearConnectionRefs()
                if (!isUserDisconnect) {
                    CarRepository.updateConnectionState(BleConnectionState.DISCONNECTED)
                    triggerReconnect()
                }
                return
            }

            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    Log.i(tag, "GATT 物理通道已建立，请求 MTU 协商...")
                    reconnectAttempt = 0
                    CarRepository.updateConnectionState(BleConnectionState.DISCOVERING)
                    bluetoothGatt?.requestMtu(512)
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    Log.e(tag, "GATT 连接已断开")
                    gatt?.close()
                    bluetoothGatt = null
                    clearConnectionRefs()
                    CarRepository.updateConnectionState(BleConnectionState.DISCONNECTED)
                    if (!isUserDisconnect) triggerReconnect()
                }
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt?, mtu: Int, status: Int) {
            Log.d(tag, "MTU 协商完成: $mtu")
            bluetoothGatt?.discoverServices()
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt?, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.e(tag, "GATT 服务探索失败，状态: $status")
                disconnect()
                return
            }
            Log.i(tag, "GATT 服务探索成功，校验 UUID...")
            val service = gatt?.getService(BleConstants.SERVICE_UUID)
            if (service == null) {
                Log.e(tag, "服务 UUID 不匹配，放弃此设备")
                disconnect()
                return
            }
            val dataCharacteristic = service.getCharacteristic(BleConstants.CHARACTERISTIC_UUID)
            if (dataCharacteristic == null) {
                Log.e(tag, "特征 UUID 不匹配，放弃此设备")
                disconnect()
                return
            }

            // 可选特征：命令写入特征 & 板端 IP 应答特征（旧板端可能没有，不阻断连接）
            commandCharacteristic = service.getCharacteristic(BleConstants.COMMAND_CHARACTERISTIC_UUID)
            ipNotifyCharacteristic = service.getCharacteristic(BleConstants.IP_INFO_CHARACTERISTIC_UUID)
            subscribedIpNotify = false
            Log.i(tag, "UUID 校验通过！命令特征=${commandCharacteristic != null} | IP特征=${ipNotifyCharacteristic != null}，启用 Notify...")

            if (!subscribeNotify(gatt, dataCharacteristic)) {
                Log.e(tag, "数据特征 CCCD 订阅失败")
                disconnect()
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.e(tag, "CCCD 写入失败，状态: $status")
                disconnect()
                return
            }
            when (descriptor.characteristic.uuid) {
                BleConstants.CHARACTERISTIC_UUID -> {
                    // 数据特征订阅成功 → 若存在 IP 应答特征，继续串行订阅它
                    val ipChar = ipNotifyCharacteristic
                    if (ipChar != null && !subscribedIpNotify) {
                        if (subscribeNotify(gatt, ipChar)) {
                            subscribedIpNotify = true
                            Log.i(tag, "正在订阅板端 IP 特征 (6A500004)...")
                            return
                        }
                        Log.w(tag, "板端 IP 特征 CCCD 订阅失败，跳过（IP 卡片将显示 0.0.0.0）")
                    }
                    finishConnect()
                }
                BleConstants.IP_INFO_CHARACTERISTIC_UUID -> finishConnect()
                else -> finishConnect()
            }
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            Log.d(tag, "命令特征写入回调: ${characteristic.uuid} status=$status")
            // 命令写失败时（非超时），立即回调刷新失败
            if (characteristic.uuid == BleConstants.COMMAND_CHARACTERISTIC_UUID && status != BluetoothGatt.GATT_SUCCESS) {
                resolvePendingIpRequest(false)
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(gatt: BluetoothGatt?, characteristic: BluetoothGattCharacteristic?) {
            characteristic?.let { handleCharacteristicData(it.uuid, it.value) }
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            handleCharacteristicData(characteristic.uuid, value)
        }
    }

    // ── 公共：开始扫描 ──────────────────────────────────────

    fun startScan() {
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            Log.e(tag, "蓝牙未开启或适配器不可用")
            return
        }
        if (isScanning) return

        isUserDisconnect = false
        Log.i(tag, "=== 启动智能 BLE 连接流程 ===")

        // ★ 第一阶段：检查已配对设备，只挑名称匹配的
        val targetName = CarRepository.targetDeviceName.value
        val bondedDevices = adapter.bondedDevices
        if (bondedDevices.isNotEmpty() && targetName.isNotBlank()) {
            val match = bondedDevices.firstOrNull { it.name == targetName }
            if (match != null) {
                Log.i(tag, "已配对设备中名称匹配: ${match.name}，直接尝试连接...")
                CarRepository.updateConnectionState(BleConnectionState.SCANNING)
                connectToDevice(match)
                return
            }
            Log.i(tag, "已配对设备中无名称匹配，进入 BLE 扫描...")
        }

        // ★ 第二阶段：BLE 扫描
        startLeScan()
    }

    private fun startLeScan() {
        val adapter = bluetoothAdapter ?: return
        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            Log.e(tag, "未找到 BluetoothLeScanner")
            CarRepository.updateConnectionState(BleConnectionState.DISCONNECTED)
            return
        }

        val targetName = CarRepository.targetDeviceName.value
        Log.i(tag, "开启 BLE 扫描 (目标设备名: \"${targetName.ifBlank { "(未设置，全扫描模式)" }}\")...")
        CarRepository.updateConnectionState(BleConnectionState.SCANNING)

        val filters = if (targetName.isNotBlank()) {
            listOf(ScanFilter.Builder().setDeviceName(targetName).build())
        } else {
            emptyList() // 全扫描模式，不过滤名称
        }

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        isScanning = true
        scanner.startScan(filters.ifEmpty { null }, settings, scanCallback)

        mainHandler.postDelayed({
            if (isScanning && bluetoothGatt == null) {
                Log.w(tag, "扫描超时 (${BleConstants.SCAN_TIMEOUT_MS}ms)，未找到目标设备")
                stopScan()
                CarRepository.updateConnectionState(BleConnectionState.DISCONNECTED)
                triggerReconnect()
            }
        }, BleConstants.SCAN_TIMEOUT_MS)
    }

    fun stopScan() {
        if (!isScanning) return
        Log.i(tag, "停止 BLE 扫描")
        isScanning = false
        bluetoothAdapter?.bluetoothLeScanner?.stopScan(scanCallback)
        mainHandler.removeCallbacksAndMessages(null)
    }

    private fun connectToDevice(device: BluetoothDevice) {
        Log.i(tag, "发起 GATT 连接: ${device.name} (${device.address})")
        CarRepository.updateConnectionState(BleConnectionState.CONNECTING)
        bluetoothGatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    /**
     * 使能指定特征的 Notify（本地 + 写 CCCD 0x2902）。
     * 写入发起成功返回 true，真正的完成结果在 onDescriptorWrite 回调中。
     */
    private fun subscribeNotify(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic): Boolean {
        if (!gatt.setCharacteristicNotification(characteristic, true)) {
            Log.w(tag, "setCharacteristicNotification 失败: ${characteristic.uuid}")
            return false
        }
        val descriptor = characteristic.getDescriptor(BleConstants.CCCD_UUID)
        if (descriptor == null) {
            Log.w(tag, "特征 ${characteristic.uuid} 缺少 CCCD 描述符 0x2902")
            return false
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val ok = gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
            Log.i(tag, "向特征 ${characteristic.uuid} 的 CCCD 写入 ENABLE_NOTIFICATION: $ok")
            ok
        } else {
            @Suppress("DEPRECATION")
            run {
                descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                val ok = gatt.writeDescriptor(descriptor)
                Log.i(tag, "向特征 ${characteristic.uuid} 的 CCCD 写入 ENABLE_NOTIFICATION: $ok")
                ok
            }
        }
    }

    /** 全部 CCCD 订阅完成：置 CONNECTED 并自动查询一次板端 IP */
    private fun finishConnect() {
        Log.i(tag, "Notify CCCD 订阅完成！连接就绪 ✔")
        CarRepository.updateConnectionState(BleConnectionState.CONNECTED)
        if (!requestBoardIp()) {
            Log.w(tag, "自动查询板端 IP 未发出（板端可能未实现命令特征 6A500003）")
        }
    }

    /**
     * ★ 向板端发送 IP 查询命令（写入命令特征 6A500003）。
     * 返回是否成功发起写入；未连接或板端无命令特征时返回 false。
     */
    fun requestBoardIp(): Boolean {
        val gatt = bluetoothGatt
        if (gatt == null) {
            Log.w(tag, "requestBoardIp: 尚未连接 GATT")
            return false
        }
        val cmdChar = commandCharacteristic
        if (cmdChar == null) {
            Log.w(tag, "requestBoardIp: 板端未提供命令特征 (6A500003)")
            return false
        }
        val payload = BleConstants.CMD_GET_IP.toByteArray(Charsets.UTF_8)
        return try {
            val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(cmdChar, payload, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run {
                    cmdChar.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                    cmdChar.value = payload
                    gatt.writeCharacteristic(cmdChar)
                }
            }
            Log.i(tag, "发送 get_ip 查询命令: ${String(payload)} | 写入${if (ok) "成功" else "失败"}")
            ok
        } catch (e: Exception) {
            Log.e(tag, "发送 get_ip 命令异常: ${e.message}")
            false
        }
    }

    /**
     * ★ 手动刷新板端 IP（带结果回调）：
     * 发送 get_ip 命令后等待板端 Notify 应答；收到应答回调 true，
     * 超时（IP_REQUEST_TIMEOUT_MS）或未连接/板端不支持时回调 false。
     * 回调保证在主线程触发。
     */
    fun requestBoardIpAsync(onResult: (Boolean) -> Unit) {
        if (!requestBoardIp()) {
            onResult(false)
            return
        }
        // 若上一次刷新还没结束，直接用本次回调覆盖（重置超时计时）
        pendingIpRequest = onResult
        mainHandler.removeCallbacks(ipRequestTimeoutRunnable)
        mainHandler.postDelayed(ipRequestTimeoutRunnable, BleConstants.IP_REQUEST_TIMEOUT_MS)
    }

    /** 解决挂起的 IP 刷新回调（线程安全：统一 post 到主线程） */
    private fun resolvePendingIpRequest(success: Boolean) {
        mainHandler.post {
            mainHandler.removeCallbacks(ipRequestTimeoutRunnable)
            val cb = pendingIpRequest
            pendingIpRequest = null
            cb?.invoke(success)
        }
    }

    /** 按特征 UUID 分发接收到的数据 */
    private fun handleCharacteristicData(charUuid: UUID, rawData: ByteArray) {
        try {
            val jsonString = String(rawData, Charsets.UTF_8)
            when (charUuid) {
                BleConstants.CHARACTERISTIC_UUID -> {
                    Log.d(tag, "接收车况报文: $jsonString")
                    CarRepository.updateCarData(jsonParser.decodeFromString<CarData>(jsonString))
                }
                BleConstants.IP_INFO_CHARACTERISTIC_UUID -> {
                    Log.d(tag, "接收板端 IP 报文: $jsonString")
                    CarRepository.updateBoardIpInfo(jsonParser.decodeFromString<BoardIpInfo>(jsonString))
                    resolvePendingIpRequest(true) // 收到应答，通知手动刷新成功
                }
                else -> Log.w(tag, "忽略未知特征数据: $charUuid")
            }
        } catch (e: Exception) {
            Log.e(tag, "JSON 解析失败: ${e.message}")
        }
    }

    /** 清理连接相关引用并复位板端 IP 显示 */
    private fun clearConnectionRefs() {
        commandCharacteristic = null
        ipNotifyCharacteristic = null
        subscribedIpNotify = false
        resolvePendingIpRequest(false) // 断开时若有挂起的刷新，回调失败
        CarRepository.resetBoardIpInfo()
    }

    fun disconnect() {
        Log.i(tag, "用户主动断开 BLE")
        isUserDisconnect = true
        stopScan()
        bluetoothGatt?.disconnect()
        bluetoothGatt?.close()
        bluetoothGatt = null
        clearConnectionRefs()
        CarRepository.updateConnectionState(BleConnectionState.DISCONNECTED)
    }

    private fun triggerReconnect() {
        if (isUserDisconnect) return
        reconnectAttempt++
        val delaySec = when (reconnectAttempt) {
            1 -> 1; 2 -> 2; 3 -> 4; 4 -> 8; else -> 10
        }
        Log.w(tag, "${delaySec}s 后第 ${reconnectAttempt} 次重连...")
        coroutineScope.launch {
            delay(delaySec * 1000L)
            if (!isUserDisconnect && bluetoothGatt == null) startScan()
        }
    }
}
