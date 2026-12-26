<p align="center">
  <img src="design/taseo-logo.svg" width="112" height="112" alt="Taseo Logo" />
</p>

<h1 align="center">Taseo</h1>

<p align="center">
  <strong>A Linux computer for your AI. A workspace for you. All on your phone.</strong>
</p>

<p align="center">
  <strong>English</strong> ·
  <a href="docs/README.zh-CN.md">简体中文</a> ·
  <a href="docs/README.ja.md">日本語</a> ·
  <a href="docs/README.ko.md">한국어</a> ·
  <a href="docs/README.es.md">Español</a> ·
  <a href="docs/README.fr.md">Français</a> ·
  <a href="docs/README.pt-BR.md">Português (BR)</a> ·
  <a href="docs/README.ru.md">Русский</a> ·
  <a href="docs/README.ar.md">العربية</a>
</p>

---

**Taseo = [PRoot](https://github.com/termux/proot) + [Paseo](https://github.com/getpaseo/paseo)**

Taseo is a lightweight Android app that gives your AI its own Linux environment on your phone. Install and run the AI agents you choose.

Paseo provides an agentic development environment (ADE) where you can talk to different agents, work with them, and manage tasks in one interface.

**The APK is about 4 MB. No root, computer, or manual terminal setup required.**

[Download the latest release](https://github.com/Zioywishing/taseo/releases/latest)

## Design philosophy

**Reuse as much as possible. Keep maintenance to a minimum.**

Linux already has a rich software ecosystem. Paseo makes working with agents easy, and the agents themselves are evolving quickly.

Taseo brings these pieces together on Android.

- **PRoot** runs the Linux environment.
- **Paseo** gives you one place to interact with and manage your agents.
- **AI agents** can be installed and updated independently.

We use upstream releases directly wherever possible. We maintain only the integrations and Android adaptations we need, so we can avoid duplicating work or maintaining our own forks.

**Low maintenance is an explicit design goal for Taseo.**

Even if Taseo releases are few and far between, we want you to keep benefiting from the work of the open-source community.

## Features

### AI agent management

Install, enable, update, and uninstall popular agents right in the app.

- [Pi](https://github.com/earendil-works/pi)
- [Codex](https://github.com/openai/codex)
- [OpenCode](https://github.com/anomalyco/opencode)
- [Oh My Pi](https://github.com/can1357/oh-my-pi)

You can also install other agents inside Linux or ask an existing agent to do it for you. Paseo automatically discovers the agents it supports.

### Multiple Linux environments

Create and run several independent Linux environments on one phone. Choose from 10 ARM64 distribution and release combinations.

| Distribution | Release |
| --- | --- |
| Debian | 12 / 13 |
| Ubuntu | 24.04 LTS / 26.04 LTS |
| Kali Linux | Rolling |
| Fedora | Latest |
| Rocky Linux | 9 |
| AlmaLinux | 9 |
| Arch Linux ARM | Rolling |
| openSUSE | Tumbleweed |

Set concurrency and idle limits per device. To work in another environment, open **Access from …** on the running source environment. Select the target and grant SSH, then run `taseo-ssh <id>` or `taseo-ssh <id> 'pwd'`. If SSH is unavailable, grant MCP file access and reopen the agent session. [Access and permissions](docs/environment-access.md)

### API settings

- Start with presets for DeepSeek, OpenAI, OpenRouter, and OpenCode Go.
- Add custom OpenAI-compatible services.
- Test connections and fetch live model lists.
- Choose separate API settings for each agent.

### Optional access to phone storage

Shared storage is unmounted by default. You can mount selected folders or all shared storage under `/mnt/sdcard` in Linux.

### Environment maintenance

- Check Linux storage usage and free space on your phone.
- Clear system and npm caches.
- View and copy redacted logs.
- Upgrade Paseo from the app.
- Restart the local engine with one tap.

### Languages

The interface supports English, Simplified Chinese, Japanese, Korean, Spanish, French, Brazilian Portuguese, Russian, and Arabic.

## Quick start

1. Download and install the latest APK from [GitHub Releases](https://github.com/Zioywishing/taseo/releases/latest).
2. Open Taseo and let it finish the initial setup.
3. Install an AI agent from Taseo Control.
4. Add an API key or sign in with the appropriate account.

You're ready to work with your AI.

## Requirements

| Item | Requirement |
| --- | --- |
| Operating system | Android 8.0 or later |
| CPU architecture | ARM64 (`arm64-v8a`) |
| Storage | Allow about 1.5 GB per Linux environment |
| Network | Required for initial setup, agent installation, and online model access |
| Shared storage access | Optional, requires Android 11 or later |

The APK contains the core components. Taseo downloads Linux and the tools it needs during setup.

## Build from source

Type-check the bundled plugin.

```bash
cd plugin
npm ci
npm run typecheck
```

Build a debug APK.

```bash
cd ../android
./gradlew :app:assembleDebug
```

To build a signed release APK or AAB, use [keystore.properties.example](android/keystore.properties.example) to configure signing, then run the following in the `android` directory.

```bash
./gradlew :app:assembleRelease :app:bundleRelease
```

GitHub Actions runs checks on `main`. Only `release` builds signed APKs and AABs. Push Android, plugin, or runtime changes there with a new `versionName` to publish a GitHub Release. README-only changes skip both workflows.

[CI](.github/workflows/ci.yml) · [Release](.github/workflows/release.yml)

## Acknowledgments

Taseo builds on the work of many open-source projects. Special thanks to these projects and their contributors.

- [PRoot](https://github.com/termux/proot)
- [Paseo](https://github.com/getpaseo/paseo)
- [Termux](https://github.com/termux)
- [Node.js](https://github.com/nodejs/node)
- The Linux distribution and AI agent communities

Thank you to everyone who makes this possible.

## License

Taseo's original code and documentation are available under the [MIT + NO CLAUDE License (MITNC-1.0)](LICENSE).

Third-party components retain their original licenses. See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
