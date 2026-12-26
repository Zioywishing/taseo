<p align="center">
  <img src="../design/taseo-logo.svg" width="112" height="112" alt="Taseo Logo" />
</p>

<h1 align="center">Taseo</h1>

<p align="center">
  <strong>给 AI 一台电脑，给你一个与 AI 协作的工作台。都在你的手机上。</strong><br>
  <em dir="ltr">A Linux computer for your AI. A workspace for you. All on your phone.</em>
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

**Taseo = [PRoot](https://github.com/termux/proot) + [Paseo](https://github.com/getpaseo/paseo)**

Taseo 是一个轻量的 Android 应用，在手机上为 AI 提供独立的 Linux 环境，让你自由安装和运行各种 AI Agent。

借助 Paseo 提供的 ADE（Agentic Development Environment，智能体开发环境），你可以通过统一、直观的图形界面，轻松与不同的 AI Agent 交流、协作和管理任务。

**约 4 MB 的 APK，无需 Root，无需电脑，无需手动配置终端。**

[下载最新版本](https://github.com/Zioywishing/taseo/releases/latest)

## 设计理念

**尽可能少地维护，尽可能多地复用。**

Linux 已经拥有丰富的软件生态，Paseo 已经提供了优秀的 Agent 协作体验，各种 AI Agent 也在快速发展。

Taseo 所做的，就是让这一切在 Android 手机上自然地运行起来。

- **PRoot** 提供 Linux 运行支持。
- **Paseo** 提供统一的 Agent 交互与管理能力。
- **AI Agent** 独立安装、独立更新。

我们尽可能直接使用上游项目，避免重复造轮子和维护独立分支，仅保留必要的集成与适配。

**低维护成本是 Taseo 主动追求的设计目标。**

我们希望，即使 Taseo 本身很少更新，你依然能够享受到整个开源社区持续进步带来的成果。

## 核心功能

### AI Agent 管理

在应用内一键安装、启用、更新和卸载主流 AI Agent。

- [Pi](https://github.com/earendil-works/pi)
- [Codex](https://github.com/openai/codex)
- [OpenCode](https://github.com/anomalyco/opencode)
- [Oh My Pi](https://github.com/can1357/oh-my-pi)

你也可以在 Linux 环境中自行安装其他 Agent，或者让已有的 Agent 帮你安装。Paseo 会自动发现其支持的 Agent。

### 多 Linux 环境

在同一部手机上创建和管理多个独立的 Linux 环境，支持多环境同时运行。提供 10 种 ARM64 Linux 发行版及版本选择。

| 发行版 | 版本 |
| --- | --- |
| Debian | 12 / 13 |
| Ubuntu | 24.04 LTS / 26.04 LTS |
| Kali Linux | Rolling |
| Fedora | Latest |
| Rocky Linux | 9 |
| AlmaLinux | 9 |
| Arch Linux ARM | Rolling |
| openSUSE | Tumbleweed |

支持限制并发环境数量和自动回收空闲环境。要从 A 登录 B，在运行中的 A 下选择「从 A 访问其他环境」，选中 B 并授权 SSH。在 A 中运行 `taseo-ssh <B 的 ID>` 或 `taseo-ssh <B 的 ID> 'pwd'`。SSH 不可用时，可改选 MCP 文件权限，再重新打开 Agent 会话。[使用说明与授权范围](environment-access.md)

### 统一 API 配置

- 内置 DeepSeek、OpenAI、OpenRouter、OpenCode Go 等快捷预设。
- 支持自定义 OpenAI 兼容服务。
- 支持在线连接测试与模型列表获取。
- 支持为不同 Agent 分配不同的 API 配置。

### 可选的手机存储访问

默认不挂载手机共享存储。你可以根据需要选择挂载指定目录或完整共享存储，并在 Linux 环境中通过 `/mnt/sdcard` 访问。

### 环境管理与维护

- 查看 Linux 环境占用及手机剩余空间。
- 清理系统与 npm 缓存。
- 查看与复制脱敏运行日志。
- 在线升级 Paseo。
- 一键重启本地引擎。

### 多语言支持

支持英语、简体中文、日语、韩语、西班牙语、法语、葡萄牙语（巴西）、俄语和阿拉伯语。

## 快速开始

1. 前往 [GitHub Releases](https://github.com/Zioywishing/taseo/releases/latest) 下载并安装最新版 APK。
2. 打开 Taseo，等待首次自动初始化完成。
3. 在 Taseo 控制中心安装你喜欢的 AI Agent。
4. 配置 API 密钥或完成相应的账号授权。

开始与你的 AI 协作。

## 运行要求

| 项目 | 要求 |
| --- | --- |
| 操作系统 | Android 8.0 及以上 |
| CPU 架构 | ARM64 (`arm64-v8a`) |
| 存储空间 | 每个 Linux 环境建议预留约 1.5 GB |
| 网络 | 首次初始化、安装 Agent 及调用在线模型时需要 |
| 共享存储挂载 | Android 11 及以上，可选 |

APK 仅包含基础运行组件，Linux 环境及相关工具将在初始化时按需下载。

## 从源码构建

校验内置插件。

```bash
cd plugin
npm ci
npm run typecheck
```

构建 Android Debug APK。

```bash
cd ../android
./gradlew :app:assembleDebug
```

如需构建正式签名的 Release APK 或 AAB，请参考 [keystore.properties.example](../android/keystore.properties.example) 配置签名信息，并在 `android` 目录下执行以下命令。

```bash
./gradlew :app:assembleRelease :app:bundleRelease
```

GitHub Actions 在 `main` 上只做检查。仅 `release` 分支构建签名 APK 和 AAB。将 Android、插件或运行时的改动连同新的 `versionName` 推送到该分支，即可自动发布 GitHub Release。只改 README 会跳过这两个工作流。

[CI](../.github/workflows/ci.yml) · [Release](../.github/workflows/release.yml)

## 致谢

Taseo 建立在众多优秀的开源项目之上，特别感谢以下项目及其贡献者。

- [PRoot](https://github.com/termux/proot)
- [Paseo](https://github.com/getpaseo/paseo)
- [Termux](https://github.com/termux)
- [Node.js](https://github.com/nodejs/node)
- 各 Linux 发行版及 AI Agent 开源社区

感谢所有让这一切成为可能的人。

## 许可协议

Taseo 的原创代码和文档采用 [MIT + NO CLAUDE 许可协议（MITNC-1.0）](../LICENSE)。

第三方组件保留各自的原始许可，详见 [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md)。
