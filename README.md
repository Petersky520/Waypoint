# 迹点 (Waypoint)

[![Platform](https://img.shields.io/badge/Android-9.0%2B%20(API%2028%E2%80%9335)-3DDC84?logo=android&logoColor=white)](#从源码构建)
[![Version](https://img.shields.io/badge/Version-0.1.0-0F766E)](#)
[![License](https://img.shields.io/badge/License-GPL--3.0-blue)](LICENSE.txt)

**迹点（Waypoint）** 是一款集 **定点 / 路线位置模拟、真实跑步动力学、NFC 模拟跳转、卫星地图** 与 **内置 NewBlackbox 沙盒** 于一体的 Android 单安装包测试工具。支持 **沙盒模式、系统模式与 Root 模式** 三种运行方式，日常使用沙盒模式无需电脑、无需 Root。

> **免责声明**：本项目仅用于移动应用定位、传感器、NFC 与运动场景的开发调试与技术研究。请仅在本人设备及获得授权的测试环境中使用，切勿用于任何违规作弊、绕过风控或违法用途。

---

## 核心特性

### 1. 三种定位模拟模式
- **沙盒模式（内置 NewBlackbox 容器）**：无需 Root 与开发者选项，应用内按**真实应用名称**从本机导入或通过单个 `.apk` 文件导入虚拟副本；从主界面「启动沙盒测试应用」、沙盒管理页或 NFC 模拟页启动均自动关联当前运行中的定位与步频会话。
- **系统模式（模拟位置应用）**：通过 Android 开发者选项中的「选择模拟位置信息应用」注入系统 GPS 测试位置。
- **Root 模式**：在已 Root 设备上通过 `su` 自动授予 `MOCK_LOCATION` 权限并向多位置提供器注入模拟位置，省去反复手动切换开发者选项的步骤。

### 2. 拟真跑步动力学与路线模拟
- **定点与路线回放**：支持单点定位以及 2–500 个路径点的球面最短路径模拟，支持收藏夹与地名搜索。
- **循环控制**：支持自定义**循环次数**以及**沿路径无限循环**模式。
- **速度与步频拟真**：
  - 支持速度单位切换（`km/h` / `m/s`）与常用速度预设（步行 / 慢跑 / 跑步 / 骑行）。
  - 支持**移动速度抖动、步频抖动与路线横向微抖动**，贴近真实跑步节奏，避免机械匀速。
  - 实时遥测面板动态展示时长、累计步数、实时步频、已行里程与当前速度。

### 3. NFC 模拟与沙盒同步跳转
- 支持模拟 NFC 标签触发，并可直接携带当前正在运行的定位/步频模拟会话跳转至沙盒内目标应用。
- NFC 页面实时显示模拟会话同步状态，支持一键**「同步模拟并发送 NFC」**。

### 4. 沙盒硬件能力与多进程兼容
- 支持申请运动权限（`ACTIVITY_RECOGNITION`），并适配沙盒内应用调用**摄像头（如人脸识别）**与**指纹 / 生物识别验证**。
- 针对 Android 14–17 / HyperOS 修复多进程应用及其小程序子进程启动时的 Binder 死锁与并发服务拉起阻塞问题。

### 5. 地图底图与交互体验
- 支持**简洁地图**、**标准街道图**与 **Esri World Imagery 卫星地图** 一键切换，支持本机定位获取与 WGS-84 坐标输入。
- 全新重构的现代毛玻璃 WebView 与原生页面交互，首次启动内置交互式新手引导。

---

## 三种模式对比

| 特性 | 沙盒模式 | 系统模式 | Root 模式 |
| --- | --- | --- | --- |
| 位置作用范围 | 迹点、内置沙盒副本、主动分享的接收端 | 系统 GPS 测试位置提供器（全局） | 系统多位置提供器（全局） |
| 步频 / 累计步数 | 迹点、内置沙盒副本、主动分享的接收端 | 仅迹点内展示 | 仅迹点内展示 |
| 前置要求 | 无需 Root、无需开发者选项 | 开发者选项授权模拟位置应用 | 设备已 Root 并授予 `su` 权限 |
| 推荐场景 | 隔离测试、步频联动、NFC 跳转测试 | 常规全局 GPS 测试 | 已 Root 设备一键全局位置注入 |

---

## 快速上手

### 沙盒模式
1. 安装编译生成的 Release/Debug APK（支持 Android 9+，`arm64-v8a` / `armeabi-v7a`），首次打开可按引导完成基础授权（位置、通知、运动及按需授权摄像头）。
2. 在顶部切换至 **沙盒模式**，进入 **管理 NewBlackbox 沙盒**：
   - 点击 **从本机应用导入**（按应用名称选择非系统单包应用）或 **选择单个 APK 文件**（最大 512 MB，不支持拆分包 / XAPK / APKS）。
   - 也可点击 **使用内置测试表** 加载随包内嵌的「迹点测试表」验证位置与步数读取。
3. 返回地图页设置坐标或绘制路线，按需配置速度、单位、步频、循环次数/无限循环与抖动参数，点击 **开始模拟**。
4. 点击 **启动沙盒测试应用** 直接启动已导入副本，或在 **NFC 模拟** 中选择目标副本触发 **同步模拟并发送 NFC**；模拟期间可通过通知栏或主界面随时暂停、继续或停止。

### 系统模式与 Root 模式
- **系统模式**：在手机「设置 → 开发者选项 → 选择模拟位置信息应用」中选中「迹点」，切回应用选择「系统模式」即可开始模拟。结束后请点击停止并按需恢复系统设置。
- **Root 模式**：在顶部模式菜单切换到「Root 模式」，按提示授予 Root 权限后即可自动配置权限并开始模拟。

---

## 项目结构

```text
Waypoint/
├── app/                     # 主应用（WebView 地图界面、模拟引擎、Root 模式、原生页面）
├── sandbox/                 # 沙盒封装层（NewBlackbox 管理界面、NFC 模拟、会话同步服务）
├── NewBlackbox/             # 内置虚拟化框架（Bcore / compiler / black-reflection）
├── probe/                   # 内置「迹点测试表」样本（构建时自动打入 app assets）
├── receiver/                # 外部兼容应用接收会话的参考示例
├── web/                     # 地图与控制面板前端源码（构建产物输出至 app/src/main/assets/app.js）
├── tests/                   # Web UI 自动化回归测试
└── tools/                   # 构建与验证脚本
```

---

## 从源码构建

### 环境要求
- **JDK**：17
- **Android SDK**：`compileSdk 35` / `targetSdk 35` / `minSdk 28`
- **Build Tools**：`35.0.0`
- **NDK**：`29.0.13846066`（用于编译 `NewBlackbox/Bcore` 原生库）
- **Node.js**（可选，仅在修改 `web/` 前端源码时需要）

### 1. 构建前端资源（修改 `web/` 后执行）
仓库已包含预构建好的 `app/src/main/assets/app.js`。若修改了 `web/main.js` 或 `web/basemap.js`，请先重新打包前端：

```bash
cd web
npm ci
npm run build
cd ..
```

### 2. 编译 Debug APK
```bash
./gradlew :app:assembleDebug
```
产物位于 `app/build/outputs/apk/debug/app-debug.apk`。

### 3. 编译签名 Release APK
仓库不包含任何签名密钥。如需构建签名 Release 包，请在项目根目录创建 `keystore.properties`（已被 `.gitignore` 忽略）：

```properties
storeFile=waypoint-release.jks
storePassword=your_store_password
keyAlias=your_key_alias
keyPassword=your_key_password
```

然后执行：
```bash
./gradlew :app:assembleRelease
```
产物位于 `app/build/outputs/apk/release/app-release.apk`。

### 4. 运行单元测试与静态检查
```bash
./gradlew :sandbox:testDebugUnitTest :app:testDebugUnitTest :app:lintDebug :sandbox:lintDebug :probe:lintDebug
```

---

## 外部兼容应用会话接口（可选）

如需让自有调试应用在容器外直接读取迹点的实时模拟会话，可参考 `receiver/src/main` 注册以下 `intent-filter`：

```xml
<intent-filter>
    <action android:name="dev.waypoint.mock.SANDBOX" />
    <category android:name="android.intent.category.DEFAULT" />
    <data android:scheme="content" android:host="dev.waypoint.mock.session" />
</intent-filter>
```

通过主应用的「本机应用 → 分享本次模拟并打开」启动后，Intent 的 `data` 为带临时只读权限的随机 `content://` URI；在后台线程调用 `ContentResolver.query()`，首行 `snapshot` 列即包含实时模拟 JSON（含 `plan.points`、`lat`、`lon`、`speedMps`、`bearing`、`elapsed`、`steps`、`distance`、`paused`、`arrived` 等字段）。停止模拟后主应用会立即撤销该 URI 的读取权限。

---

## 安全与隐私说明

- **沙盒隔离边界**：内置沙盒副本与迹点主应用共享 Android UID、文件存储边界及已授予的系统权限。请仅导入可信的测试应用，切勿在沙盒内分析未知来源 APK。
- **数据存储**：收藏点、路线、偏好设置均仅保存在本机，无任何云端账户或遥测上传。
- **在线地图与署名**：
  - 街道 / 简洁底图数据 © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright)，使用 [OpenFreeMap](https://openfreemap.org/) 与 [OpenMapTiles](https://openmaptiles.org/)。
  - 卫星底图使用 [Esri World Imagery](https://www.arcgis.com/home/item.html?id=10df2279f9684e4a9f6a7f08febac2a9) 在线瓦片服务。
  - 前端依赖许可详见 `app/src/main/assets/vendor/libs.LICENSE`。

---

## 开源许可与致谢

- 本项目基于并修改自上游 [NewBlackbox](https://github.com/ALEX5402/NewBlackbox) 与 [kail_location](https://github.com/Petersky520/kail_location) 等开源组件，详细上游版本、修改范围与依赖清单见 [THIRD_PARTY.md](THIRD_PARTY.md)。
- 本项目按 **GNU General Public License v3.0 (GPL-3.0)** 协议开源，完整条款见 [LICENSE.txt](LICENSE.txt)。软件按“原样”提供，不作任何明示或暗示担保。
