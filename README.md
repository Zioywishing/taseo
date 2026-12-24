<p align="center">
  <img src="design/taseo-logo.svg" width="112" height="112" alt="Taseo Logo" />
</p>

<h1 align="center">Taseo</h1>

<p align="center">
  <strong>Mobile AI Coding Workstation for Android</strong>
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

**Taseo** turns your Android phone into a standalone local Linux and AI coding workstation in a single lightweight APK (~4 MB) — no root required and no manual terminal setup needed. Open the app, add an API key, install your favorite coding agents, and start building anywhere.

## What You Can Do with Taseo

### One-Tap AI Coding Agents
- Install, enable, update, and uninstall popular CLI coding agents directly inside the app with live step progress and streaming logs:
  - **Pi** (`@earendil-works/pi-coding-agent`)
  - **Codex** (`@openai/codex`)
  - **OpenCode** (V2)
  - **Oh My Pi** (`omp`)
- Installations run in the background, so switching pages won't interrupt them.
- Need another agent (such as Claude Code or Gemini CLI)? Simply install it inside your Linux workspace or ask an existing agent to install it — Taseo automatically discovers it.

### Multi-Environment Linux Manager
- Create and manage multiple completely isolated Linux environments on a single device.
- Choose from **10 curated ARM64 Linux distributions**:
  - **APT**: Debian 13 (Trixie), Debian 12 (Bookworm), Ubuntu 24.04 LTS (Noble), Ubuntu 26.04 LTS (Resolute), Kali Linux
  - **DNF**: Fedora Linux (Latest), Rocky Linux 9, AlmaLinux 9
  - **Pacman / Zypper**: Arch Linux ARM, openSUSE Tumbleweed
- Run multiple environments concurrently with configurable limits and automatic idle reclamation.
- **Rescue Mount**: Mount a stopped environment inside another running environment to inspect files, copy data, or repair a broken setup.

### Unified API Keys & Live Model Discovery
- Built-in quick presets for **DeepSeek**, **OpenAI**, **OpenRouter**, **OpenCode Go**, plus any **OpenAI-compatible custom gateway**.
- Test connectivity and fetch live `/models` directly inside the app, search and copy model IDs, customize provider badges/icons, and pick which agents use each key.

### Optional Phone Storage Access
- Every Linux environment stays completely isolated by default.
- When you need access to files on your phone (Android 11+), you can opt in after an explicit risk confirmation to mount either selected folders (`Download`, `Documents`, `Taseo`) or full shared storage under `/mnt/sdcard`.

### Maintenance, Logs & Global Support
- Inspect Linux environment storage usage and remaining phone space at a glance.
- One-tap cache cleanup, provider refresh, redacted engine logs with error filtering, Paseo upgrades, and local engine restart.
- Local-first and private by default, with full UI localization in **9 languages** (including RTL support for Arabic).

## Requirements

- **Device**: Android 8.0+ (API 26+), **ARM64 (`arm64-v8a`)**
- **Storage**: ~1.5 GB free space per Linux environment
- **Network**: Required for initial setup, agent installation, and model API access
- **Optional**: Android 11+ if you choose to enable phone shared storage mounting

## Quick Start

1. Download and install the latest APK from **GitHub Releases**.
2. Launch **Taseo** and wait for first-time initialization to complete automatically.
3. Open **Taseo Control → API Keys** to add your model provider key.
4. Go to **Agents**, tap to install **Pi**, **Codex**, **OpenCode**, or **Oh My Pi**, and start coding.

## Build from Source

```bash
# 1. Typecheck the bundled plugin
cd plugin
npm ci
npm run typecheck

# 2. Build Android APKs
cd ../android
./gradlew :app:assembleDebug
```

To build a signed release APK / AAB locally, copy [android/keystore.properties.example](android/keystore.properties.example) to `android/keystore.properties` (gitignored) and run:

```bash
cd android
./gradlew :app:assembleRelease :app:bundleRelease
```

Automated builds and signed releases are handled by GitHub Actions ([CI](.github/workflows/ci.yml) & [Release](.github/workflows/release.yml)).

## Third-Party Notices

See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for bundled components and upstream open-source licenses.
