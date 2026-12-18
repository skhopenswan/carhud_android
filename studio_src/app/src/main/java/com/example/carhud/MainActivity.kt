package com.example.carhud

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import com.example.carhud.ble.BleConnectionState
import com.example.carhud.ble.BleManager
import com.example.carhud.model.CarData
import com.example.carhud.repository.CarRepository
import com.example.carhud.service.FloatingService
import com.example.carhud.ui.OverlayView
import com.example.carhud.ui.theme.CarHUDTheme
import kotlinx.coroutines.delay
import kotlin.random.Random

class MainActivity : ComponentActivity() {

    private var bleManager: BleManager? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CarRepository.init(this)
        enableEdgeToEdge()

        // ★ BLE 管理器在 Activity 生命周期中创建，不依赖悬浮窗
        bleManager = BleManager(this)

        setContent {
            CarHUDTheme {
                BackHandler { moveTaskToBack(true) }

                MainControlScreen(
                    onStartBle = { bleManager?.startScan() },
                    onStopBle = { bleManager?.disconnect() },
                    onRefreshIp = { cb ->
                        val bm = bleManager
                        if (bm != null) bm.requestBoardIpAsync(cb) else cb(false)
                    },
                    onStartHud = { startFloatingHUDService() },
                    onStopHud = { stopFloatingHUDService() },
                    checkOverlayPermission = { Settings.canDrawOverlays(this) },
                    requestOverlayPermission = { requestOverlayPermission() }
                )
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        bleManager?.disconnect()
    }

    private fun startFloatingHUDService() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "需要授予悬浮窗置顶显示权限！", Toast.LENGTH_LONG).show()
            requestOverlayPermission()
            return
        }
        try {
            val intent = Intent(this, FloatingService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
            else startService(intent)
            Toast.makeText(this, "HUD 悬浮窗启动成功", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "悬浮窗开启失败: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun stopFloatingHUDService() {
        try {
            stopService(Intent(this, FloatingService::class.java))
            Toast.makeText(this, "HUD 悬浮窗已关闭", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "关闭悬浮窗失败: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestOverlayPermission() {
        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
    }
}

// ═══════════════════════════════════════════════════════════════════════
//  Composable UI
// ═══════════════════════════════════════════════════════════════════════

@Composable
fun MainControlScreen(
    onStartBle: () -> Unit,
    onStopBle: () -> Unit,
    onRefreshIp: ((Boolean) -> Unit) -> Unit,
    onStartHud: () -> Unit,
    onStopHud: () -> Unit,
    checkOverlayPermission: () -> Boolean,
    requestOverlayPermission: () -> Unit
) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()

    val connectionState by CarRepository.connectionState.collectAsState()
    val isMockMode by CarRepository.isMockMode.collectAsState()
    val transparency by CarRepository.overlayTransparency.collectAsState()
    val fontMultiplier by CarRepository.fontSizeMultiplier.collectAsState()
    val isNightMode by CarRepository.isNightMode.collectAsState()
    val targetDeviceName by CarRepository.targetDeviceName.collectAsState()
    val boardIp by CarRepository.boardIpInfo.collectAsState()

    var hasRequiredPermissions by remember { mutableStateOf(false) }
    var hasOverlayPermission by remember { mutableStateOf(checkOverlayPermission()) }
    var editText by remember { mutableStateOf(targetDeviceName) }
    var isNameConfirmed by remember { mutableStateOf(targetDeviceName.isNotBlank()) }

    // 同步：如果仓库中的名字变了（例如从持久化恢复），同步到编辑框
    LaunchedEffect(targetDeviceName) {
        editText = targetDeviceName
    }

    val permissionsToRequest = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results -> hasRequiredPermissions = results.values.all { it } }

    LaunchedEffect(Unit) {
        launcher.launch(permissionsToRequest.toTypedArray())
        hasOverlayPermission = checkOverlayPermission()
    }

    LaunchedEffect(isMockMode) { hasOverlayPermission = checkOverlayPermission() }

    // Mock 协程
    LaunchedEffect(isMockMode) {
        if (!isMockMode) return@LaunchedEffect
        var simSpeed = 0; var simRpm = 800; var simGear = 1
        var simBoost = -0.3f; var coolantTemp = 85
        while (true) {
            simRpm = (simRpm + Random.nextInt(-100, 150)).coerceIn(800, 6200)
            simSpeed = (simRpm / 60 + Random.nextInt(-2, 3)).coerceIn(0, 160)
            simGear = when {
                simSpeed < 15 -> 1; simSpeed < 30 -> 2; simSpeed < 48 -> 3
                simSpeed < 65 -> 4; simSpeed < 85 -> 5; else -> 6
            }
            val isAccel = Random.nextBoolean()
            val throttle = if (isAccel) Random.nextInt(15, 80).toFloat() else Random.nextInt(5, 20).toFloat()
            simBoost = if (throttle > 35) (simBoost + 0.15f).coerceIn(-0.4f, 1.45f) else (simBoost - 0.12f).coerceIn(-0.45f, 0.3f)
            coolantTemp = (coolantTemp + (if (simRpm > 3000) 1 else 0) - (if (coolantTemp > 94) 1 else 0)).coerceIn(80, 105)
            CarRepository.updateCarData(CarData(
                speed = simSpeed, rpm = simRpm, gear = simGear, throttle = throttle,
                boost = simBoost, coolant = coolantTemp,
                intakeTemp = 34 + Random.nextInt(-2, 2),
                battery = 13.8f + (Random.nextFloat() * 0.4f - 0.2f),
                engineLoad = throttle * 1.1f + Random.nextInt(0, 8),
                maf = (simRpm * 0.005f) + (simBoost * 10f),
                fuelLevel = 52.6f, timestamp = System.currentTimeMillis()
            ))
            delay(100L)
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF030712))
                .padding(innerPadding)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 14.dp, vertical = 6.dp)
                .verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 🎯 HUD
            OverlayView()
            Spacer(Modifier.height(4.dp))

            // ═══════ 蓝牙卡片 ═══════
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1F2937)),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text("BLE 目标设备名", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    Spacer(Modifier.height(4.dp))
                    Text("输入 PC 端广播名，留空则自动 UUID 匹配", fontSize = 10.sp, color = Color(0xFF9CA3AF))
                    Spacer(Modifier.height(6.dp))

                    // 输入行：确认前显示输入框+确认按钮；确认后显示已保存名+连接/断开按钮
                    if (!isNameConfirmed) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = editText,
                                onValueChange = { editText = it },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                placeholder = { Text("CarHUD", color = Color(0xFF6B7280), fontSize = 12.sp) },
                                colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color(0xFFD1D5DB),
                                    focusedBorderColor = Color(0xFF3B82F6),
                                    unfocusedBorderColor = Color(0xFF374151)
                                )
                            )
                            Button(
                                onClick = {
                                    CarRepository.updateTargetDeviceName(editText.ifBlank { "CarHUD" })
                                    isNameConfirmed = true
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3B82F6))
                            ) {
                                Text("确认", color = Color.White, fontSize = 11.sp)
                            }
                        }
                    } else {
                        // 已确认状态：显示设备名 + 修改按钮 + 连接/断开按钮
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "目标: ${targetDeviceName.ifBlank { "(UUID匹配模式)" }}",
                                color = Color(0xFF38BDF8),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            Button(
                                onClick = { isNameConfirmed = false },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF374151))
                            ) {
                                Text("修改", color = Color(0xFF9CA3AF), fontSize = 10.sp)
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    // 已确认名字后，显示连接/断开按钮
                    if (isNameConfirmed) {
                        val isConnected = connectionState == BleConnectionState.CONNECTED
                        val isConnecting = connectionState == BleConnectionState.SCANNING ||
                                connectionState == BleConnectionState.CONNECTING ||
                                connectionState == BleConnectionState.DISCOVERING
                        Button(
                            onClick = { if (isConnected || isConnecting) onStopBle() else onStartBle() },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = when {
                                    isConnecting -> Color(0xFFF59E0B)
                                    isConnected -> Color(0xFFEF4444)
                                    else -> Color(0xFF10B981)
                                }
                            )
                        ) {
                            Text(
                                when {
                                    isConnecting -> "连接中..."
                                    isConnected -> "断开连接"
                                    else -> "开始连接"
                                },
                                color = Color.White, fontSize = 13.sp
                            )
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider(color = Color(0xFF374151))
                    Spacer(Modifier.height(8.dp))

                    // 连接状态
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("连接状态", color = Color(0xFF9CA3AF), fontSize = 12.sp)
                        val (txt, clr) = when (connectionState) {
                            BleConnectionState.DISCONNECTED -> "未连接" to Color(0xFF9CA3AF)
                            BleConnectionState.SCANNING -> "扫描中..." to Color(0xFFFBBF24)
                            BleConnectionState.CONNECTING -> "连接中..." to Color(0xFF60A5FA)
                            BleConnectionState.DISCOVERING -> "校验服务..." to Color(0xFF818CF8)
                            BleConnectionState.CONNECTED -> "已连接 ✔" to Color(0xFF34D399)
                        }
                        Text(txt, fontWeight = FontWeight.Bold, color = clr, fontSize = 12.sp)
                    }

                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider(color = Color(0xFF374151))
                    Spacer(Modifier.height(8.dp))

                    // Mock
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text("模拟演示数据", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            Text("离线调试 UI 变化", fontSize = 10.sp, color = Color(0xFF9CA3AF))
                        }
                        Switch(checked = isMockMode, onCheckedChange = { CarRepository.setMockMode(it) },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color(0xFF10B981)))
                    }
                }
            }

            // ═══════ 样式卡片 ═══════
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1F2937)),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text("车载外观调整", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("夜间模式", color = Color(0xFFD1D5DB), fontSize = 12.sp)
                        Switch(checked = isNightMode, onCheckedChange = { CarRepository.updateNightMode(it) })
                    }
                    Spacer(Modifier.height(6.dp))
                    HorizontalDivider(color = Color(0xFF374151))
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("背景透明度", color = Color(0xFFD1D5DB), fontSize = 11.sp)
                        Text("%.0f%%".format(transparency * 100), color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                    Slider(value = transparency, onValueChange = { CarRepository.updateTransparency(it) }, valueRange = 0.2f..1.0f)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("字体缩放", color = Color(0xFFD1D5DB), fontSize = 11.sp)
                        Text("%.1f 倍".format(fontMultiplier), color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                    Slider(value = fontMultiplier, onValueChange = { CarRepository.updateFontSizeMultiplier(it) }, valueRange = 0.5f..2.5f)
                }
            }

            // ═══════ 悬浮窗卡片 ═══════
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1F2937)),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text("全局置顶悬浮窗", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    Text("让 HUD 浮于高德/微信之上", fontSize = 10.sp, color = Color(0xFF9CA3AF))
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onStartHud, modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981))) {
                            Text("开启悬浮", color = Color.White, fontSize = 12.sp)
                        }
                        Button(onClick = onStopHud, modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444))) {
                            Text("关闭悬浮", color = Color.White, fontSize = 12.sp)
                        }
                    }
                    if (!hasOverlayPermission) {
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { requestOverlayPermission(); hasOverlayPermission = checkOverlayPermission() },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3B82F6))) {
                            Text("前往授予悬浮窗权限", color = Color.White, fontSize = 11.sp)
                        }
                    }
                }
            }

            // ═══════ 板端IPV4卡片 ═══════
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1F2937)),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(Modifier.padding(12.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("板端IPV4", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        Button(
                            onClick = {
                                // 发送 get_ip 并等待板端应答：成功/超时都会 Toast 告知用户
                                onRefreshIp { success ->
                                    Toast.makeText(
                                        context,
                                        if (success) "IPv4刷新success"
                                        else "IPv4刷新失败（响应超时或未连接板端）",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3B82F6))
                        ) {
                            Text("刷新", color = Color.White, fontSize = 11.sp)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("eth0", color = Color(0xFF9CA3AF), fontSize = 12.sp, modifier = Modifier.width(56.dp))
                        Text(
                            boardIp.eth0,
                            color = Color(0xFF38BDF8),
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("wlan0", color = Color(0xFF9CA3AF), fontSize = 12.sp, modifier = Modifier.width(56.dp))
                        Text(
                            boardIp.wlan0,
                            color = Color(0xFF38BDF8),
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            if (!hasRequiredPermissions) {
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF3B0712))) {
                    Column(Modifier.padding(12.dp)) {
                        Text("需要授予蓝牙/通知权限！", color = Color(0xFFFECACA), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        Button(onClick = { launcher.launch(permissionsToRequest.toTypedArray()) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444))) {
                            Text("重新授予权限", color = Color.White, fontSize = 12.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
