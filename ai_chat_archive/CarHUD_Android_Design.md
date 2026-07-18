CarHUD_Android_Design.md

　　# CarHUD Android 开发需求文档（V1.0）
> 项目名称：CarHUD
>
> 功能：Windows Python 实时读取 OBD 数据，通过 BLE GATT Server 发送至 Android 15 手机，Android 端实时显示悬浮 HUD。
---
# 1. 项目架构
```
                   USB
ECU
 │
 │
 ▼
Windows10
Python
├── OBD Reader
├── Data Manager
└── BLE GATT Server
            │
            │ BLE Notify(JSON)
            ▼
Android15
BLE Client
      │
Json Parser
      │
 ViewModel
      │
Floating Service
      │
 HUD Overlay
```
Android 仅负责：
- BLE连接
- JSON解析
- HUD显示
不参与任何OBD数据计算。
---
# 2. BLE GATT 设计
## Device Name
```
CarHUD
```
---
## Advertising
```
BLE 5.x
Connectable
Legacy Advertising
Advertising Interval：200ms
```
---
## Primary Service
UUID：
```
6A500001-87F4-4A7D-9C52-123456789001
```
---
## Characteristic
UUID：
```
6A500002-87F4-4A7D-9C52-123456789001
```
Properties
```
READ
NOTIFY
```
Permission
```
Readable
No Encryption
```
Descriptor
```
CCCD
UUID：0x2902
```
Android连接成功后：
```
Enable Notification
接收Notify即可
```
---
# 3. BLE通信协议
通信方式
```
UTF-8
JSON
Notify
```
不要Binary。
优点：
- 调试方便
- Wireshark容易抓包
- Logcat可直接打印
- 后续方便增加字段
---
# 4. JSON通信协议
协议版本
```
Version 1
```
完整格式：
```json
{
    "ver":1,
    "ts":1721193000123,
    "speed":63,
    "rpm":1850,
    "gear":6,
    "throttle":18.4,
    "boost":0.43,
    "coolant":92,
    "iat":34,
    "battery":13.82,
    "engine_load":31.5,
    "maf":16.8,
    "fuel_level":52.6,
    "status":"OK"
}
```
---
## 字段说明
| 字段 | 类型 | 单位 | 说明 |
|------|------|------|------|
| ver | Int | - | 协议版本 |
| ts | Long | ms | Unix时间 |
| speed | Int | km/h | 车速 |
| rpm | Int | rpm | 发动机转速 |
| gear | Int | - | 当前档位 |
| throttle | Float | % | 节气门开度 |
| boost | Float | bar | 涡轮压力 |
| coolant | Int | ℃ | 冷却液温度 |
| iat | Int | ℃ | 进气温度 |
| battery | Float | V | 电瓶电压 |
| engine_load | Float | % | 发动机负荷 |
| maf | Float | g/s | 空气流量 |
| fuel_level | Float | % | 油量 |
| status | String | - | OK/ERROR |
---
# 5. 扩展字段
以后允许增加：
```json
{
    "oil_temp":96,
    "trans_temp":71,
    "torque":245,
    "fuel_rate":3.2,
    "lambda":1.01
}
```
客户端未知字段必须忽略。
保证向后兼容。
---
# 6. 数据刷新频率
Python
```
OBD刷新：
20Hz
```
BLE发送
```
10Hz
100ms
```
Android
```
收到Notify
立即刷新UI
不使用Timer
```
---
# 7. BLE连接状态
状态机
```
Disconnected
↓
Scanning
↓
Connecting
↓
Discover Service
↓
Enable Notify
↓
Connected
↓
Disconnected
↓
Reconnect
```
---
## 自动重连
```
1s
↓
2s
↓
4s
↓
8s
↓
10s
↓
10s...
```
---
# 8. Android项目架构
采用 MVVM。
```
app
├── ble
│   ├── BleScanner
│   ├── BleManager
│   ├── GattClient
│   └── JsonParser
├── model
│   └── CarData.kt
├── repository
│   └── CarRepository.kt
├── service
│   └── FloatingService.kt
├── ui
│   ├── MainActivity
│   ├── OverlayView
│   ├── SettingsActivity
│   └── widgets
└── util
```
---
# 9. CarData 数据类
```kotlin
data class CarData(
    val speed:Int,
    val rpm:Int,
    val gear:Int,
    val throttle:Float,
    val boost:Float,
    val coolant:Int,
    val intakeTemp:Int,
    val battery:Float,
    val engineLoad:Float,
    val maf:Float,
    val fuelLevel:Float,
    val timestamp:Long
)
```
---
# 10. Android15 权限
Manifest
```
BLUETOOTH_SCAN
BLUETOOTH_CONNECT
FOREGROUND_SERVICE
SYSTEM_ALERT_WINDOW
POST_NOTIFICATIONS
```
Android15要求：
运行时动态申请：
- BLE Scan
- BLE Connect
- Notification
- Overlay
---
# 11. HUD悬浮窗
实现方式
```
ForegroundService
+
TYPE_APPLICATION_OVERLAY
```
不要使用Activity。
---
默认尺寸
```
Width
Match Parent
Height
220dp
```
---
默认位置
```
顶部
居中
距离状态栏20dp
```
---
支持功能
- 拖动
- 锁定
- 自动吸边
- 调整透明度
- 调整字体大小
- 调整背景颜色
- 夜间模式
- 深色主题
- 浅色主题
---
# 12. HUD布局
```
┌────────────────────────────────────┐
 Speed           Gear          RPM
 63 km/h          D6          1850
--------------------------------------
 Boost      Coolant      Battery
 0.43bar      92℃        13.82V
--------------------------------------
Throttle    Load
18%          31%
└────────────────────────────────────┘
```
---
# 13. UI刷新
收到Notify：
```
↓
JSON解析
↓
更新CarData
↓
StateFlow
↓
Compose自动刷新
```
禁止：
```
while(true)
Thread.sleep()
Timer
```
使用：
```
StateFlow
collectAsState()
```
---
# 14. 技术栈
开发语言：
```
Kotlin
```
最低SDK
```
Android 12
API31
```
目标SDK
```
Android15
API35
```
UI
```
Jetpack Compose
```
架构
```
MVVM
```
异步
```
Coroutines
Flow
```
JSON
```
kotlinx.serialization
```
日志
```
Timber
```
DI
```
Hilt（可选）
```
---
# 15. Mock模式
要求支持：
无需BLE。
程序启动后：
```
FakeDataSource
↓
随机生成
RPM
Speed
Boost
Coolant
↓
刷新HUD
```
方便UI开发。
---
# 16. 性能要求
BLE连续连接：
```
>2小时
```
CPU占用：
```
<5%
```
内存：
```
<80MB
```
刷新率：
```
10Hz
```
无明显掉帧。
---
# 17. 后续扩展（V2）
后续版本计划支持：
- 数据录制（CSV）
- SQLite历史数据
- 实时折线图
- Boost曲线
- RPM曲线
- GPS速度
- OBD速度对比
- 多车辆配置
- 自定义HUD布局
- 多主题
- ESP32作为BLE Server
- Linux主机支持
- OTA协议升级
- WebSocket模式
- WiFi模式
---
# 18. Android AI Agent 开发要求
请严格按照以下要求开发：
- Kotlin + Jetpack Compose
- MVVM 架构
- 使用 Repository 分层
- 使用 Kotlin Coroutines + Flow
- 使用 BLE GATT Client（Central）
- 使用 Notify 接收数据
- 使用 kotlinx.serialization 解析 JSON
- HUD 使用 ForegroundService + TYPE_APPLICATION_OVERLAY
- 支持 Android 15 权限适配
- 支持断线自动重连
- 支持 Mock 数据模式
- 代码模块化，便于后续扩展
- 所有 BLE UUID、JSON 字段定义为常量，避免硬编码
- 提供详细注释和 README，便于后续维护
---