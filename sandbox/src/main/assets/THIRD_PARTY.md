# 迹点 1.4 的沙盒源码与许可

本版本使用 [Kail Location](https://github.com/noellegazelle6/kail_location/tree/7c5116a266c5fb1d81c77e8b25a3aaba97717349/NewBlackbox) 的 NewBlackbox 模块，保留原作者及贡献者的权利和源文件中的归属说明。Kail 项目引用 [ALEX5402/NewBlackbox](https://github.com/ALEX5402/NewBlackbox)。来源提交为 7c5116a266c5fb1d81c77e8b25a3aaba97717349。包含 Bcore、black-reflection 与 compiler。此修改版按 GNU GPL 第 3 版提供，见 LICENSE.txt。允许依照许可复制、修改和再分发。软件按原样提供，不作担保。与二进制配套的源码文件为 Waypoint-1.4-source.zip。

2026-12-14 迹点修改内容

- 适配本工程的 Gradle、SDK 35、NDK r29、依赖及启动页。保留 ARM64 与 ARMv7 原生库构建。
- 限制沙盒宿主权限及组件导出，删除远程日志转发、外部初始化入口、部分环境伪装代码，禁用 VPN、常驻守护服务及其他非必要配置。容器服务不可用时拒绝以宿主应用的查询结果代替虚拟安装或启动入口。
- 定位与传感器会话保存在内存中，增加过期处理、坐标日志脱敏、定位时间与精度，以及 Android 12 起的模拟位置标记。兼容旧版 Parcel。调整传感器管理器的复用、监听释放、重复计数及暂停恢复。
- 将 NewBlackbox 宿主改为内置库，管理页面和同步服务运行在 :sandbox 进程。调整启动器及文件提供器的进程，保留单一桌面入口。测试表随主应用打包，只在虚拟环境中加载。完整构建步骤见 README.md。

引用组件包括上游附带的 Dobby 静态库、xDL、empty.jar、junit.jar 和通过 Gradle 引入的 FreeReflection 及 AndroidX。原项目附带的二进制依赖按原样保留。网页组件和地图归属见 README.md 和 app/src/main/assets/vendor/libs.LICENSE。
