package com.example.carhud.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.util.DisplayMetrics
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.compose.ui.platform.ComposeView
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.carhud.MainActivity
import com.example.carhud.R
import com.example.carhud.ble.BleManager
import com.example.carhud.model.CarData
import com.example.carhud.repository.CarRepository
import com.example.carhud.ui.OverlayView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/**
 * 悬浮 HUD 核心宿主前台服务 (Foreground Service)。
 * V1.2.3:
 * 1. 深度适配 Connected Device 前台标签。
 * 2. 彻底修复 SavedStateRegistry: "Restarter must be created only during owner's initialization stage" 崩溃（移除了 serviceLifecycleOwner 中提前设定 CREATED 状态而导致的非法生命周期校验错误）。
 * 3. 实现系统层面的半透悬浮，能在高德地图、微信之上稳定浮动。
 */
class FloatingService : Service() {

    private val tag = "FloatingService"
    private val channelId = "CarHUD_Overlay_Channel"
    private val notificationId = 1024

    private lateinit var windowManager: WindowManager
    private var floatingView: View? = null
    private var params: WindowManager.LayoutParams? = null

    private var bleManager: BleManager? = null
    private var mockJob: Job? = null
    private val serviceScope = CoroutineScope(Dispatchers.Main + Job())

    // Compose 生态运行于 WindowManager 所需的 Lifecycle 代理容器
    // 保持初始状态为 INITIALIZED，以便 performRestore(null) 能够顺利过审通过！
    private val serviceLifecycleOwner = object : androidx.lifecycle.LifecycleOwner {
        private val lifecycleRegistry = androidx.lifecycle.LifecycleRegistry(this)
        override val lifecycle: Lifecycle = lifecycleRegistry

        fun start() {
            lifecycleRegistry.currentState = Lifecycle.State.STARTED
        }
        fun destroy() {
            lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        }
    }

    private val serviceViewModelStoreOwner = object : ViewModelStoreOwner {
        override val viewModelStore: ViewModelStore = ViewModelStore()
    }

    // ★ 彻底击碎 Restarter must be created only during owner's initialization stage 引发的闪退
    private val serviceSavedStateRegistryOwner = object : androidx.savedstate.SavedStateRegistryOwner {
        private val savedStateRegistryController = androidx.savedstate.SavedStateRegistryController.create(this)
        
        override val lifecycle: Lifecycle 
            get() = serviceLifecycleOwner.lifecycle
            
        override val savedStateRegistry: androidx.savedstate.SavedStateRegistry 
            get() = savedStateRegistryController.savedStateRegistry

        init {
            // 在 serviceLifecycleOwner 处于默认的 INITIALIZED 周期下进行还原绑定
            savedStateRegistryController.performRestore(null)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        try {
            Log.i(tag, "FloatingService onCreate.")
            windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            bleManager = BleManager(this)

            // 先前台绑定
            startForegroundNotification()

            // 跃迁到 STARTED 生命周期
            serviceLifecycleOwner.start()

            // 核心：创建悬浮窗 ComposeView 并贴图
            createOverlayWindow()

            // 监听 Mock 开关，启动/停止数据仿真器
            observeMockState()

            // 监听 BLE 连接：如果不是常规 Mock 状态，则开启主动扫描设备
            observeBleConnection()
        } catch (e: Exception) {
            Log.e(tag, "FloatingService.onCreate 阻断拦截崩溃防护: ${e.message}", e)
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    private fun startForegroundNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "CarHUD 悬浮窗后台服务",
                NotificationManager.IMPORTANCE_LOW
            )
            manager.createNotificationChannel(channel)
        }

        val notificationIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, notificationIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("CarHUD 悬浮前置已就绪")
            .setContentText("悬浮窗正在显示，点击可返回控制面板")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()

        // 完美对应 Android 14 / 15 的前台服务多重分类：Connected Device，保活运行
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(notificationId, notification)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createOverlayWindow() {
        try {
            // 安全机制：挂载前先彻底去耦合、拔除掉历史遗留窗口。防止 WindowManager 重叠闪退
            removeOverlayWindowSafe()

            val density = resources.displayMetrics.density
            val widthPx = WindowManager.LayoutParams.MATCH_PARENT
            val heightPx = (210 * density).toInt()

            val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_SYSTEM_ALERT
            }

            val layoutParams = WindowManager.LayoutParams(
                widthPx,
                heightPx,
                layoutType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                x = 0
                y = (40 * density).toInt() // 避开启小米15全面屏系统挖孔
            }

            params = layoutParams

            val composeView = ComposeView(this).apply {
                setViewTreeLifecycleOwner(serviceLifecycleOwner)
                setViewTreeViewModelStoreOwner(serviceViewModelStoreOwner)
                setViewTreeSavedStateRegistryOwner(serviceSavedStateRegistryOwner)

                setContent {
                    OverlayView(
                        onLockedClick = {
                            val isLocked = CarRepository.isOverlayLocked.value
                            CarRepository.updateOverlayLock(!isLocked)
                        }
                    )
                }
            }

            composeView.setOnTouchListener(object : View.OnTouchListener {
                private var initialX = 0
                private var initialY = 0
                private var initialTouchX = 0f
                private var initialTouchY = 0f

                override fun onTouch(v: View?, event: MotionEvent?): Boolean {
                    if (event == null || CarRepository.isOverlayLocked.value) return false

                    when (event.action) {
                        MotionEvent.ACTION_DOWN -> {
                            initialX = layoutParams.x
                            initialY = layoutParams.y
                            initialTouchX = event.rawX
                            initialTouchY = event.rawY
                            return true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val deltaX = (event.rawX - initialTouchX).toInt()
                            val deltaY = (event.rawY - initialTouchY).toInt()

                            layoutParams.x = initialX + deltaX
                            layoutParams.y = initialY + deltaY
                            layoutParams.y = layoutParams.y.coerceIn(0, resources.displayMetrics.heightPixels - heightPx)

                            try {
                                windowManager.updateViewLayout(composeView, layoutParams)
                            } catch (e: Exception) {
                                Log.e(tag, "更新悬浮窗坐标不成功: ${e.message}")
                            }
                            return true
                        }
                        MotionEvent.ACTION_UP -> {
                            magnetSnap(composeView, layoutParams)
                            return true
                        }
                    }
                    return false
                }
            })

            floatingView = composeView
            windowManager.addView(composeView, layoutParams)
            Log.i(tag, "已安全挂载 Overlay 悬浮视图！")
        } catch (e: Exception) {
            Log.e(tag, "悬浮窗挂载因权限或系统原因报错: ${e.message}", e)
        }
    }

    private fun magnetSnap(view: View, layoutParams: WindowManager.LayoutParams) {
        try {
            val dm = DisplayMetrics()
            windowManager.defaultDisplay.getMetrics(dm)
            val screenWidth = dm.widthPixels
            val centerX = screenWidth / 2

            layoutParams.x = if (layoutParams.x + (view.width / 2) < centerX) {
                -centerX / 2
            } else {
                centerX / 2
            }
            windowManager.updateViewLayout(view, layoutParams)
        } catch (e: Exception) {
            Log.e(tag, "自动吸边更新异常: ${e.message}")
        }
    }

    private fun observeMockState() {
        serviceScope.launch {
            CarRepository.isMockMode.collectLatest { enabled ->
                if (enabled) {
                    bleManager?.disconnect()
                    startMockSimulator()
                } else {
                    stopMockSimulator()
                    bleManager?.startScan()
                }
            }
        }
    }

    private fun observeBleConnection() {
        serviceScope.launch {
            CarRepository.connectionState.collectLatest { state ->
                Log.d(tag, "BLE 状态变迁 -> $state")
            }
        }
    }

    private fun startMockSimulator() {
        if (mockJob != null) return
        mockJob = serviceScope.launch {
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

                val simulatedData = CarData(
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

                withContext(Dispatchers.Main) {
                    CarRepository.updateCarData(simulatedData)
                }
                delay(100L)
            }
        }
    }

    private fun stopMockSimulator() {
        mockJob?.cancel()
        mockJob = null
    }

    private fun removeOverlayWindowSafe() {
        floatingView?.let { view ->
            try {
                windowManager.removeView(view)
                Log.i(tag, "历史悬置 overlay 窗口已安全注销。")
            } catch (e: Exception) {
                // ignore
            } finally {
                floatingView = null
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.i(tag, "FloatingService onDestroy.")
        stopMockSimulator()
        bleManager?.disconnect()
        serviceLifecycleOwner.destroy()
        removeOverlayWindowSafe()
    }
}
