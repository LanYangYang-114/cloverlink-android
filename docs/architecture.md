# 架构与 ESPHome 实体契约

[返回 README](../README.md)

## 模块

Android 源码位于 `app/src/main/java/top/lyyweb/cloverlink/`，不依赖另一个应用提供服务。

| 文件 | 职责 |
| --- | --- |
| `MainActivity`、`Config` | 原生 Android 设置界面；应用私有配置存储设备身份、Noise 密钥、启动和亮度选项。 |
| `BootReceiver`、`LinkService` | 处理开机／覆盖更新，维持前台桥接服务；读取设备快照，将 ESPHome 控制命令投递到主线程。 |
| `Device`、`LockAdmin`、`BrightnessLight` | 读取电池、网络和显示配置；调用系统亮度、锁屏与唤醒接口；保存和恢复灯光亮度预设。 |
| `Player` | Android `MediaPlayer` 与 `MediaSession`。播放状态在主线程维护，标题解析在有界后台线程中进行。 |
| `EspDiscovery` | 使用 Android NSD 注册 `_esphomelib._tcp.local.`，只广播发现信息，不广播密钥。 |
| `EspServer`、`EspProto`、`EspTransport`、`EspPlain`、`EspNoise` | TCP `6053` 的 ESPHome Native API 子集；读取受限的帧、处理 Protobuf 消息、解析实体指令，支持明文或经 PSK 认证的 Noise。 |

服务大约每秒读取一次 Android 状态；ESPHome 会话在订阅后按变化发送状态。客户端数量、帧大小与控制队列有上限；权限或实体模式变化时关闭旧会话，让客户端重新请求实体列表。连通性标记为 ESPHome `is_status_binary_sensor`，HA 可在断线后更新状态，不需要设备离线后继续发包。

设备首次运行时生成并保存本地随机标识，从中派生 mDNS 节点名和 ESPHome 所用的本地虚拟 MAC，**不读取实际网卡 MAC**。修改友好名称不应改变该标识；清空应用数据、卸载重装或更换包名会生成新的标识。`cloverlink.android` 是 ESPHome 项目标识，与 Gradle 项目和 Android 应用 ID 用途不同。上报的 ESPHome 兼容版本提示也与 CloverLink 应用版本不同。

## 实体契约

`object_id` 是协议层对象名，不是 HA UI 中最终生成的 `entity_id`。改译名不应改变 key 或 `object_id`，改 key 会影响既有配置。表中诊断顺序用于文档展示，不承诺 HA 设备页排序。

| Key | Object ID | 类型 | 发布条件 |
| ---: | --- | --- | --- |
| 15 | `connectivity` | 二值连通性诊断 | 始终 |
| 1 | `ip` | 文本诊断 | 始终 |
| 2 | `battery` | 数值诊断（%） | 始终 |
| 3 | `battery_status` | 文本诊断 | 始终 |
| 4 | `charging` | 二值诊断 | 始终 |
| 5 | `plugged` | 二值诊断 | 始终 |
| 6 | `brightness` | 数值（0–255） | 可修改系统设置，且没有启用灯光模式 |
| 7 | `auto_brightness` | 开关 | 可修改系统设置，且没有启用灯光模式 |
| 8 | `screen` | 开关 | 已启用设备管理器锁屏授权 |
| 11 | `player` | 播放器 | 始终 |
| 13 | `media_duration` | 数值（秒） | 始终；未知时标记无数据 |
| 14 | `media_title` | 文本 | 始终；无曲目时标记无数据 |
| 16 | `screen_backlight` | 亮度灯光 | 可修改系统设置，且启用了灯光模式 |

协议 key `9`、`10`、`12` 为保留值，不分配给实体。新增字段或控制前对照 ESPHome 的 [`api.proto`](https://github.com/esphome/esphome/blob/dev/esphome/components/api/api.proto) 和 [API 开发文档](https://developers.esphome.io/architecture/api/)，在 `app/src/test` 更新协议测试，并用真实 HA 连接验证。
