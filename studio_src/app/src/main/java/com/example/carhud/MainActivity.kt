package com.example.carhud

import android.Manifest
import android.annotation.SuppressLint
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import com.example.carhud.ble.BleConnectionState
import com.example.carhud.model.CarData
import com.example.carhud.repository.CarRepository
import com.example.carhud.service.FloatingService
import com.example.carhud.ui.OverlayView
import com.example.carhud.ui.theme.CarHUDTheme
import kotlinx.coroutines.delay
import kotlin.random.Random

/**
 * CarHUD 控制中心。
 * 1. 深度适配 Edge-to-Edge 边到边机制，完全移除 TopAppBar，顶端采用系统 insets 无缝沉浸。
 * 2. 覆盖 BackHandler 返回键拦截：退出时并不销毁进程，而是切后台保活（moveTaskToBack）。
 * 3. 完美整合内联 HUD 与动态参数调整，支持无缝参数持久化。
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // ★ 核心：优先拉取持久化配置
        CarRepository.init(this)

        // Android 15 边到边沉浸式支持
        enableEdgeToEdge()

        setContent {
            CarHUDTheme {
                // 拦截返回键，退到后台不销毁，保持 BLE 连接不中断
                BackHandler {
                    moveTaskToBack(true)
                }

                MainControlScreen(
                    onStartHud = { startFloatingHUDService() },
                    onStopHud = { stopFloatingHUDService() },
                    checkOverlayPermission = { Settings.canDrawOverlays(this) },
                    requestOverlayPermission = { requestOverlayPermission() }
                )
            }
        }
    }

    /**
     * 启动前台悬浮窗
     */
    private fun startFloatingHUDService() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "需要授予悬浮窗置顶显示权限！", Toast.LENGTH_LONG).show()
            requestOverlayPermission()
            return
        }
        try {
            val intent = Intent(this, FloatingService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
            Toast.makeText(this, "HUD 悬浮窗启动成功", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "悬浮窗开启失败: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * 关闭悬浮窗
     */
    private fun stopFloatingHUDService() {
        try {
            stopService(Intent(this, FloatingService::class.java))
            Toast.makeText(this, "HUD 悬浮窗已关闭", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "关闭悬浮窗失败: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestOverlayPermission() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }
}

@Composable
fun MainControlScreen(
    onStartHud: () -> Unit,
    onStopHud: () -> Unit,
    checkOverlayPermission: () -> Boolean,
    requestOverlayPermission: () -> Unit
) {
    val scrollState = rememberScrollState()

    // 监听全局业务流
    val connectionState by CarRepository.connectionState.collectAsState()
    val isMockMode by CarRepository.isMockMode.collectAsState()
    val transparency by CarRepository.overlayTransparency.collectAsState()
    val fontMultiplier by CarRepository.fontSizeMultiplier.collectAsState()
    val isNightMode by CarRepository.isNightMode.collectAsState()

    // 系统权限校验状态
    var hasRequiredPermissions by remember { mutableStateOf(false) }
    var hasOverlayPermission by remember { mutableStateOf(checkOverlayPermission()) }

    // 申请 Android 15 BLE 扫描和通知推送权限
    val permissionsToRequest = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            @Suppress("DEPRECATION")
            add(Manifest.permission.BLUETOOTH)
            @Suppress("DEPRECATION")
            add(Manifest.permission.BLUETOOTH_ADMIN)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        hasRequiredPermissions = results.values.all { it }
    }

    // 首次载入主动申请权限
    LaunchedEffect(Unit) {
        launcher.launch(permissionsToRequest.toTypedArray())
        hasOverlayPermission = checkOverlayPermission()
    }

    // 定期检测悬浮窗授权页返回的生效情况
    LaunchedEffect(isMockMode) {
        hasOverlayPermission = checkOverlayPermission()
    }

    // Activity 自带的 Mock 数据推送协程 (解决悬浮窗不开依然可预览数据)
    LaunchedEffect(isMockMode) {
        if (!isMockMode) return@LaunchedEffect

        var simSpeed = 0
        var simRpm = 800
        var simGear = 1
        var simBoost = -0.3f
        var coolantTemp = 85

        while (true) {
            simRpm = (simRpm + Random.nextInt(-100, 150)).coerceIn(800, 6200)
            simSpeed = (simRpm / 60) + Random.nextInt(-2, 3)
            simSpeed = simSpeed.coerceIn(0, 160)

            simGear = when {
                simSpeed < 15 -> 1
                simSpeed < 30 -> 2
                simSpeed < 48 -> 3
                simSpeed < 65 -> 4
                simSpeed < 85 -> 5
                else -> 6
            }

            val isAccelerating = Random.nextBoolean()
            val throttle = if (isAccelerating) Random.nextInt(15, 80).toFloat() else Random.nextInt(5, 20).toFloat()
            simBoost = if (throttle > 35) {
                (simBoost + 0.15f).coerceIn(-0.4f, 1.45f)
            } else {
                (simBoost - 0.12f).coerceIn(-0.45f, 0.3f)
            }

            coolantTemp = (coolantTemp + (if (simRpm > 3000) 1 else 0) - (if (coolantTemp > 94) 1 else 0)).coerceIn(80, 105)

            CarRepository.updateCarData(
                CarData(
                    speed = simSpeed,
                    rpm = simRpm,
                    gear = simGear,
                    throttle = throttle,
                    boost = simBoost,
                    coolant = coolantTemp,
                    intakeTemp = 34 + Random.nextInt(-2, 2),
                    battery = 13.8f + (Random.nextFloat() * 0.4f - 0.2f),
                    engineLoad = throttle * 1.1f + Random.nextInt(0, 8),
                    maf = (simRpm * 0.005f) + (simBoost * 10f),
                    fuelLevel = 52.6f,
                    timestamp = System.currentTimeMillis()
                )
            )
            delay(100L) // 10Hz 符合通信规范
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0) // 给我们完全自主的满屏边缘，去除顶栏多余占用
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF030712)) // 酷炫车载星空夜色
                .padding(innerPadding)
                // 重点：在顶端HUD区域注入状态栏 padding，避开系统指示图标同时确保顶层铺满
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 14.dp, vertical = 6.dp)
                .verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            
            // 🎯 上半屏幕：无缝置顶显示的直接 HUD 仪表
            OverlayView()

            Spacer(modifier = Modifier.height(4.dp))

            // ── 下半屏幕滑动控制面板区 ──────────────────

            // 模块 1：蓝牙连接与模拟开关
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1F2937)),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("蓝牙配对名称: CarHUD", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    Spacer(modifier = Modifier.height(4.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("连接状态", color = Color(0xFF9CA3AF), fontSize = 12.sp)
                        val (statusText, statusColor) = when (connectionState) {
                            BleConnectionState.DISCONNECTED -> "未连接 (断连)" to Color(0xFF9CA3AF)
                            BleConnectionState.SCANNING -> "正在寻找发送端..." to Color(0xFFFBBF24)
                            BleConnectionState.CONNECTING -> "正在协商中..." to Color(0xFF60A5FA)
                            BleConnectionState.DISCOVERING -> "发现服务..." to Color(0xFF818CF8)
                            BleConnectionState.CONNECTED -> "已连接优质 ✔" to Color(0xFF34D399)
                        }
                        Text(statusText, fontWeight = FontWeight.Bold, color = statusColor, fontSize = 12.sp)
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    HorizontalDivider(color = Color(0xFF374151))
                    Spacer(modifier = Modifier.height(8.dp))

                    // 模拟控制
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("开启模拟演示数据", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            Text("离线调试、预览 UI 高频变化", fontSize = 10.sp, color = Color(0xFF9CA3AF))
                        }
                        Switch(
                            checked = isMockMode,
                            onCheckedChange = { CarRepository.setMockMode(it) },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color(0xFF10B981))
                        )
                    }
                }
            }

            // 模块 2：UI 炫酷样式属性调节
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1F2937)),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("车载外观调整", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("高对比夜间超炫黑模式", color = Color(0xFFD1D5DB), fontSize = 12.sp)
                        Switch(
                            checked = isNightMode,
                            onCheckedChange = { CarRepository.updateNightMode(it) }
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    HorizontalDivider(color = Color(0xFF374151))
                    Spacer(modifier = Modifier.height(6.dp))

                    // 透明度
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("背景透明度 (Alpha)", color = Color(0xFFD1D5DB), fontSize = 11.sp)
                        Text(String.format("%.0f%%", transparency * 100), color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                    Slider(
                        value = transparency,
                        onValueChange = { CarRepository.updateTransparency(it) },
                        valueRange = 0.2f..1.0f
                    )

                    // 字体大小 (扩宽至 0.5 到 2.5)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("字体缩放比例 (Scale)", color = Color(0xFFD1D5DB), fontSize = 11.sp)
                        Text(String.format("%.1f 倍", fontMultiplier), color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                    Slider(
                        value = fontMultiplier,
                        onValueChange = { CarRepository.updateFontSizeMultiplier(it) },
                        valueRange = 0.5f..2.5f
                    )
                }
            }

            // 模块 3：外部前台悬浮窗控制器
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1F2937)),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("行车全局置顶悬浮窗", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    Text("让 HUD 铺在导航地图、微信之上运行", fontSize = 10.sp, color = Color(0xFF9CA3AF))
                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onStartHud,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981))
                        ) {
                            Text("开启悬浮", color = Color.White, fontSize = 12.sp)
                        }
                        Button(
                            onClick = onStopHud,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444))
                        ) {
                            Text("关闭悬浮", color = Color.White, fontSize = 12.sp)
                        }
                    }

                    if (!hasOverlayPermission) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = {
                                requestOverlayPermission()
                                hasOverlayPermission = checkOverlayPermission()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3B82F6))
                        ) {
                            Text("前往授予安卓系统悬浮窗权限", color = Color.White, fontSize = 11.sp)
                        }
                    }
                }
            }

            // 权限模块
            if (!hasRequiredPermissions) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF3B0712)),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("系统功能受限：需要授予基础蓝牙和通知发送权限！", color = Color(0xFFFECACA), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(6.dp))
                        Button(
                            onClick = { launcher.launch(permissionsToRequest.toTypedArray()) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444))
                        ) {
                            Text("重新授予全部基础权限", color = Color.White, fontSize = 12.sp)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}
