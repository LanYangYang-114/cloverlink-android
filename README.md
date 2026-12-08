<div align="center">

# CloverLink

简体中文 | [English](README_en.md)

在 Home Assistant 中管理你的安卓手机和平板。

</div>

CloverLink 把安卓手机、平板通过 ESPHome 接入 Home Assistant，适用于将旧设备改造为时钟、音乐播放器或智能控制面板等情景。

支持 **Android 5.0（API 21）及以上**

- **诊断**：连通性、IP 地址、电池电量、电池状态、正在充电和外部供电。
- **音乐**：播放 HTTP(S) 音频，支持暂停、继续、停止、音量和静音；独立实体显示标题、时长。不提供视频、封面或播放器内的进度条。
- **屏幕**：调整屏幕亮度，切换“自动亮度”开关，或控制屏幕开启和关闭。
- **连接**：mDNS 自动发现，支持可选的 Noise 加密；可开启开机启动，界面和实体名称随 Android 语言切换（中／英）。

## 快速开始

1. 安装 `cloverlink.apk`，打开 **CloverLink**，点击 **保存并启动**。
2. 在同一可信局域网内，从 Home Assistant 的 **设置 → 设备与服务** 添加发现的 ESPHome 设备，也可以手动输入手机 IP 与端口 `6053`。
3. 如需控制屏幕亮度，需要授予应用“修改系统设置”权限，如需控制屏幕开启和关闭，需要授予应用“设备管理员”权限。在公共网络上应启用 Noise 加密，不宜将端口暴露到公网。

## 截图

**Home Assistant 设备页**：播放器、屏幕亮度、曲目传感器与诊断信息。

<img src="assets/home-assistant-device.png" alt="Home Assistant 中的 CloverLink 播放器、屏幕亮度和诊断实体" width="720">

**自动化示例**：根据吸顶灯状态开关手机的屏幕亮度实体。

<img src="assets/home-assistant-brightness-automation.png" alt="通过 Home Assistant 自动化控制手机屏幕亮度" width="720">

## 文档

- [安装与 Home Assistant 设置](docs/setup.md)
- [构建、测试与发布检查](docs/development.md)
- [代码结构与 ESPHome 实体契约](docs/architecture.md)
- [权限、安全与数据](docs/security.md)
- [版本记录](CHANGELOG.md)

## 致谢

感谢 ESPHome 与 Home Assistant 提供协议和集成支持。
