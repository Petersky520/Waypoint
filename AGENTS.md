# 迹点 1.4 · Agent 交接文档

用户只需要在手机上安装一个 APK。地图、路线、步频、NewBlackbox 管理和测试表都由迹点提供。源码分支为 [Petersky520/kail_location 的 waypoint-android](https://github.com/Petersky520/kail_location/tree/waypoint-android)，它独立于默认分支 main。

## 从空目录接手

```bash
git clone --single-branch --branch waypoint-android https://github.com/Petersky520/kail_location.git Waypoint
cd Waypoint
git branch --show-current
git rev-parse HEAD
git status --short
```

确认当前分支为 `waypoint-android`。在已有工作区先检查未提交的修改。需要复现某次交付时，记录并使用该次交付的完整提交号。用户已指定保留 main，后续提交请明确选择目标分支。

## 构建和调用

开发机需要 JDK 17、Android SDK Platform 35、Build Tools 35.0.0、NDK 29.0.13846066 和 Python 3。设置 `JAVA_HOME` 与 `ANDROID_HOME`。项目带 Gradle 8.11.1 Wrapper，使用 AGP 8.9.2。首次构建需要获取 Google Maven、Maven Central、JitPack 及 Robolectric 依赖。Linux 或 macOS 的 Bash 环境可运行下列命令。

```bash
sdkmanager "platforms;android-35" "build-tools;35.0.0" "ndk;29.0.13846066"
./tools/verify.sh
cat build/verification.json
```

- 仅编译时运行 `./gradlew :app:assembleDebug`。用户安装包为 `app/build/outputs/apk/debug/app-debug.apk`，发布测试文件可命名为 `Waypoint-1.4.apk`。
- `./tools/verify.sh` 会编译、运行主程序和沙盒测试、执行 Lint、校验签名和 APK 结构。非零退出码表示失败。成功后可读取 `build/verification.json` 中的 `apk`、`sha256`、`version`、`launcher` 和 `tests`。脚本无法验证真机，`arm_device_verified` 固定为 false。
- 依赖缓存完整且已安装匹配版本的 Gradle 时，可用 `GRADLE_BIN=gradle ./tools/verify.sh --offline`。已安装 Python Playwright 和 PATH 中的 Chromium 时，设置 `RUN_UI=1` 追加界面回归。
- 已提交编译后的界面资源。改动 `web/main.js` 或 `web/basemap.js` 后运行 `(cd web && npm ci && npm run build)`，同步提交生成的 `app/src/main/assets/app.js` 及有变化的网页许可文本。页面结构和样式分别位于同目录的 `index.html`、`style.css`。
- 主程序的包名是 `dev.waypoint.mock`，versionCode 为 5。最低 Android 9，支持 arm64-v8a 和 armeabi-v7a。内置测试表由 Gradle 从 probe 模块构建，打入 `assets/test-meter.apk`。sandbox 是 Android 库，receiver 是可选的开发示例。只分发主程序 APK。
- 调试签名私钥不入库。其他机器自动生成的调试密钥通常不能覆盖已安装的测试版。请用独立测试设备或同一签名环境验证升级，避免清除用户数据。

## 模块与改动入口

| 需求 | 位置 | 核心职责 |
| --- | --- | --- |
| 地图和操作 | web/main.js、web/basemap.js、app/src/main/assets | WGS-84 选点、卫星底图、收藏、沙盒入口 |
| WebView 与本机位置 | app/src/main/java/dev/waypoint/mock 下的 MainActivity、DeviceLocation | JS 桥、权限、实际定位、系统设置 |
| 回放和会话 | 同目录 Track、MockService、SessionProvider | 球面插值、计时计步、前台服务、只读快照 |
| 应用目录和系统安装 | 同目录 AppsActivity、ImportActivity | 查看本机应用和用户确认的系统安装流程 |
| 沙盒运行 | sandbox/src/main/java/dev/waypoint/box 下的 BoxApp、BoxActivity、Container | 进程选择、导入确认、虚拟用户 0 的副本管理 |
| 同步控制 | 同目录 Frame、PlaybackService | 读快照、验证时间与范围、同步、断开 |
| 虚拟化运行库 | NewBlackbox/Bcore，另有 compiler 和 black-reflection | 上游分支内核与 ARM 原生代码 |
| 验证 | app/src/test、sandbox/src/test、tests/ui.py、probe/src/main | JUnit、Robolectric、浏览器回归、真机测试表 |

`BoxApp` 仅在 `:sandbox`、`:black` 和虚拟客户进程 `:pN` 中初始化运行库。地图、MockService 和 SessionProvider 在主进程。BoxActivity、PlaybackService 不对外导出。独立进程仍共享同一个 Android UID，副本可能访问迹点数据、网络及授权定位。仅导入可信的授权测试应用。

## 测试数据与接口

以下为主程序内部播放计划的样例，可用于扩展 `SandboxTest` 或 `TrackTest`。

```json
{"points":[[31.2304,121.4737],[31.2324,121.4737]],"sandbox":true,"speed":4.5,"cadence":120}
```

坐标按纬度、经度排列。单点时固定位置，多点时按顺序回放。接受 1 至 500 个点，相邻间隔至少 0.5 米。速度为 1 至 200 km/h，步频为 0 至 300 步/分。样例回放 10 秒，预期主程序移动约 12.5 米、累计 20 步。暂停和到达终点后停止累加。主程序和测试表的起算时刻可能不同。

内部页面通过 `Waypoint.command("start", JSON.stringify(plan))` 请求播放，`pause` 切换暂停状态，`stop` 停止，`box` 打开内置沙盒。该桥仅供内置页面使用。外部应用通过用户选择的只读会话接口接收数据，见 [README](README.md#直接读取迹点会话的可选接口) 和 receiver 示例。项目未开放远程启动或 HTTP 控制端口。

沙盒模式下 MockService 生成随机会话，Frame 每秒读取一次快照，超过 10 秒的采样失效。容器中的模拟配置有 5 秒有效期。停止时撤销共享并清理当前配置。检查恢复问题时先对照 `sampleTime`、`elapsed`、`paused`、`arrived`。不要把真实位置、会话 URI、签名凭据或导入的应用写入仓库。

## 实机验收和待办

本次自动化基线为 34 项测试。构建、签名、界面测试和虚拟运行库的编译均无法替代 ARM 真机验收。优先在真机记录以下结果和 Android 版本、厂商、ABI。

1. 只安装主程序，检查桌面入口数量、卫星图层、定位授权和拒绝授权后的提示。
2. 进入沙盒模式，按样例播放，点击「启动沙盒测试应用 → 打开 NewBlackbox 沙盒 → 使用内置测试表」。首次使用时确认启动。测试表应显示变化的坐标，运行约 10 秒后对照步数增量。
3. 暂停、继续、到达终点并主动停止。记录通知栏停止、切后台、锁屏及系统回收进程时的表现。区分主程序进度和副本实际收到的数据。
4. 在可信的单包测试应用上验证导入、启动、停止和移除。确认原应用数据未被删除。旧版独立沙盒数据不会自动迁移。拆分安装包、厂商服务和不同传感器实现均存在兼容性差异。

已知限制包括真机兼容性待验、沙盒与主程序共用权限、在线地图依赖网络。系统模式使用 Android 模拟位置授权，可能影响其他应用。两种模式均不改写系统计步器。

## 许可证及交付检查

上游模块来自 [Kail Location 固定版本](https://github.com/noellegazelle6/kail_location/tree/7c5116a266c5fb1d81c77e8b25a3aaba97717349/NewBlackbox)。保留 [LICENSE.txt](LICENSE.txt)、[THIRD_PARTY.md](THIRD_PARTY.md) 以及沙盒内的许可副本。交付时附上对应源码、提交号、校验结果与尚未验证的真机项目。构建输出、调试签名、个人配置、缓存和用户 APK 不纳入 Git。
