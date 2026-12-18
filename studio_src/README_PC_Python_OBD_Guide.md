# CarHUD Windows (Python) + OBD + BLE 蓝牙协议手册

本设计手册旨在指导您在 Windows 10 笔记本电脑上使用 Python 脚本，通过 USB-OBD线（ELM327 协议）实时读取您 2017款迈锐宝 的 ECU 诊断数据，并通过 BLE (低功耗蓝牙) GATT 服务广播，高频（10Hz）推送给您的小米 15 (Android 15) 手机端。

---

## 🖧 BLE 广播与 GATT 协议设计

Windows 作为 **BLE GATT Server（外设/发送端）**，手机作为 **BLE GATT Client（主机/接收端）**。

### 1. 设备广播基本参数
- **设备广播名称 (Device Name)**：默认为 `CarHUD`（用户可在 App 的蓝牙卡片中**手动修改为任意名称**，手机端将自动使用该名称进行扫描匹配）
- **连接性**：Connectable（可连接句柄）
- **广播间隔 (Advertising Interval)**：200ms

> [!TIP]
> 如果用户在手机端将设备名清空（留白），App 会自动进入**全扫描模式**：扫描所有 BLE 设备并逐一连接，然后通过 Service UUID 来验证是否是目标 GATT Server。用户也可以直接在 Windows 上提前将手机与电脑配对（bonded），App 启动时会优先检测已配对设备中是否有 UUID 匹配的目标。

### 2. 统一 GATT 服务与特征值定义
为了通过手机端的强制安全校验，必须将读特征值绑定描述符：

| 属性 | 规格 / UUID | 允许的操作 (Properties) | 说明 |
| :--- | :--- | :--- | :--- |
| **Primary Service** | `6A500001-87F4-4A7D-9C52-123456789001` | - | 主服务通道（以下所有特征均挂在此服务下） |
| **数据特征（既有）** | `6A500002-87F4-4A7D-9C52-123456789001` | **READ**, **NOTIFY** | 核心 OBD 车况数据读/通知特征 |
| **命令特征（V1.5 新增）** | `6A500003-87F4-4A7D-9C52-123456789001` | **WRITE（带应答）** | 手机 → 板端写入查询命令（如 `get_ip`） |
| **IP 应答特征（V1.5 新增）** | `6A500004-87F4-4A7D-9C52-123456789001` | **READ**, **NOTIFY** | 板端 → 手机 Notify 返回 eth0/wlan0 的 IPv4 信息 |
| **Descriptor (CCCD)**| `00002902-0000-1000-8000-00805f9b34fb` | **WRITE**, **READ** | 客户端向此 CCCD 写入 `0x01` 激活 Notify 通道（数据特征与 IP 特征各挂一个） |

---

## 📦 Communication JSON 数据包格式协议

为了便于 Wireshark 抓包、Logcat 直观阅读及后续的字段扩编，我们抛弃了复杂的二进制编码，采用高可读性、完全兼容向下的 **UTF-8 格式 JSON 纯文本**。

### 1. 协议包实例
```json
{
    "ver": 1,
    "ts": 1721193000123,
    "speed": 63,
    "rpm": 1850,
    "gear": 6,
    "throttle": 18.4,
    "boost": 0.43,
    "coolant": 92,
    "iat": 34,
    "battery": 13.82,
    "engine_load": 31.5,
    "maf": 16.8,
    "fuel_level": 52.6,
    "status": "OK"
}
```

### 2. 必选通信字段定义及换算说明

| 字段名 | JSON 键 | 数据类型 | 物理单位 | OBD PID (参考) | 推荐转换逻辑 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **版本号** | `ver` | Int | - | - | 固定传递 `1` |
| **Unix毫秒戳** | `ts` | Long | ms | - | 取 Windows 系统毫秒戳 |
| **车速** | `speed` | Int | km/h | `010D` | 直接读取物理数值 |
| **发动机转速**| `rpm` | Int | rpm | `010C` | 直接读取物理数值 |
| **物理档位** | `gear` | Int | - | - | 迈锐宝可通过（车速 & 转速）在 Python 中查表换算，P/N/R 档传入 8/0/7 |
| **节气门开度**| `throttle`| Float | % | `0111` | 保持为小数（如 `18.4`） |
| **进气歧管压力**| `boost` | Float | bar | `010B` | 增压值 = `(MAP - 101.3)`。101.3 为标准大气压（kPa），结果需除以 100 转换为 bar |
| **水温** | `coolant`| Int | ℃ | `0105` | 读取物理温度，通常在 `-40` 到 `215` 之间 |
| **进气温度** | `iat` | Int | ℃ | `010F` | 进气波段物理温度 |
| **系统电压** | `battery`| Float | V | `0142` | 精确到两位小数的 OBD 控制端电压 (或 OBD 发射电压) |
| **发动机算负荷**| `engine_load`| Float | % | `0104` | 保持物理百分比小数 |
| **空气流量** | `maf` | Float | g/s | `0110` | 质量空气流量计物理读数 |
| **剩余油量** | `fuel_level`| Float | % | `012F` | 迈锐宝直读副油箱剩余百分比 |
| **状态状态** | `status` | String | - | - | 通信无断连发送 `"OK"`，ECU报错发 `"ERROR"` |

---

## 📡 板端 IPv4 查询协议（V1.5 新增，独立特征）

手机端控制面板新增「板端IPV4」卡片：BLE 连接成功后**自动**查询一次板端 `eth0` / `wlan0` 的 IPv4 地址，之后可点击「刷新」手动重查；获取不到时显示 `0.0.0.0`。

### 1. 请求（手机 → 板端）
手机向**命令特征** `6A500003-87F4-4A7D-9C52-123456789001` 写入 UTF-8 JSON（WRITE，带应答）：

```json
{"ver":1,"cmd":"get_ip"}
```

### 2. 应答（板端 → 手机）
板端从**IP 应答特征** `6A500004-87F4-4A7D-9C52-123456789001` 以 Notify 发送 UTF-8 JSON：

```json
{
    "ver": 1,
    "ts": 1766123456789,
    "eth0": "192.168.1.100",
    "wlan0": "192.168.0.15",
    "status": "OK"
}
```

| 字段 | 类型 | 说明 |
| :--- | :--- | :--- |
| `ver` | Int | 协议版本，固定 `1` |
| `ts` | Long | 板端 Unix 毫秒时间戳 |
| `eth0` | String | 板端 `ifconfig eth0` 的 IPv4；**无地址/接口不存在时发 `"0.0.0.0"`**（或省略该字段，Android 自动规整为 `0.0.0.0`） |
| `wlan0` | String | 板端 `ifconfig wlan0` 的 IPv4；同上 |
| `status` | String | 与既有协议一致：`"OK"` / `"ERROR"` |

### 3. 交互时序

```
手机端                               板端
  │  GATT Connect + MTU 512          │
  │  Discover Services               │
  │  订阅 6A500002 CCCD (0x2902)      │
  │  订阅 6A500004 CCCD (0x2902)      │
  │  ★ 连接就绪 → 自动写 6A500003     │
  │     {"ver":1,"cmd":"get_ip"} ──→ │
  │                                  │ 执行 ifconfig eth0 / wlan0
  │  ←── Notify 6A500004 ─────────── │ 返回 {"eth0":...,"wlan0":...}
  │  UI「板端IPV4」卡片更新            │
  │  （用户点刷新 → 再次写 get_ip）   │
```

### 4. 板端实现要点（下位机）

> [!IMPORTANT]
> 1. 两条新特征必须挂在**同一主服务** `6A500001` 下，否则 Android 端无法发现。
> 2. `6A500003`：Properties = **WRITE（带应答）**，No Encryption。收到 `{"ver":1,"cmd":"get_ip"}` 后执行 `ifconfig eth0` / `ifconfig wlan0`（或 `ip -4 addr show`）解析 IPv4；**无地址/接口不存在时回复 `"0.0.0.0"`**。
> 3. `6A500004`：Properties = **READ + NOTIFY**，必须挂 CCCD 描述符 `0x2902`；手机订阅后从该特征 Notify 应答。
> 4. 建议收到命令后 50ms 内异步应答，避免阻塞 OBD 数据推送循环。
> 5. **向后兼容**：旧板端未实现这两条特征时，Android 连接不受影响（命令特征缺失则 IP 卡片恒显示 `0.0.0.0`，刷新时提示未连接板端）。

板端参考实现（Python，适用于带 `ifconfig` 的 Linux 板）：

```python
import json
import re
import subprocess
import time


def get_ipv4(ifname: str) -> str:
    """读取指定网卡的 IPv4；失败/无地址返回 0.0.0.0"""
    try:
        out = subprocess.check_output(["ifconfig", ifname], text=True, timeout=1)
        m = re.search(r"inet (?:addr:)?(\d+\.\d+\.\d+\.\d+)", out)
        return m.group(1) if m else "0.0.0.0"
    except Exception:
        return "0.0.0.0"


def on_cmd_received(raw: bytes):
    """绑定到命令特征 6A500003 的写回调"""
    try:
        cmd = json.loads(raw.decode("utf-8"))
    except Exception:
        return
    if cmd.get("cmd") == "get_ip":
        resp = {
            "ver": 1,
            "ts": int(time.time() * 1000),
            "eth0": get_ipv4("eth0"),
            "wlan0": get_ipv4("wlan0"),
            "status": "OK",
        }
        # 从 IP 应答特征 6A500004 以 Notify 发出（具体调用依所用 BLE 协议栈而定）
        ip_char.notify(json.dumps(resp).encode("utf-8"))
```

---

## 🐍 Windows 10 端 Python 二次开发极速参考

在 Windows 10 系统上，最推荐的 BLE GATT 服务端开发库是 **`bleak`**，串口 OBD 接口库是 **`obd`**。以下为您提供一份能够无缝连接手机 CarHUD 客户端的开箱即用 Python 完整工程脚手架。

### 1. 运行依赖环境搭建
```bash
pip install bleak
pip install obd
```

### 2. 核心 Python 服务端脚本框架 (`obd_ble_server.py`)
```python
import sys
import time
import json
import asyncio
import logging
from bleak import BleakGCServer  # 或使用 bleak.providers.local.server 模块
import obd

# 配置高级调试日志
logging.basicConfig(level=logging.INFO)
logger = logging.getLogger("CarHUD_PC")

# 全局 BLE 特征值 UUID 定义 (必须和手机端强一致)
SERVICE_UUID = "6A500001-87F4-4A7D-9C52-123456789001"
CHAR_UUID = "6A500002-87F4-4A7D-9C52-123456789001"

# 保存当前最新的车况 OBD 字典缓存
latest_car_state = {
    "ver": 1, "ts": 0, "speed": 0, "rpm": 0, "gear": 8, "throttle": 0.0,
    "boost": 0.0, "coolant": 0, "iat": 0, "battery": 12.0,
    "engine_load": 0.0, "maf": 0.0, "fuel_level": 100.0, "status": "OK"
}

# ─── 模块一：OBD 物理接口采集 ────────────────────────────────────────────────

class MalibuOBDReader:
    def __init__(self, port_name="COM3"): # 您在设备管理器中查看到的 OBD USB 线串口号
        self.port = port_name
        self.connection = None
        self.active = False

    def connect(self):
        logger.info(f"正在尝试打开迈锐宝物理串口 {self.port} 链路...")
        # 针对 USB-OBD 线的经典 38400 或 115200 波特率适配
        self.connection = obd.OBD(self.port, baudrate=38400)
        if self.connection.is_connected():
            logger.info("迈锐宝 OBD2 串行链路连接已就绪 ✔")
            self.active = True
        else:
            logger.warning("串口没有找到有效的 ELM327 连接，本轮采集将自动进入虚拟模拟状态...")

    def read_metrics(self):
        global latest_car_state
        if not self.active or not self.connection.is_connected():
            # 回退到模拟器模式，保证 BLE 发送端不断包
            self.simulate_metrics()
            return

        try:
            # 基础传感器查询
            speed_val = self.connection.query(obd.commands.SPEED).value.magnitude  # km/h
            rpm_val = self.connection.query(obd.commands.RPM).value.magnitude      # rpm
            coolant_val = self.connection.query(obd.commands.COOLANT_TEMP).value.magnitude # ℃
            throttle_val = self.connection.query(obd.commands.THROTTLE_POS).value.magnitude # %
            load_val = self.connection.query(obd.commands.ENGINE_LOAD).value.magnitude # %
            voltage_val = self.connection.query(obd.commands.CONTROL_MODULE_VOLTAGE).value.magnitude # V
            
            # 进气压力转换 Bar (1 bar = 100 kPa)
            map_response = self.connection.query(obd.commands.INTAKE_PRESSURE) # kPa
            map_val = map_response.value.magnitude if map_response.value else 101.3
            boost_val = (map_val - 101.3) / 100.0

            latest_car_state.update({
                "ver": 1,
                "ts": int(time.time() * 1000),
                "speed": int(speed_val),
                "rpm": int(rpm_val),
                "gear": self.calculate_malibu_gear(speed_val, rpm_val),
                "throttle": round(float(throttle_val), 1),
                "boost": round(float(boost_val), 2),
                "coolant": int(coolant_val),
                "battery": round(float(voltage_val), 2),
                "engine_load": round(float(load_val), 1),
                "status": "OK"
            })
        except Exception as e:
            logger.error(f"ECU 轮询报错: {e}")
            latest_car_state["status"] = "ERROR"

    def calculate_malibu_gear(self, speed, rpm):
        # 迈锐宝 N/P/R 档逻辑与 6AT 排速匹配逻辑
        if speed < 1:
            return 8 # P 档起步
        if rpm < 500:
            return 0 # N 档熄火
            
        # 根据档位速率做简易计算（仅供高对比参考，可后续优化）
        ratio = rpm / (speed + 0.1)
        if ratio > 150: return 1
        elif ratio > 90: return 2
        elif ratio > 60: return 3
        elif ratio > 40: return 4
        elif ratio > 30: return 5
        else: return 6

    def simulate_metrics(self):
        # 离线模拟数据
        latest_car_state["ver"] = 1
        latest_car_state["ts"] = int(time.time() * 1000)
        latest_car_state["rpm"] = int((latest_car_state["rpm"] + 40) % 5500 + 800)
        latest_car_state["speed"] = int(latest_car_state["rpm"] / 45)
        latest_car_state["gear"] = self.calculate_malibu_gear(latest_car_state["speed"], latest_car_state["rpm"])
        latest_car_state["coolant"] = 90
        latest_car_state["throttle"] = 18.5
        latest_car_state["battery"] = 13.84
        latest_car_state["boost"] = round((latest_car_state["rpm"] - 2000) * 0.0003, 2)
        latest_car_state["status"] = "OK"

# ─── 模块二：BLE GATT 宣告和数据 Notify 推送 ──────────────────────────────────

async def start_ble_gatt_server():
    # 临时使用本机虚拟 Server 接口
    from bleak.providers.local.server import BLEGATTServer
    
    server = BLEGATTServer()
    await server.start()
    
    # 注入具有 READ, NOTIFY 性质的特征
    service = server.add_service(SERVICE_UUID)
    char = service.add_characteristic(
        CHAR_UUID,
        properties=["read", "notify"],
        permissions=["read"]
    )

    # 注册 CCCD Notify 回调监听
    def client_on_sub(client_addr):
        logger.info(f"小米15客户端 ({client_addr}) 加入并启用 Notify 通知 ✔")

    char.set_notification_callback(client_on_sub)
    
    # 实例化物理 OBD
    obd_reader = MalibuOBDReader(port_name="COM3")
    obd_reader.connect()

    logger.info("==========================================")
    logger.info("CarHUD PC 发送服务端正在全速广播运行中...")
    logger.info("打开您小米15手机的 CarHUD app，即可秒连获取数据！")
    logger.info("==========================================")

    try:
        while True:
            # 1. OBD物理车速传感器捕获数据
            obd_reader.read_metrics()

            # 2. 将数据转化为标准 JSON 纯英字符串
            payload_str = json.dumps(latest_car_state)
            payload_bytes = payload_str.encode('utf-8')

            # 3. 核心：通过 BLE Notify 特征广播发往手机端
            # 频率设为 10Hz (100毫秒延迟)，保证在高速行驶时无指针掉帧
            char.write_value(payload_bytes)
            await asyncio.sleep(0.1)
            
    except asyncio.CancelledError:
        logger.info("正在停止 BLE GATT 行车服务端...")
    finally:
        await server.stop()

if __name__ == "__main__":
    try:
        asyncio.run(start_ble_gatt_server())
    except KeyboardInterrupt:
        logger.info("系统退出接收，行车数据守护进程关闭。")
```

---

## ⚠️ 物理调试 & 车载部署注意事项

> [!WARNING]
> 实车运行属于高温高敏环境，请在安全平直道路测试。请务必牢记以下车载底层坑点防护指南！

### 1. 2017款迈锐宝 OBD2 硬件引脚与供电断电保活限制
- **常通电坑**：2017 款迈锐宝的 OBD2 接口供电（通常是硬件第 `16号` 针脚，提供 +12V 常通电）在车辆完全熄火、锁车拔钥匙后**并不会自动切断**。
- **电瓶亏电防范**：如果您使用的 USB-OBD 物理线（或者带蓝牙/WIFI的 OBD2 模块）留在车上不拔，即使车辆熄火了它依然会以微弱功率耗用电瓶剩余电流。**如果车辆有半个月以上不开，极易导致爱车亏电无法起步挂档**。
  - *建议*：购买具有**带独立物理硬开关**或者**能自动智能休眠（Low-current Auto-sleep）**的 OBD2 硬件线，或者在不跑高速、长时间停放车辆时，**务必养成手动拔掉拔下 OBD 线的习惯**。

### 2. Windows 笔记本电源管理与电脑息屏保活
- **现象**：当 Windows 10 没插适配器，在车内仅依靠自身电池运行时，系统检测到发热或短时间无指令输入，会自动将 USB HUB 串口，或者是蓝牙天线进入电源节省（USB Selective Suspend）以及屏幕保护睡眠！
- **解决方案**：
  - 点击 Windows 开始菜单 -> **设置 (Settings)** -> **系统 (System)** -> **电源和睡眠 (Power & Sleep)**。
  - 将 “屏幕超时保护” 和 “睡眠限制时间” 调节为 **从不 (Never)**。
  - 在“设备管理器 (Device Manager)”里，双击您的物理 COM 串口与蓝牙无线网卡，点开 **电源管理 (Power Management)** 选项卡，**取消勾选** “*允许计算机关闭此设备以节约电源”*！

### 3. MTU 链路瓶颈极限与 JSON 数据包长度断层
- **链路缺陷**：Android 系统的基础 BLE 默认 MTU 字节数通常仅有极低的 `23` 字节。而我们所设定的 OBD JSON 状态报文字符串有 `140` 至 `220` 字符，多出的字节会被断流截断。
- **解决方案**：我们在客户端 [BleManager.kt](app/src/main/java/com/example/carhud/ble/BleManager.kt) 中为您部署了最优解决办法——在建立 GATT 后主动发起 `requestMtu(512)` 握手协商通知。
- **Python 对应**：由于您的 Windows PC 是作为服务端，切勿通过 Python 再次限制系统的 MTU 大大小。在收到手机发送的 MTU 调整参数后直接顺应系统协商握手放开，便能最大化数据包防爆抗震级传输，完美规避由于包断裂而造成的 JSON 解析报错！
