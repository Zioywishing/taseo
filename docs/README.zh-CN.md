<p align="center">
  <img src="../design/taseo-logo.svg" width="112" height="112" alt="Taseo Logo" />
</p>

<h1 align="center">Taseo</h1>

<p align="center">
  <strong>Android 移动端本地 AI 编程工作站</strong>
</p>

<p align="center">
  <a href="../README.md">English</a> ·
  <strong>简体中文</strong> ·
  <a href="README.ja.md">日本語</a> ·
  <a href="README.ko.md">한국어</a> ·
  <a href="README.es.md">Español</a> ·
  <a href="README.fr.md">Français</a> ·
  <a href="README.pt-BR.md">Português (BR)</a> ·
  <a href="README.ru.md">Русский</a> ·
  <a href="README.ar.md">العربية</a>
</p>

---

**Taseo** 只需一个约 4 MB 的轻量 APK，即可将 Android 手机变成独立的本地 Linux 与 AI 编程工作站——无需 Root，无需手动折腾终端环境。打开应用、填入 API 密钥、一键安装主流 Coding Agent，随时随地用手机写代码。

## 核心功能

### 一键管理主流 AI Coding Agent
- 应用内直接安装、启用、更新与卸载主流命令行编程助手，全程提供步骤进度条与实时流式日志：
  - **Pi**（`@earendil-works/pi-coding-agent`）
  - **Codex**（`@openai/codex`）
  - **OpenCode**（V2）
  - **Oh My Pi**（`omp`）
- 安装任务在后台持续运行，切换页面不会中断。
- 需要使用其他 Agent（如 Claude Code、Gemini CLI 等）时，只需在环境内自行安装或让当前 AI 帮你安装，应用会自动发现并接入。

### 多环境 Linux 管理
- 在同一部手机上创建并管理多个完全隔离的 Linux 环境。
- 内置 **10 款主流 ARM64 Linux 发行版** 供自由选择：
  - **APT 系**：Debian 13 (Trixie)、Debian 12 (Bookworm)、Ubuntu 24.04 LTS (Noble)、Ubuntu 26.04 LTS (Resolute)、Kali Linux
  - **DNF 系**：Fedora Linux (Latest)、Rocky Linux 9、AlmaLinux 9
  - **Pacman / Zypper 系**：Arch Linux ARM、openSUSE Tumbleweed
- 支持多环境同时运行，可自定义最大并发数量与空闲自动回收策略。
- **跨环境救援挂载**：可将任一已停止的环境挂载到当前运行环境中，方便跨环境读取文件、拷贝数据或排查修复故障环境。

### 统一 API 密钥与在线模型检测
- 内置 **DeepSeek**、**OpenAI**、**OpenRouter**、**OpenCode Go** 快捷预设，并支持任意 **OpenAI 兼容自定义中转/网关**。
- 支持在线测通并拉取实时 `/models` 列表、按关键词筛选与一键复制模型 ID、自定义卡片图标，以及按 Agent 勾选生效范围。

### 按需挂载手机共享存储
- 所有 Linux 环境默认完全隔离，不接触手机个人文件。
- 需要操作手机文件时（Android 11+），可在明确的风险二次确认后按需开启，支持仅挂载限定目录（`Download`、`Documents`、`Taseo`）或挂载完整共享存储至 `/mnt/sdcard`。

### 环境维护、脱敏日志与多语言
- 一目了然查看 Linux 环境占用空间与手机剩余可用空间。
- 支持一键清理系统与 npm 缓存、刷新所有 Provider、查看与复制自动脱敏后的引擎日志、在线升级 Paseo 与一键重启本地引擎。
- 默认纯本地运行，完整支持 **9 种语言界面**（含阿拉伯语 RTL 布局）。

## 运行要求

- **设备**：Android 8.0 及以上（API 26+），**ARM64（`arm64-v8a`）** 机型
- **存储空间**：每个独立 Linux 环境建议预留约 1.5 GB 可用空间
- **网络**：首次初始化环境、安装 Agent 及调用在线模型需要联网
- **可选**：开启手机共享存储挂载需要 Android 11 及以上系统

## 快速开始

1. 前往 **GitHub Releases** 下载并安装最新版 APK。
2. 打开 **Taseo**，等待首次自动初始化完成。
3. 进入 **Taseo 控制中心 → API 密钥**，添加你的模型服务商密钥。
4. 进入 **Agent** 页面，一键安装 **Pi**、**Codex**、**OpenCode** 或 **Oh My Pi**，即可开始对话与编程。

## 从源码构建

```bash
# 1. 校验内置插件类型
cd plugin
npm ci
npm run typecheck

# 2. 构建 Android Debug APK
cd ../android
./gradlew :app:assembleDebug
```

如需在本地构建正式签名的 Release APK / AAB，可将 [android/keystore.properties.example](../android/keystore.properties.example) 复制为 `android/keystore.properties`（已被 `.gitignore` 忽略）后执行：

```bash
cd android
./gradlew :app:assembleRelease :app:bundleRelease
```

项目已配置 GitHub Actions 自动化构建与签名发版流程（见 [CI](../.github/workflows/ci.yml) 与 [Release](../.github/workflows/release.yml)）。

## 第三方开源声明

详见 [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md)。
