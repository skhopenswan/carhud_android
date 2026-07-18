# 🚗 CarHUD — 极简车载 LED 沉浸式全局悬浮仪表盘 (Android 15 & 16 / Win10)

**CarHUD** 是一款极其硬核、充满科技感的高对比度车载副屏幕 HUD 系统。

通过 Windows 10 笔记本电脑（利用 Python 库）通过物理 USB-OBD线 实时读取您爱车（开发实测于：2017款迈锐宝）ECU 的实时诊断数据，并转换为高频 BLE GATT 蓝牙广播，发送至您的小米 15 (Android 15) 手机。手机端无缝呈现超酷的车况仪表，并支持**全局手势穿透半透明悬浮**功能！

---

## ✨ 核心亮点功能

1. **📱 零阻碍沉浸式内联 HUD**：打开 App，最上半屏幕即为全格科技青高对比度仪表盘，自动适配 Android 15 & 16 强制的边到边沉浸（Edge-to-Edge），绝不遮挡系统提示条，**极度支持分屏/小窗模式下的最大 2.5 倍自由字体缩放 (Font Scale)**。
2. **🧙 全局穿透半透悬浮窗 (WindowManager-Overlay)**：
   - 可以在**高德地图、微信、视频播放器**等任意第三方软件最高层半透明漂浮！
   - 采用 `NOT_FOCUSABLE` 过滤等级，**绝对不会拦截屏幕后面的正常划拉手势，不阻碍高德导航或微信打字**。
   - 支持沿屏幕拖动，松手触发自动磁吸（Magnet Snapping）贴边。
3. **💾 样式与设置永久闪存保存**：所有拉动的 Alpha 透明度滑块、缩放比滑块、深色日夜主题开关、位置锁状态在退出和重启手机后原档常驻，无需反复调节。
4. **🛡️ 热切后台进程保活**：加入 uniquesingleTask 主干与拦截返回键切入后台保活（moveTaskToBack），确保行车途中即便切换回主屏看信息，后台连接也决不重置断连。
5. **🩸 离线数据仿真模拟器 (Mock Mode)**：内置一套 10Hz 跳动的极其仿真的 6AT 迈锐宝物理车速/涡轮/转速/节气门联动机理，没有连到 OBD 或 PC 连接时，打开 mock 即可一秒查看悬浮炫酷表现，闭环体验极佳！

---

## 📂 项目工程开源说明

为了方便您与后来的开发者极速部署，本项目配备了完整详细的开发者说明全家桶：

- ⚙️ **Windows Python 采集端配置 & 迈锐宝调试注意手册**（含亏电防护指南）：  
  [PC 采集端开发与调试手册 (Markdown)](.artifacts/2c361f25-1158-4e70-b380-612843fbda2d/pc_python_obd_development_manual.artifact.md)
- 📲 **Android 端各包名结构、如何新增一个 OBD 展示字段的在 4 步指导**：  
  [Android 客户端二级开发与维护手册](.artifacts/2c361f25-1158-4e70-b380-612843fbda2d/comprehensive_developer_manual.artifact.md)
- 🛠️ **小米手机连接、开发者调试、以及 APK 提取一键运行指南**：  
  [装机保姆运行指南](.artifacts/2c361f25-1158-4e70-b380-612843fbda2d/walkthrough.artifact.md)

---

## 📦 如何在手机上零门槛安装？

我们直接将该项目编译生成的 **最新版、绿色、离线安装包 (APK)** 归档分享在下面的路径中。您只需将下述文件拷入手机直接点击安装，选择“仍要安装”即可：

👉 **离线安装包绝对路径（请在您的电脑上提取）：**
```
app/build/outputs/apk/debug/app-debug.apk
```

---

## 🛠️ 下一步：如何上传至我的个人 GitHub？

我们建议您在电脑上安装好原生的 **Git Command**，并打开 Windows 终端执行几步，即可一键推送：

1. **打开您的个人 GitHub 创建新库**：
   - 命名为：`CarHUD` (或您喜欢的名字)
   - 保持所有 checkbox（不要勾选 README / .gitignore 等，我们已经为您精细配置过了）为默认，直接点击 **Create Repository**。

2. **在电脑上调出 PowerShell 运行以下指令**：
   ```bash
   cd D:/01_proj/carhud/android_apk/studio_src
   
   # 初始化仓库
   git init
   
   # 添加全部极具价值的代码、文档与最新编译的离线安装包 APK
   git add .
   
   # 登记本次具有里程碑意义的提交
   git commit -m "feat: complete CarHUD V1.2.1 immersive HUD, background keepalive, SharedPreferences persistent storage, and Android15 Float Overlay bug fixed"
   
   # 绑定您的远程 Github 库
   git branch -M main
   git remote add origin https://github.com/您的用户名/CarHUD.git
   
   # 将其一键推送到您的个人 Github 空间！
   git push -u origin main
   ```
