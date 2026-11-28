# HyperAgent

**把电脑上正在跑的 AI Agent 实时状态、额度与提醒，带到小米 HyperOS 超级岛与背屏。**

> 本项目基于开源项目 **[fengyinxqy/rear-screen-status（背屏亮点）](https://github.com/fengyinxqy/rear-screen-status)** 深度二次开发，在保留免 Root Shizuku 背屏方案与长轮询架构的基础上，全面新增 **HyperOS 3/4 超级岛焦点通知**、**REAREye 小米背屏动态三卡（像素小螃蟹 / AI 能量舱 / PC 硬件）**、**Miuix & Material 3 双外观主题**、**内置 3 套桌面图标切换** 以及 **Codex / Antigravity 额度与关键事件提醒**。

[![Release](https://img.shields.io/github/v/release/Kettycard/HyperAgent)](https://github.com/Kettycard/HyperAgent/releases/latest)
[![License](https://img.shields.io/badge/license-MIT-2ea44f)](LICENSE)
[![Android](https://img.shields.io/badge/Android-11%2B-3ddc84)](https://developer.android.com)
[![HyperOS](https://img.shields.io/badge/HyperOS-3%20%2F%204-3b82f6)](https://hyperos.mi.com)

---

## 真机实拍效果

### 主屏超级岛 · 多状态通知 · 个性化设置

| 桌面顶部超级岛（桌面已模糊处理） | 多状态通知中心焦点卡片 | 设置页 & 3 套内置桌面图标 |
|:---:|:---:|:---:|
| <img src="docs/screenshots/island-pill.png" width="240" alt="HyperOS 超级岛胶囊"> | <img src="docs/screenshots/notification-shade.png" width="240" alt="多状态通知中心焦点卡片"> | <img src="docs/screenshots/settings-icons.png" width="240" alt="设置页与内置应用图标切换"> |

### 小米背屏效果（976×596）

| 像素小螃蟹状态卡 | Agent 流光进度卡 | PC 硬件监控卡 |
|:---:|:---:|:---:|
| <img src="docs/screenshots/rear-pet.png" width="260" alt="背屏像素小螃蟹状态卡"> | <img src="docs/screenshots/rear-agent.png" width="260" alt="背屏 Agent 流光进度卡"> | <img src="docs/screenshots/rear-pc.png" width="260" alt="背屏 PC 硬件监控卡"> |

---

## 核心特性

- **HyperOS 3 / 4 原生超级岛 & 焦点通知**
  - 采用小米官方 `param_v2` 协议（`iconTextInfo` + `progressInfo` + `hintInfo`），在超级岛与下拉通知中心渲染放大版像素小螃蟹、彩色高亮状态标题与渐变能量进度条。
  - **锁屏纯净不打扰**：待机与正常开发中锁屏静默，仅在 **需要审批 / 提问、任务突然停止、任务完成、到达 `resets_at` 额度恢复** 时在锁屏弹出提醒（支持轻震动）。
  - 可在设置页自由开启/关闭「超级岛显示电脑 CPU / GPU」。

- **REAREye 小米背屏动态三卡常驻（支持 MAML 2.0）**
  - 接入 **[REAREye](https://github.com/killerprojecte/REAREye)**（`hk.uwu.reareye`）推送三张独立可滑动背屏卡片：
    1. **Agent 动态卡片**：默认「像素小螃蟹（多彩动态）」，内置「珊瑚蟹 / 翡翠蟹 / 极光蟹」3 套皮肤，同时保留「行动胶囊 / 极简细线 / 双子玻璃 / 流光进度」共 5 套风格切换；
    2. **AI 能量舱额度页**：独立展示 Codex 5h 窗口剩余百分比、重置时间与 7 天周用量；
    3. **PC 硬件页**：实时展示主机名、CPU、内存、GPU 占用、显存与温度。
  - 无 Root / 未装 REAREye 时，仍可启用原版 **Shizuku 免 Root 背屏面板**（`am display move-stack` 到 `display 1`）。

- **双主题 UI & 内置 3 套可切换应用图标**
  - 支持在 **Miuix（澎湃原生）** 与 **Material Design 3（动态取色）** 两套界面风格之间实时切换。
  - 内置「像素小螃蟹」「终端星芒」「极光能量」3 套自适应桌面图标，在设置页一键切换。

- **PC 端多 Agent 与额度采集**
  - `tools/statusd.py` 自动扫描 **Codex / Antigravity / Claude Code / DSH** 会话、5h 与周额度 `resets_at`、限流与审批状态，以及本机 CPU / 内存 / GPU 指标，支持 `GET /status.json?wait=8&since=...` 亚秒级长轮询与 `POST /push`。
  - 提供单文件 Windows 托盘程序 `RearStatusDaemon.exe`（`tools/tray_app.py` + `tools/build_exe.ps1`）。

---

## 快速开始

### 1. 下载成品（推荐）
前往 **[Releases](https://github.com/Kettycard/HyperAgent/releases/latest)** 下载：
- 手机端：`HyperAgent-v6.8.apk`
- PC 端（Windows）：`RearStatusDaemon.exe`

### 2. PC 端启动状态服务
双击运行 `RearStatusDaemon.exe`（或通过 Python 运行）：

```bash
python tools/statusd.py --bind 0.0.0.0
```

默认 HTTP 端口为 `8770`，手机端在 App 设置页填入 `http://<电脑局域网IP>:8770/status.json` 即可。

### 3. 手机端配置
1. 安装 `HyperAgent-v6.8.apk`，开启通知权限与悬浮通知/焦点通知权限；
2. 建议在系统应用设置中开启 **自启动**、省电策略设为 **无限制** 并在近期任务加锁；
3. 若使用 **REAREye 背屏卡片**：在 LSPosed 中激活 [REAREye](https://github.com/killerprojecte/REAREye) 并授予 HyperAgent 访问权限；
4. 若使用 **免 Root 背屏面板**：安装并启动 [Shizuku](https://shizuku.rikka.app/) 并在 App 中授权。

---

## 状态协议

```json
{
  "active": 1,
  "status": "developing",
  "agents": ["antigravity"],
  "detail": "demo-project",
  "updated": "2026-11-28T21:10:18+08:00",
  "quota": {
    "codex": { "available": true, "used_percent": 32, "remaining_percent": 68, "resets_at": 1795880940, "weekly_used_percent": 16, "plan": "plus", "limited": false }
  },
  "alert": null,
  "pc": {
    "host": "Mio", "cpu_percent": 18, "mem_percent": 60, "mem_used_gb": 18.5, "mem_total_gb": 31.1,
    "gpu_available": true, "gpu_name": "RX 9070 GRE", "gpu_percent": 12, "vram_used_gb": 4.5, "vram_total_gb": 11.9, "gpu_temp_c": 46
  }
}
```

---

## 构建与测试

需要 JDK 17、Android SDK 36 与 Python 3.10+（构建说明见 [docs/build.md](docs/build.md)）：

```bash
# 构建签名 APK（默认 VERSION_CODE=66 / VERSION_NAME=6.8）
bash build.sh

# PC 端 daemon 端到端测试
python tests/test_statusd.py

# Android 状态解析单测
javac -encoding UTF-8 -cp .toolchain/dl/json-20250107.jar -d tests/out \
  app/src/com/dsh/rearscreen/data/AgentState.java tests/ParserTest.java
java -cp ".toolchain/dl/json-20250107.jar;tests/out" ParserTest

# 打包 Windows 单文件托盘 EXE（需 pyinstaller、pystray、pillow、psutil）
powershell -ExecutionPolicy Bypass -File tools/build_exe.ps1
```

---

## 参考项目与致谢

本项目在开发与重构过程中参考或使用了以下优秀开源项目（完整依赖许可清单见 [docs/third-party.md](docs/third-party.md)）：

| 项目 | 用途与参考部分 | 开源许可 |
|---|---|---|
| **[rear-screen-status（背屏亮点）](https://github.com/fengyinxqy/rear-screen-status)** | **上游基础项目**：提供免 Root 背屏面板、Shizuku 上屏机制与 PC 长轮询 daemon 基础框架 | MIT |
| **[REAREye](https://github.com/killerprojecte/REAREye)** | 小米背屏增强模块，提供背屏动态卡片注册与实时数据推送接口 | GPL-3.0 |
| **[Miuix](https://github.com/compose-miuix-ui/miuix)** | HyperOS 原生风格 Jetpack Compose / KMP UI 组件库 | Apache-2.0 |
| **[HyperIsland-ToolKit](https://github.com/D4vidDf/HyperIsland-ToolKit)** | 小米 HyperOS 超级岛 / 焦点通知 `param_v2`、`iconTextInfo`、`progressInfo` 等协议结构参考 | GPL-3.0 |
| **[Shizuku](https://github.com/RikkaApps/Shizuku)** & **[Shizuku-API](https://github.com/RikkaApps/Shizuku-API)** | 免 Root Shell 权限授权框架与 Android IPC SDK | Apache-2.0 / MIT |
| **[mi-back-screen](https://github.com/totallynotkasai/mi-back-screen)** | 小米背屏 `am display move-stack` 上屏思路参考 | MIT |
| **Claude Code（Clawd）** | 像素小螃蟹宠物形象视觉灵感参考 | — |

---

## 隐私声明

- PC 端 daemon 仅读取本机 Agent 会话状态、额度元数据与硬件读数，**不采集、不上传对话正文**。
- HTTP 服务默认绑定 `127.0.0.1`，开放给手机访问时请仅在可信局域网内使用，切勿暴露至公网。
- 本项目与小米、Anthropic、OpenAI、Google 均无隶属关系。原创代码采用 [MIT](LICENSE) 开源许可。
