# 第三方依赖、参考项目与致谢

## 参考项目

- **[rear-screen-status（背屏亮点）](https://github.com/fengyinxqy/rear-screen-status)**：本项目上游基础仓库（MIT 许可），提供免 Root 背屏面板、Shizuku `am display move-stack` 上屏与长轮询 daemon 框架。
- **[REAREye](https://github.com/killerprojecte/REAREye)**（`hk.uwu.reareye`）：小米背屏增强模块，用于实现小米背屏 MAML 2.0 动态卡片注册与实时推送。
- **[HyperIsland-ToolKit](https://github.com/D4vidDf/HyperIsland-ToolKit)**：HyperOS 超级岛 / 焦点通知 `param_v2`、`iconTextInfo`、`progressInfo`、`hintInfo` 协议字段参考（仅作协议规范参考，不随本项目分发源码）。
- **[mi-back-screen](https://github.com/totallynotkasai/mi-back-screen)**：背屏上屏实现参考，不是运行依赖（MIT 许可）。

## Android 端构建与运行依赖

- **[Miuix](https://github.com/compose-miuix-ui/miuix)**（`top.yukonga.miuix.kmp:miuix-ui-android`、`miuix-preference-android` 0.9.4）：HyperOS 原生风格 Jetpack Compose UI 组件库（Apache-2.0 许可）。
- **[AndroidX & Jetpack Compose Material 3](https://developer.android.com/jetpack/androidx)**（`activity-compose`、`material3`、`material-icons-core`、`ui-tooling-preview`）：Material Design 3 动态取色界面与组件（Apache-2.0 许可）。
- **[Shizuku](https://github.com/RikkaApps/Shizuku)**：手机端独立运行依赖，经用户授权提供 shell 能力（Apache-2.0 许可，不随本项目分发）。
- **[Shizuku API](https://github.com/RikkaApps/Shizuku-API)**：Android 端构建依赖（13.1.5 的 api、provider、aidl、shared；MIT 及版权声明见 [licenses/Shizuku-API.txt](licenses/Shizuku-API.txt)）。
- **[JSON-java 20250107](https://github.com/stleary/JSON-java/tree/20250107)**：仅供桌面 JVM 解析测试（Public Domain）。
- **[Android SDK](https://developer.android.com/tools)**：本机构建工具，不随仓库分发，适用 Android SDK 条款。

## PC 端工具依赖（可选打包）

- **[psutil](https://github.com/giampaolo/psutil)**（BSD-3-Clause）：Windows CPU / 内存占用采集。
- **[Pillow](https://github.com/python-pillow/Pillow)**（HPND / MIT-CMU）：托盘图标生成与多分辨率应用图标处理。
- **[pystray](https://github.com/moses-palmer/pystray)**（LGPL-3.0）：Windows 系统托盘菜单。
- **[PyInstaller](https://github.com/pyinstaller/pyinstaller)**（GPL-2.0-with-bootloader-exception）：打包单文件 `RearStatusDaemon.exe`。

本项目原创代码采用 [MIT](LICENSE) 许可，MIT 许可不替代各第三方项目原有许可。
