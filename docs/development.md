# 开发、构建与验证

[返回 README](../README.md)

## 环境与构建

将仓库根目录直接作为 Android Studio 工程打开。使用 JDK 17 或与 Gradle 兼容的 Android Studio JBR、Android SDK Platform 36 和 Build Tools 36.0.0。项目自带 Gradle Wrapper（9.5.1），Android Gradle Plugin 为 9.2.1；不需要全局安装 Gradle。SDK 路径可通过本地 `local.properties` 的 `sdk.dir` 或 `ANDROID_HOME` 设置。

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

macOS／Linux 使用同一组任务：先执行 `chmod +x gradlew`（若检出时脚本无执行位），再运行 `./gradlew`。首次构建需下载 Wrapper 发行包和依赖，缓存齐全后可追加 `--offline`。

- Debug APK：`app/build/outputs/apk/debug/cloverlink.apk`。
- JVM 测试与 Lint 报告：`app/build/reports/tests/testDebugUnitTest/index.html`、`app/build/reports/lint-results-debug.html`。
- `:app:assembleRelease` 可构建 Release APK；项目未配置生产签名，不要把调试签名当成发行签名。
- `dist/` 可保存用于交付的 APK。不要提交 APK、编译输出、调试密钥或本机缓存。

## GitHub Actions

- 推送到任意分支时运行 `:app:lintDebug` 和 `:app:testDebugUnitTest`，检查 Java 编译、Android Lint 和 JVM 单元测试。
- 推送新 Tag 时构建 Release APK，对齐、签名并验签后，将 `cloverlink.apk` 上传到同名 GitHub Release。没有对应 Release 时会自动创建；已有同名附件时不会覆盖。

首次发布前，在仓库 **Settings → Environments** 中配置 `release` 环境，在 **Environment secrets** 添加 `ANDROID_SIGNING_SECRET`，值为本地生成的 `github-actions-secret.txt` 全部内容。不要使用公开的 Variables，不要提交密钥或 Secret 文件。建议限制该环境可部署的 Tag，并妥善离线备份发行密钥；后续版本必须使用同一把密钥签名才能覆盖升级。

工作流提交并推送后，给待发布的提交创建并推送 Tag，例如 `git tag v0.1.0` 和 `git push origin v0.1.0`。Tag 不会修改 APK 中的版本号；发版前仍需在 `app/build.gradle` 更新版本。已安装调试签名 APK 的设备不能直接覆盖安装发行签名 APK，请先备份配置再卸载旧版。

## 变更检查

1. `app/build.gradle` 是 `versionName` 和 `versionCode` 的唯一来源；ESPHome 会使用生成的 `BuildConfig.VERSION_NAME`。发布新版本时递增 `versionCode`，更新版本记录，确认 APK 应用 ID、版本和 `minSdk`。例如：`aapt dump badging app/build/outputs/apk/debug/cloverlink.apk`。
2. 新 Android API 调用必须按 SDK 版本保护。新增 UI 或实体文案时同时更新 `values` 和 `values-zh`。保留已发布的实体对象 ID 和协议数字 key，详见[架构](architecture.md)。
3. 至少通过 JVM 测试和 Android Lint；修改协议或权限后，还要在 HA 与实体设备上测试。Lint 的工具链和依赖升级提示不等价于运行验证；不要仅为消除提示就提高最低安装版本。
4. 发布前确认签名、代码与依赖来源、项目许可证及第三方声明。不要提交签名文件、Noise 密钥、个人 IP／日志或带签名参数的媒体地址。

## 真机回归

- **兼容性**：覆盖 Android 5.x、至少一台老 ROM，以及带后台与前台服务限制的新版本。验收首次解锁、授权与撤销、进程结束和冷启动。安装后能手动启动不能代替真正的重启测试。
- **连接**：验证 mDNS／手动 IP、明文和 Noise；错误密钥应被拒绝。停止服务后，HA 在检测到断线时应显示已断开。
- **屏幕与授权**：未授权时不发布对应实体。启用亮度灯后验证手动与自动模式下都能 `关灯 → 亮度 0、手动 → 普通开灯恢复`。熄屏／亮屏不应解锁。
- **音乐**：打开含标题标签的局域网音频，测试暂停、继续、停止、音量和静音；确认视频轨道被拒绝，错误 URL 或网络超时可恢复。
- **诊断**：对照 Android 的电池读数。直供改装设备不要通过切断供电或重启来验证，除非确认安全且得到设备操作者同意。

可用 Python 客户端补充连接与实体测试：

```powershell
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install aioesphomeapi
.\.venv\Scripts\python.exe tools/esphome_test.py --help
```

将 `<手机IP>` 替换为实际地址后执行（不带 `--help`）。根据授权添加 `--lock-authorized`、`--brightness-authorized`，灯光模式另加 `--brightness-as-light`。设置 `CLOVERLINK_TEST_PSK` 环境变量可验证加密模式和错误密钥拒绝。`--media-url` 会主动操作播放器并在测试结束时停止，不要在设备有正在播放的媒体时使用。
