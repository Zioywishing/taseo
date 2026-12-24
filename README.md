# Taseo

独立包名（`com.miaospring.taseo`）的极简、低维护 Android 移动 AI 工作站：将 `PRoot + 标准 Debian arm64 + Paseo Daemon 内置 Web UI` 缝合为单个傻瓜式 APK（Release **3.7 MB**，Debug **4.8 MB**），并通过**零长期状态、可热更新**的统一 Paseo 插件 **`taseo-control` (`v0.2.0`)** 管理主流 Coding Agent、标准环境变量 API 密钥与 PRoot 存储空间。

## 设计原则

- **轻维护、靠社区、只做缝合**：不 Fork Termux、不 Fork Paseo 前端、不维护各 Agent 私有配置文件解析器或独立凭证数据库。
- **标准 Linux 布局**：Android PRoot 仅做最基础的系统挂载（`/dev`、`/proc`、`/sys`、`/dev/shm`、伪 `/proc`、`/opt/taseo-scripts`、`/opt/taseo-plugin`），不再按 Agent 硬编码拆分子目录挂载；所有 Agent 与工作区自然运行在标准 Debian rootfs 中。
- **插件零长期状态**：
  - 所有 Provider 的安装状态、可用模型与诊断均直接通过 Paseo SDK（`providers.snapshot` / `listModels` / `diagnostic`）动态读取。
  - API 密钥直接以标准 POSIX 环境变量（`DEEPSEEK_API_KEY` / `OPENAI_API_KEY` / `OPENROUTER_API_KEY` / `OPENCODE_API_KEY`）动态读写 Paseo 自身的 `config.json`（`agents.providers.<id>.env`）并热重载，不额外保存 `vault.json` 影子库。
  - 若需要安装更多 Provider（如 Claude Code、Gemini CLI 等），直接让当前 Agent 在 Debian 环境中按官方方式安装，Paseo 会自动动态发现。

## 目录结构

- `android/` — 独立 Android 壳工程（Kotlin + Gradle，仅 `arm64-v8a`，`targetSdk 34`，全屏 WebView + 纯状态通知栏）
- `plugin/` — 零长期状态的 Paseo 插件 `taseo-control`（纯 TS / React Native，4 个原生二级页面：`Taseo 控制中心`、`Agent 详情`、`API 密钥配置`、`实时/引擎日志`）
- `THIRD_PARTY_NOTICES.md` — 第三方二进制与开源许可证声明（PRoot GPL-2.0、talloc LGPL-3.0 等）

## 核心能力

1. **4 个官方标准安装 Agent（全支持 Paseo 原生点击升级）**：
   - **Pi**：`npm install -g @earendil-works/pi-coding-agent`（Paseo 原生 `pi update --self`）
   - **Codex**：`npm install -g @openai/codex`（Paseo 原生 `codex update`）
   - **OpenCode (V2)**：官方 V2 安装器 `opencode.ai/v2/install`（Paseo 原生 `opencode upgrade`）
   - **Oh My Pi (`omp`)**：官方签名安装器 `omp.sh/install`（Paseo 原生 `omp update`）
2. **实时安装进度与防失联体验**：
   - 服务端托管后台安装任务（退出或切换页面不中断），提供分步骤清单、进度条、实时秒表计时、页内可滚动终端流式输出、4 秒静默心跳与顶部跨 Tab 常驻进度条。
3. **常用模型商标准环境变量预设**：
   - 内置 **DeepSeek**、**OpenAI**、**OpenRouter**、**OpenCode Go** 四个预设，支持在线 `/models` 接口测通、按 Agent 勾选生效并热重载 Paseo，同时动态只读展示用户或 AI 自行配置的其他环境变量密钥。
4. **轻量环境视图**：
   - 展示 PRoot Linux 环境已占存储空间、手机剩余可用空间、系统/Node/Paseo 版本与活跃进程数；提供清缓存、刷新 Provider、脱敏引擎日志、升级 Paseo CLI 与重启本地引擎。
5. **7 阶段可恢复初始化 & 本地强鉴权**：
   - 固定版本 Debian rootfs（SHA-256 校验 + JVM 安全解压）→ 国内多镜像回退系统依赖 → Node v22.20.0 → `@getpaseo/cli@0.22.4`（预编译 `node-pty`）→ 默认配置与内置插件 → 守护进程启动。
   - 仅监听 `127.0.0.1`，默认关闭 Relay 与本地离线语音模型，随机 48 位 `PASEO_PASSWORD` 鉴权。

## 真机模拟器实测矩阵（Pixel 6 · Android 15 / arm64）

| 项目 | 实测结果 |
|---|---|
| Pi (`1.11.0`) | 官方标准 `npm install -g` + 实时进度条 + 纯 Paseo `DEEPSEEK_API_KEY` 跑通真实对话并创建文件 |
| OpenCode V2 (`v2.6.7`) | 官方 V2 脚本安装 + 跨版本 `opencode upgrade` (`2.6.6 -> 2.6.7`) + 纯 Paseo `DEEPSEEK_API_KEY` 跑通真实对话 |
| Oh My Pi (`v19.8.14`) | 官方验签脚本安装 + 跨版本 `omp update` (`19.8.13 -> 19.8.14`) + 纯 Paseo `DEEPSEEK_API_KEY` 跑通真实对话 |
| Codex (`0.180.0`) | 官方 `npm install -g @openai/codex` + Android PRoot 真实对话验证通过 |
| 插件前端规范 | `tsc --noEmit` 0 错误、Paseo RN DOM 静态审计 `DOM_AUDIT_CLEAN`、全页面真机截图验收通过 |

## 构建与校验

```bash
# 1. 插件类型校验
cd plugin
npm install
npm run typecheck

# 2. 构建 Android APK（自动同步 plugin 到 APK assets）
cd ../android
./gradlew :app:assembleDebug :app:assembleRelease
# 产物：
#   android/app/build/outputs/apk/debug/app-debug.apk   (~4.8 MB)
#   android/app/build/outputs/apk/release/app-release.apk (~3.7 MB)
```
