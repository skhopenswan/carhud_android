# CarHUD 开发者技术手册与增删维护指南

本技术手册专为后续进行功能增删、字段修改或二次开发的开发者编写。文档对 CarHUD 的数据流架构、核心组件设计细节以及如何安全快捷地添加或修改 OBD 字段进行了全面、保姆式的拆解。

---

## 🏗️ 核心架构与数据流模型

CarHUD 基于标准 **MVVM + 状态总线（Repository）** 分层。由于 Android 的 `FloatingService`（悬浮窗前台服务）与 `MainActivity`（管理控制台）处于两个独立的上下文，传统的 ViewModel 难以无缝共享状态。我们专门设计了线程安全的同步仓库（Singleton Repository）来管理全局变量。

```
                  +-----------------------------------+
                  |           BleManager              |
                  |  (GATT 客户端自动高频接发数据)      |
                  +-----------------------------------+
                                    |
                                    v [推送 JSON]
+---------------+  (周期更新)     +-------------------+
| Activity 协程 | -------------> |   CarRepository   |
| (Mock 生成器)  |                |  (全局内存数据仓)  |
+---------------+                +-------------------+
                                    /     \
    [StateFlow 满流即时更新]        /       \     [StateFlow 满流即时更新]
                                 v         v
                  +------------------+   +-------------------+
                  |   MainActivity   |   |  FloatingService  |
                  |  (内联 HUD 仪表盘) |   |  (独立系统悬浮窗)  |
                  +------------------+   +-------------------+
```

---

## 📂 核心源文件作用和联系说明

1. 🏷️ [CarData.kt](file:///D:/01_proj/carhud/android_apk/studio_src/app/src/main/java/com/example/carhud/model/CarData.kt) (数据协议包)
   - 基于 `kotlinx.serialization` 的序列化实体。
   - 使用 `@SerialName` 映射网络通信 JSON 的键值（如将 Python 脚本发的 `engine_load` 转换为 Kotlin 的 `engineLoad`）。
2. 🧯 [CarRepository.kt](file:///D:/01_proj/carhud/android_apk/studio_src/app/src/main/java/com/example/carhud/repository/CarRepository.kt) (状态控制数据仓)
   - 托管由 `StateFlow` 或 `MutableStateFlow` 组成的响应式全局数据。
   - 依靠 `SharedPreferences` 持久化保存用户的 HUD 样式微调参数（透明度、缩放等）。
3. 📱 [MainActivity.kt](file:///D:/01_proj/carhud/android_apk/studio_src/app/src/main/java/com/example/carhud/MainActivity.kt) (主显示/控制终端)
   - 无 TopAppBar 铺满 Edge-to-Edge 边到边布局。
   - 支持返回键保活（`moveTaskToBack`）。
   - 主导申请运行时权限，并在 Mock Mode 启动时，基于协程周期发出 10Hz 跳动数据。
4. 🩺 [FloatingService.kt](file:///D:/01_proj/carhud/android_apk/studio_src/app/src/main/java/com/example/carhud/service/FloatingService.kt) (前台悬浮窗服务)
   - 挂载系统 Overlay 级别悬挂视窗。
   - 实现触控计算、吸边（adsorption）手势。
   - 精准修正了 Android 15 下 Lifecycle/SavedState 构造初始化 NullPointerException 崩溃。
5. 🎨 [OverlayView.kt](file:///D:/01_proj/carhud/android_apk/studio_src/app/src/main/java/com/example/carhud/ui/OverlayView.kt) (极炫高对比度车载 UI 界面)
   - 纯 Jetpack Compose 二维表格式仪表。

---

## 🛠️ 下一步开发：如何新增一个 OBD 参数字段？

如果您后续想为仪表盘添加如 **“机油温度 (oil_temp)”** 等字段，只需以下简单 4 步即可：

### 第一步：在 `CarData.kt` 中声明
打开 [CarData.kt](file:///D:/01_proj/carhud/android_apk/studio_src/app/src/main/java/com/example/carhud/model/CarData.kt)，在类成员中增加新的一行，并设好默认值：
```kotlin
@Serializable
data class CarData(
    // ... 原本字段 ...
    @SerialName("oil_temp") val oilTemp: Int = 0  // 👈 新增这一行
)
```

### 第二步（可选）：在 Mock 仿真生成器中注入模拟数据
为了能在离线状态下即时看到效果，在 [MainActivity.kt](file:///D:/01_proj/carhud/android_apk/studio_src/app/src/main/java/com/example/carhud/MainActivity.kt) 的 Mock 协程以及 [FloatingService.kt](file:///D:/01_proj/carhud/android_apk/studio_src/app/src/main/java/com/example/carhud/service/FloatingService.kt) 的 `startMock()` 协程中计算其变化：
```kotlin
// 在 while 循环中
val simOilTemp = coolantTemp + Random.nextInt(2, 5) // 模拟机油比水温亮高

// 在构建 CarData 实例处：
CarData(
    // ...
    oilTemp = simOilTemp // 👈 新增模拟注入
)
```

### 第三步：在 `OverlayView.kt` 中渲染出来
打开 [OverlayView.kt](file:///D:/01_proj/carhud/android_apk/studio_src/app/src/main/java/com/example/carhud/ui/OverlayView.kt)，将数据加到网格中：
```kotlin
// 水平行 Row 内新增
Column(modifier = Modifier.weight(1.0f)) {
    Text(text = "OIL TEMP", fontSize = (9 * fontMultiplier).sp, color = labelColor)
    Text(
        text = "${carData.oilTemp} ℃",
        fontSize = (15 * fontMultiplier).sp,
        fontWeight = FontWeight.Bold,
        color = baseTextColor,
        fontFamily = FontFamily.Monospace
    )
}
```

### 第四步：在您的 Windows PC Python 脚本端中发送
只需修改您在 Win10 上跑的 Python 发送端，在生成的 JSON 数据流中加入这一对应的键值即可：
```python
import json
data = {
    "speed": 63,
    "coolant": 92,
    "oil_temp": 96  # 👈 发送端直接加入，手机端会自动解析并防洪捕获！
}
json_string = json.dumps(data)
```

---

## 🧯 维护核心防御线：防崩溃机制总结

1. **GATT 隔离保护**：由于车机和 Python 端的 BLE 可能随时由于钥匙拔下、人离开而断连，`BleManager.kt` 严禁主线程挂起。我们使用了衰减式后台调度重连，切勿在 GATT 连接中进行阻塞等待或同步主进程 addView。
2. **初始化防御**：Compose 视图在多 Context 下运行时（如悬浮窗服务中），一定要将 LifecycleOwner 的 getters 声明为 `get() = ...` 函数，防止类装载的顺序差异引发 NullPointerException。
3. **安全注入/注销视图**：在 `WindowManager` 贴 view 之前，必须调用 `removeOverlayWindowSafe()`，防止因系统进程由于在内存不足时重启前置服务重复绘制导致的 View 重复添加闪退。
