<p align="center">
  <img src="../design/taseo-logo.svg" width="112" height="112" alt="Taseo Logo" />
</p>

<h1 align="center">Taseo</h1>

<p align="center">
  <strong>AI에게는 전용 Linux 컴퓨터를, 당신에게는 AI와 함께할 작업 공간을. 모두 스마트폰 안에.</strong><br>
  <em dir="ltr">A Linux computer for your AI. A workspace for you. All on your phone.</em>
</p>

<p align="center">
  <a href="../README.md">English</a> ·
  <a href="README.zh-CN.md">简体中文</a> ·
  <a href="README.ja.md">日本語</a> ·
  <strong>한국어</strong> ·
  <a href="README.es.md">Español</a> ·
  <a href="README.fr.md">Français</a> ·
  <a href="README.pt-BR.md">Português (BR)</a> ·
  <a href="README.ru.md">Русский</a> ·
  <a href="README.ar.md">العربية</a>
</p>

---

**Taseo = [PRoot](https://github.com/termux/proot) + [Paseo](https://github.com/getpaseo/paseo)**

Taseo는 스마트폰에 AI 전용 Linux 환경을 만드는 가벼운 Android 앱입니다. 원하는 AI 에이전트를 자유롭게 설치하고 실행할 수 있습니다.

Paseo가 제공하는 에이전트 개발 환경(ADE)에서 여러 AI 에이전트와 대화하고 협업하며 작업을 한곳에서 관리할 수 있습니다.

**APK는 약 4 MB입니다. 루팅이나 별도의 컴퓨터, 수동 터미널 설정은 필요 없습니다.**

[최신 버전 다운로드](https://github.com/Zioywishing/taseo/releases/latest)

## 설계 철학

**최대한 재사용하고 유지 보수는 최소화합니다.**

Linux에는 이미 풍부한 소프트웨어 생태계가 있고, Paseo는 에이전트와 편리하게 협업할 수 있는 환경을 제공합니다. AI 에이전트도 빠르게 발전하고 있습니다.

Taseo는 이 모든 요소가 Android 스마트폰에서 자연스럽게 작동하도록 연결합니다.

- **PRoot**가 Linux 환경을 실행합니다.
- **Paseo**에서 여러 에이전트와 소통하고 관리할 수 있습니다.
- **AI 에이전트**는 각각 독립적으로 설치하고 업데이트할 수 있습니다.

가능한 한 원본 프로젝트의 배포판을 그대로 사용합니다. 같은 기능을 다시 구현하거나 별도의 포크를 유지하는 일을 피하고, 꼭 필요한 통합과 Android 호환 작업에 집중합니다.

**유지 보수 비용을 낮추는 것은 Taseo의 설계 목표입니다.**

Taseo 자체의 업데이트가 드물더라도 오픈 소스 커뮤니티의 성과를 계속 누릴 수 있기를 바랍니다.

## 주요 기능

### AI 에이전트 관리

앱에서 주요 AI 에이전트를 설치하고 활성화하거나 업데이트하고 삭제할 수 있습니다.

- [Pi](https://github.com/earendil-works/pi)
- [Codex](https://github.com/openai/codex)
- [OpenCode](https://github.com/anomalyco/opencode)
- [Oh My Pi](https://github.com/can1357/oh-my-pi)

Linux 환경에 다른 에이전트를 직접 설치하거나 기존 에이전트에 설치를 맡길 수도 있습니다. Paseo가 지원하는 에이전트를 자동으로 감지합니다.

### 여러 Linux 환경

스마트폰 한 대에서 독립된 Linux 환경을 여러 개 만들고 동시에 실행할 수 있습니다. ARM64 배포판과 버전 조합 10가지 중에서 선택하세요.

| 배포판 | 버전 |
| --- | --- |
| Debian | 12 / 13 |
| Ubuntu | 24.04 LTS / 26.04 LTS |
| Kali Linux | Rolling |
| Fedora | Latest |
| Rocky Linux | 9 |
| AlmaLinux | 9 |
| Arch Linux ARM | Rolling |
| openSUSE | Tumbleweed |

동시 실행 수와 유휴 시 자동 종료를 설정할 수 있습니다. 실행 중인 출발 환경에서 다른 환경에 접근하는 메뉴를 열고 대상을 선택해 SSH를 허용한 후 `taseo-ssh <id>`를 실행하세요. SSH를 쓸 수 없다면 MCP 파일 접근을 허용하고 에이전트 세션을 다시 여세요.

### 통합 API 설정

- DeepSeek, OpenAI, OpenRouter, OpenCode Go 기본 설정을 제공합니다.
- OpenAI 호환 서비스를 직접 추가할 수 있습니다.
- 연결을 테스트하고 최신 모델 목록을 가져올 수 있습니다.
- 에이전트별로 API 설정을 지정할 수 있습니다.

### 스마트폰 저장소 접근 옵션

기본적으로 공유 저장소를 마운트하지 않습니다. 원하는 폴더나 전체 공유 저장소를 Linux의 `/mnt/sdcard` 경로에 마운트할 수 있습니다.

### 환경 관리 및 유지 보수

- Linux 환경의 저장 공간 사용량과 스마트폰의 남은 공간 확인
- 시스템 및 npm 캐시 삭제
- 민감한 정보를 가린 로그 확인 및 복사
- 앱에서 Paseo 업그레이드
- 한 번의 탭으로 로컬 엔진 재시작

### 지원 언어

영어, 중국어 간체, 일본어, 한국어, 스페인어, 프랑스어, 브라질 포르투갈어, 러시아어, 아랍어를 지원합니다.

## 빠른 시작

1. [GitHub Releases](https://github.com/Zioywishing/taseo/releases/latest)에서 최신 APK를 다운로드해 설치합니다.
2. Taseo를 열고 초기 설정이 완료될 때까지 기다립니다.
3. Taseo Control에서 원하는 AI 에이전트를 설치합니다.
4. API 키를 설정하거나 해당 계정으로 로그인합니다.

이제 AI와 함께 작업할 수 있습니다.

## 시스템 요구 사항

| 항목 | 요구 사항 |
| --- | --- |
| 운영체제 | Android 8.0 이상 |
| CPU 아키텍처 | ARM64 (`arm64-v8a`) |
| 저장 공간 | Linux 환경당 약 1.5 GB 권장 |
| 네트워크 | 초기 설정, 에이전트 설치 및 온라인 모델 사용 시 필요 |
| 공유 저장소 마운트 | 선택 사항, Android 11 이상 |

APK에는 기본 구성 요소만 포함됩니다. 초기 설정 중에 필요한 Linux 환경과 도구를 다운로드합니다.

## 소스에서 빌드하기

내장 플러그인의 타입을 검사합니다.

```bash
cd plugin
npm ci
npm run typecheck
```

디버그 APK를 빌드합니다.

```bash
cd ../android
./gradlew :app:assembleDebug
```

서명된 릴리스 APK 또는 AAB를 빌드하려면 [keystore.properties.example](../android/keystore.properties.example) 파일을 참고해 서명을 설정한 다음 `android` 디렉터리에서 다음 명령을 실행합니다.

```bash
./gradlew :app:assembleRelease :app:bundleRelease
```

GitHub Actions는 `main`에서 검사만 실행합니다. 서명된 APK와 AAB는 `release` 브랜치에서만 빌드합니다. Android, 플러그인 또는 런타임 변경 사항을 새 `versionName`과 함께 이 브랜치에 푸시하면 GitHub Release가 게시됩니다. README만 변경하면 두 워크플로 모두 건너뜁니다.

[CI](../.github/workflows/ci.yml) · [Release](../.github/workflows/release.yml)

## 감사의 글

Taseo는 여러 오픈 소스 프로젝트를 기반으로 합니다. 특히 다음 프로젝트와 기여자 여러분께 감사드립니다.

- [PRoot](https://github.com/termux/proot)
- [Paseo](https://github.com/getpaseo/paseo)
- [Termux](https://github.com/termux)
- [Node.js](https://github.com/nodejs/node)
- 각 Linux 배포판 및 AI 에이전트 커뮤니티

이 프로젝트를 가능하게 해 주신 모든 분께 감사드립니다.

## 라이선스

Taseo의 자체 코드와 문서에는 [MIT + NO CLAUDE License (MITNC-1.0)](../LICENSE)가 적용됩니다.

타사 구성 요소에는 각자의 라이선스가 적용됩니다. 자세한 내용은 [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md)를 참고하세요.
