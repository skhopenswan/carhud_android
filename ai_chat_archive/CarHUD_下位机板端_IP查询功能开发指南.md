# CarHUD 下位机板端 — BLE IP 地址查询功能开发指南（V1.5 协议）

> **目标读者**：负责 CarHUD 下位机板端（BLE GATT Server）固件开发的工程师
> **配套系统**：Android 客户端 CarHUD V1.5 已按本协议实现完毕，板端按本文档实现即可直接联调
> **文档版本**：V1.5-IP-1.0（2026-12-18）
> **适用板端**：带 `ifconfig` 命令的 Linux 下位机（eth0 / wlan0 网卡）

---

## 1. 功能概述

手机 App 控制面板在「全局置顶悬浮窗」卡片下方新增了 **「板端IPV4」卡片**：

- 左侧标题 `板端IPV4`，右侧 `刷新` 按钮
- 卡片内显示板端 `eth0` 与 `wlan0` 的 IPv4 地址
- **BLE 连接成功后自动查询一次**；此后用户可随时点「刷新」重新查询
- 获取不到（无地址/接口不存在）时显示 `0.0.0.0`
- 断开连接后复位为 `0.0.0.0`

```
手机端 (CarHUD 客户端)                     板端 (下位机 GATT Server)
        │                                            │
        │  GATT Connect                              │
        │  Discover Services                         │
        │  订阅 6A500002 CCCD (0x2902)               │
        │  订阅 6A500004 CCCD (0x2902)               │
        │  ─── 连接就绪，自动发送 get_ip ──────────→ │ 写 6A500003
        │                                            │ 执行 ifconfig eth0 / wlan0
        │  ←───────── Notify IP 应答 ─────────────── │ 发 6A500004
        │  更新「板端IPV4」卡片                        │
        │  （用户点刷新 → 再次发送 get_ip）             │
```

---

## 2. 协议规范（V1.1 — 板端IP查询，独立特征版）

### 2.1 GATT 特征总览（全部挂在同一主服务下）

| 角色 | UUID | Properties | 说明 |
| :--- | :--- | :--- | :--- |
| **Primary Service**（既有） | `6A500001-87F4-4A7D-9C52-123456789001` | - | 主服务 |
| **数据特征**（既有，保持不变） | `6A500002-87F4-4A7D-9C52-123456789001` | READ + NOTIFY | OBD 车况数据流 |
| **命令特征（本次新增）** | `6A500003-87F4-4A7D-9C52-123456789001` | **WRITE（带应答，Write Request）** | 手机 → 板端写入查询命令 |
| **IP 应答特征（本次新增）** | `6A500004-87F4-4A7D-9C52-123456789001` | **READ + NOTIFY** | 板端 → 手机 Notify IPv4 信息 |
| **CCCD 描述符** | `00002902-0000-1000-8000-00805f9b34fb` | WRITE + READ | `6A500002` 与 `6A500004` **各挂一个**；写 `0x01 0x00` 使能 Notify |

> [!IMPORTANT]
> - 两条新特征必须注册在 **同一个主服务 `6A500001`** 下，否则 Android 端找不到。
> - `6A500004` **必须** 带 CCCD 描述符，否则手机端无法订阅，订阅失败会跳过（IP 卡片恒显示 `0.0.0.0`）。
> - 全部特征权限：**No Encryption / No Authentication**（无需配对加密）。

### 2.2 请求（手机 → 板端）：写入命令特征 `6A500003`

UTF-8 JSON 纯文本，Write Request（带应答）：

```json
{"ver":1,"cmd":"get_ip"}
```

### 2.3 应答（板端 → 手机）：从 IP 应答特征 `6A500004` Notify

UTF-8 JSON 纯文本：

```json
{
    "ver": 1,
    "ts": 1766123456789,
    "eth0": "192.168.1.100",
    "wlan0": "192.168.0.15",
    "status": "OK"
}
```

### 2.4 字段说明

| 字段 | JSON 键 | 类型 | 说明 |
| :--- | :--- | :--- | :--- |
| 版本号 | `ver` | Int | 固定传 `1` |
| 时间戳 | `ts` | Long | 板端 Unix **毫秒** 时间戳 |
| 有线网卡 IP | `eth0` | String | `ifconfig eth0` 解析出的 IPv4；**无地址 / 接口不存在 / 读取失败时发 `"0.0.0.0"`** |
| 无线网卡 IP | `wlan0` | String | `ifconfig wlan0` 解析出的 IPv4；同上 |
| 状态 | `status` | String | 与既有 OBD 协议一致：`"OK"` / `"ERROR"` |

### 2.5 边界与容错规则

| 场景 | 板端应发送 |
| :--- | :--- |
| 两块网卡都有 IP | `"eth0":"192.168.1.100","wlan0":"192.168.0.15"` |
| 只插了网线 | `"eth0":"192.168.1.100","wlan0":"0.0.0.0"` |
| 网卡未启用 / 无 IPv4 | `"0.0.0.0"`（也可省略该字段，Android 端自动规整为 `0.0.0.0`） |
| 命令解析失败 / 内部错误 | 可回 `{"ver":1,"ts":...,"eth0":"0.0.0.0","wlan0":"0.0.0.0","status":"ERROR"}` |

> [!NOTE]
> Android 端会忽略未知字段，后续追加新字段（如 `eth1`、`dns`）不会影响现有客户端，保证向后兼容。

### 2.6 关键约束

1. **应答必须从 `6A500004` Notify 发出**（不要发到 `6A500002` 数据特征）。
2. **Notify 前确认 CCCD 已使能**（板端 BLE 栈通常会自动维护订阅状态，若未订阅则无法送达）。
3. **异步处理**：建议收到命令后 **50ms 内** 完成应答，且 **不得阻塞既有 OBD 数据 10Hz 推送循环**（避免车况数据卡顿）。
4. **应答报文长度**约 90~120 字节；Android 连接后会请求 MTU=512，足够单包送达。
5. 支持**重复查询**（每次刷新都会再写一次 `get_ip`，板端应每次实时重新读 `ifconfig`，不要缓存旧值）。

---

## 3. Android 端行为细节（联调对照用）

| 行为 | 说明 |
| :--- | :--- |
| 订阅顺序 | 连接后串行订阅：先 `6A500002` CCCD → 成功 → 再 `6A500004` CCCD → 成功 → 置「已连接」 |
| 自动查询时机 | 两个 CCCD 都订阅成功后才自动写 `get_ip`（**不会**在连接前发命令） |
| 手动刷新 | 用户点「刷新」→ 再写一次 `{"ver":1,"cmd":"get_ip"}`；**等待板端应答**：收到 `6A500004` Notify 立即 Toast 提示 **“IPv4刷新success”**，超时（2000ms）无应答或未连接则 Toast 提示 **“IPv4刷新失败（响应超时或未连接板端）”** |
| 断连复位 | 断开后立即清空显示为 `0.0.0.0` |
| 老固件兼容 | 板端没有 `6A500003`/`6A500004` 时，App **照常连接收 OBD 数据**，IP 卡片恒显示 `0.0.0.0`，点刷新 Toast 提示“IPv4刷新失败（响应超时或未连接板端）” |
| 设备名 | App 按用户配置的设备名扫描（默认 `CarHUD`），板端广播名保持不变即可 |

Android 端 Logcat 关键日志（调试用）：
```
I BleManager: UUID 校验通过！命令特征=true | IP特征=true，启用 Notify...
I BleManager: 正在订阅板端 IP 特征 (6A500004)...
I BleManager: Notify CCCD 订阅完成！连接就绪 ✔
I BleManager: 发送 get_ip 查询命令: {"ver":1,"cmd":"get_ip"} | 写入成功
D BleManager: 接收板端 IP 报文: {"ver":1,"ts":...,"eth0":"...","wlan0":"...","status":"OK"}
```

---

## 4. 板端实现步骤（Linux / BlueZ 思路）

### Step 1：在既有 GATT 服务中注册两条新特征

在您现有的 GATT Server（已含 `6A500001` + `6A500002`）代码中，补充注册：

- 特征 A：UUID `6a500003-87f4-4a7d-9c52-123456789001`，Properties = `WRITE`（带应答），No Encryption
- 特征 B：UUID `6a500004-87f4-4a7d-9c52-123456789001`，Properties = `READ + NOTIFY`，No Encryption，**附加 CCCD 描述符 `0x2902`**

**BlueZ (C/GATT API) 要点**：
- CCCD 就是 `GATT_DESCRIPTOR_PERM_READ|WRITE`、UUID `0x2902` 的描述符，BlueZ 大多会自动帮忙管理订阅状态；
- `6A500003` 注册 `GATT_CHRC_PROP_WRITE`（带应答的 Write Request，而非 `WRITE_NO_RESPONSE`）。

**Python (`bless` / `bluezero` / dbus) 要点**：
- `bless`：`Characteristic(uuid, properties=['write'], value=b'')` 与 `Characteristic(uuid, properties=['read','notify'])`，`bless` 会自动为 notify 特征生成 CCCD；
- `Notify` 通过 `characteristic.value = new_value; characteristic.notify_change()`。

### Step 2：命令写入回调

收到对 `6A500003` 的 Write Request 后：

```python
import json

def on_cmd_write(raw: bytes):
    """绑定到命令特征 6A500003 的写回调"""
    try:
        cmd = json.loads(raw.decode("utf-8"))
    except Exception:
        return  # 非法 JSON，直接忽略（BLE 栈会自动回 Write Response）

    if cmd.get("cmd") == "get_ip":
        # ★ 异步处理，避免阻塞 OBD 10Hz 推送循环
        scheduler.call_soon(respond_ip)
```

### Step 3：读取 IPv4（ifconfig 解析 + 兜底）

不同系统 `ifconfig` 输出格式有差异，正则需要兼容新旧两种：

```
新版 net-tools:
eth0: flags=4163<UP,BROADCAST,RUNNING,MULTICAST>  mtu 1500
        inet 192.168.1.100  netmask 255.255.255.0  broadcast 192.168.1.255

旧版 / BusyBox:
eth0      Link encap:Ethernet  HWaddr 00:11:22:33:44:55
          inet addr:192.168.1.100  Bcast:192.168.1.255  Mask:255.255.255.0
```

参考实现（Python，适用于带 `ifconfig` 的 Linux 板）：

```python
import re
import subprocess
import time
import json


def get_ipv4(ifname: str) -> str:
    """读取指定网卡的 IPv4；失败 / 无地址 / 网卡不存在统一返回 0.0.0.0"""
    # 1) 首选 ifconfig（兼容 inet addr: 与 inet 两种输出）
    try:
        out = subprocess.check_output(["ifconfig", ifname],
                                      stderr=subprocess.DEVNULL,
                                      text=True, timeout=1)
        m = re.search(r"\binet\s+(?:addr:)?(\d{1,3}(?:\.\d{1,3}){3})", out)
        if m:
            return m.group(1)
    except Exception:
        pass

    # 2) 兜底：ip 命令（ifconfig 不存在或新版输出变化时）
    try:
        out = subprocess.check_output(["ip", "-4", "-o", "addr", "show", "dev", ifname],
                                      stderr=subprocess.DEVNULL,
                                      text=True, timeout=1)
        m = re.search(r"\binet\s+(\d{1,3}(?:\.\d{1,3}){3})/", out)
        if m:
            return m.group(1)
    except Exception:
        pass

    return "0.0.0.0"


def build_ip_response() -> str:
    return json.dumps({
        "ver": 1,
        "ts": int(time.time() * 1000),   # 毫秒时间戳
        "eth0": get_ipv4("eth0"),
        "wlan0": get_ipv4("wlan0"),
        "status": "OK",
    }, separators=(",", ":"))
```

> 注意正则只匹配 `inet `（IPv4），不会误匹配 `inet6`。
> 如果板端用 C 语言，可同样用 `popen("ifconfig eth0")` 读取后按上述正则/字符串查找 `inet` 字段，或直接调 netlink 获取地址（更高效，但实现复杂）。

### Step 4：从 `6A500004` Notify 应答

```python
def respond_ip():
    payload = build_ip_response().encode("utf-8")
    ip_char.value = payload          # 6A500004 特征
    ip_char.notify_change()          # 触发 Notify（BlueZ/bless 写法，按实际栈调整）
```

### Step 5：回归既有功能（重要）

- 确保 `6A500002` 上 10Hz 的 OBD JSON 推送循环 **完全不受影响**；
- `respond_ip` 不要在 OBD 推送线程里同步 `ifconfig`（`subprocess` 可能耗时 10~100ms，会抖动车况推送），用独立线程/事件循环/定时器异步执行；
- 建议对 `ifconfig` 结果做 **300ms 级缓存**（若短时间重复点刷新，可复用；但不建议长时间缓存）。

---

## 5. 联调与自测清单

### 5.1 用 nRF Connect 独立自测（不依赖手机 App）

1. 扫描并连接板端，确认能看到主服务 `6A500001`，其下 3 条特征 `...0002 / ...0003 / ...0004`；
2. 打开 `6A500004` 的 Notify（写 CCCD `0x2902 = 01 00`），确认订阅成功；
3. 向 `6A500003` 写入 UTF-8 文本 `{"ver":1,"cmd":"get_ip"}`（Write Request）；
4. 应立刻在 `6A500004` 收到 Notify 的 JSON，核对：
   - `eth0` 与板端 `ifconfig eth0` 输出一致；
   - `wlan0` 与板端 `ifconfig wlan0` 输出一致；
   - 拔掉网线或 `ip link set wlan0 down` 后再查，对应字段应为 `"0.0.0.0"`；
   - `ts` 为当前毫秒时间戳。

### 5.2 与 CarHUD App 联调

1. 手机打开 CarHUD → 「BLE 目标设备名」填入**板端广播的名字** → 确认 → 开始连接；
2. 连接成功后：
   - 顶部 HUD 应照常出现 OBD 数据（验证旧功能未受破坏）；
   - 「板端IPV4」卡片**自动**显示 `eth0` / `wlan0`；
3. 点「刷新」→ 板端日志应看到再次收到 `get_ip`，App 数据刷新，并弹出 Toast **“IPv4刷新success”**；若板端无应答，2000ms 后弹出 **“IPv4刷新失败（响应超时或未连接板端）”**；
4. 断开连接（或靠近板端断电）→ App 的 IP 卡片复位为 `0.0.0.0`；
5. 电脑端可用 logcat 核对：
   ```bash
   adb logcat -s BleManager
   ```
   正常应出现：`UUID 校验通过！命令特征=true | IP特征=true`、`正在订阅板端 IP 特征 (6A500004)`、`发送 get_ip 查询命令: 写入成功`、`接收板端 IP 报文: {...}`。

### 5.3 常见问题排查表

| 现象 | 可能原因 | 排查方法 |
| :--- | :--- | :--- |
| App 连接成功后 IP 一直 `0.0.0.0` | ① 板端未实现两条新特征 ② `6A500004` 缺 CCCD ③ 应答没从 `6A500004` 发 | logcat 看 `命令特征=false / IP特征=false`；用 nRF Connect 自测 |
| 点「刷新」Toast 提示“IPv4刷新失败（响应超时或未连接板端）” | 未连接、板端未注册 `6A500003`，或收到命令但未应答/超时 | 检查命令特征是否注册为 WRITE；板端日志确认是否收到 `get_ip` 并及时 Notify |
| nRF Connect 能收到应答但 App 收不到 | 板端应答发到 `6A500002` 而非 `6A500004`；或 App 未订阅成功 | 检查 Notify 使用特征 UUID |
| 连接后很快断开 | CCCD 写入失败 / 服务发现失败 | logcat 看 `CCCD 写入失败` 或 `GATT 服务探索失败` |
| 只有一块网卡有地址 | 另一网卡无 IPv4（未连网/未启用） | 板端 `ifconfig` 确认；无地址按协议发 `"0.0.0.0"` |
| 刷新偶尔无响应 | 板端同步跑 `ifconfig` 阻塞了事件循环 | 改为异步 + 加超时 |

---

## 6. 协议变更记录

| 版本 | 日期 | 变更 |
| :--- | :--- | :--- |
| V1.1 (CarHUD V1.5) | 2026-12-18 | 新增「板端IP查询」：命令特征 `6A500003`（WRITE）+ IP 应答特征 `6A500004`（READ+NOTIFY+CCCD）；请求 `{"ver":1,"cmd":"get_ip"}`；应答 `{"ver":1,"ts","eth0","wlan0","status"}` |
