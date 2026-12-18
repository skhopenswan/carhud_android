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
 * 悬浮 HUD 前台服务。V1.4：
 * - BLE 连接统一由 MainActivity 的 BleManager 管理，本服务只负责悬浮窗渲染和 Mock 数据。
 * - 数据源来自 CarRepository.carData（无论 BLE 还是 Mock，统一入口）。
 */
class FloatingService : Service() {

    private val tag = "FloatingService"
    private val channelId = "CarHUD_Overlay_Channel"
    private val notificationId = 1024

    private lateinit var windowManager: WindowManager
    private var floatingView: View? = null
    private var mockJob: Job? = null
    private val serviceScope = CoroutineScope(Dispatchers.Main + Job())

    private val serviceLifecycleOwner = object : androidx.lifecycle.LifecycleOwner {
        private val lifecycleRegistry = androidx.lifecycle.LifecycleRegistry(this)
        override val lifecycle: Lifecycle = lifecycleRegistry
        fun start() { lifecycleRegistry.currentState = Lifecycle.State.STARTED }
        fun destroy() { lifecycleRegistry.currentState = Lifecycle.State.DESTROYED }
    }

    private val serviceViewModelStoreOwner = object : ViewModelStoreOwner {
        override val viewModelStore = ViewModelStore()
    }

    private val serviceSavedStateRegistryOwner = object : androidx.savedstate.SavedStateRegistryOwner {
        private val ctrl = androidx.savedstate.SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = serviceLifecycleOwner.lifecycle
        override val savedStateRegistry: androidx.savedstate.SavedStateRegistry get() = ctrl.savedStateRegistry
        init { ctrl.performRestore(null) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        try {
            Log.i(tag, "FloatingService onCreate")
            windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            startForegroundNotification()
            serviceLifecycleOwner.start()
            createOverlayWindow()
            observeMockState()
        } catch (e: Exception) {
            Log.e(tag, "FloatingService 初始化失败: ${e.message}", e)
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    private fun startForegroundNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(channelId, "CarHUD 悬浮窗", NotificationManager.IMPORTANCE_LOW))
        }
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notif = NotificationCompat.Builder(this, channelId)
            .setContentTitle("CarHUD 悬浮前置已就绪")
            .setContentText("悬浮窗正在显示，点击返回控制面板")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(pi).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(notificationId, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(notificationId, notif)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createOverlayWindow() {
        try {
            removeOverlaySafe()
            val density = resources.displayMetrics.density
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                (210 * density).toInt(),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_SYSTEM_ALERT,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; x = 0; y = (40 * density).toInt() }

            val cv = ComposeView(this).apply {
                setViewTreeLifecycleOwner(serviceLifecycleOwner)
                setViewTreeViewModelStoreOwner(serviceViewModelStoreOwner)
                setViewTreeSavedStateRegistryOwner(serviceSavedStateRegistryOwner)
                setContent {
                    OverlayView(onLockedClick = {
                        CarRepository.updateOverlayLock(!CarRepository.isOverlayLocked.value)
                    })
                }
            }
            cv.setOnTouchListener(object : View.OnTouchListener {
                private var ix = 0; private var iy = 0; private var itx = 0f; private var ity = 0f
                override fun onTouch(v: View?, e: MotionEvent?): Boolean {
                    if (e == null || CarRepository.isOverlayLocked.value) return false
                    when (e.action) {
                        MotionEvent.ACTION_DOWN -> { ix = lp.x; iy = lp.y; itx = e.rawX; ity = e.rawY; return true }
                        MotionEvent.ACTION_MOVE -> {
                            lp.x = ix + (e.rawX - itx).toInt()
                            lp.y = (iy + (e.rawY - ity).toInt()).coerceIn(0, resources.displayMetrics.heightPixels - lp.height)
                            try { windowManager.updateViewLayout(cv, lp) } catch (_: Exception) {}
                            return true
                        }
                        MotionEvent.ACTION_UP -> { snap(cv, lp); return true }
                    }
                    return false
                }
            })
            floatingView = cv
            windowManager.addView(cv, lp)
        } catch (e: Exception) { Log.e(tag, "悬浮窗挂载失败: ${e.message}", e) }
    }

    private fun snap(view: View, lp: WindowManager.LayoutParams) {
        try {
            val dm = DisplayMetrics(); windowManager.defaultDisplay.getMetrics(dm)
            lp.x = if (lp.x + view.width / 2 < dm.widthPixels / 2) -dm.widthPixels / 4 else dm.widthPixels / 4
            windowManager.updateViewLayout(view, lp)
        } catch (_: Exception) {}
    }

    private fun observeMockState() {
        serviceScope.launch {
            CarRepository.isMockMode.collectLatest { if (it) startMock() else stopMock() }
        }
    }

    private fun startMock() {
        if (mockJob != null) return
        mockJob = serviceScope.launch {
            var speed = 0; var rpm = 800; var gear = 1; var boost = -0.3f; var coolant = 85
            while (true) {
                rpm = (rpm + Random.nextInt(-100, 150)).coerceIn(800, 6200)
                speed = (rpm / 60 + Random.nextInt(-2, 3)).coerceIn(0, 160)
                gear = when { speed < 15 -> 1; speed < 30 -> 2; speed < 48 -> 3; speed < 65 -> 4; speed < 85 -> 5; else -> 6 }
                val throttle = if (Random.nextBoolean()) Random.nextInt(15, 80).toFloat() else Random.nextInt(5, 20).toFloat()
                boost = if (throttle > 35) (boost + 0.15f).coerceIn(-0.4f, 1.45f) else (boost - 0.12f).coerceIn(-0.45f, 0.3f)
                coolant = (coolant + (if (rpm > 3000) 1 else 0) - (if (coolant > 94) 1 else 0)).coerceIn(80, 105)
                withContext(Dispatchers.Main) {
                    CarRepository.updateCarData(CarData(speed, rpm, gear, throttle, boost, coolant,
                        intakeTemp = 34 + Random.nextInt(-2, 2), battery = 13.8f + (Random.nextFloat() * 0.4f - 0.2f),
                        engineLoad = throttle * 1.1f + Random.nextInt(0, 8), maf = (rpm * 0.005f) + (boost * 10f),
                        fuelLevel = 52.6f, timestamp = System.currentTimeMillis()))
                }
                delay(100L)
            }
        }
    }

    private fun stopMock() { mockJob?.cancel(); mockJob = null }

    private fun removeOverlaySafe() {
        floatingView?.let { try { windowManager.removeView(it) } catch (_: Exception) {}; floatingView = null }
    }

    override fun onDestroy() {
        super.onDestroy()
        stopMock()
        serviceLifecycleOwner.destroy()
        removeOverlaySafe()
    }
}
