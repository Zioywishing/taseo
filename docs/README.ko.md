<p align="center">
  <img src="../design/taseo-logo.svg" width="112" height="112" alt="Taseo Logo" />
</p>

<h1 align="center">Taseo</h1>

<p align="center">
  <strong>Android용 모바일 AI 코딩 워크스테이션</strong>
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

**Taseo**는 약 4 MB의 가벼운 APK 하나로 Android 스마트폰을 독립적인 로컬 Linux 및 AI 코딩 워크스테이션으로 바꿔 줍니다. 루팅이나 복잡한 터미널 설정 없이 앱을 열고 API 키를 등록한 뒤 원하는 코딩 에이전트를 설치해 어디서나 바로 개발할 수 있습니다.

## 주요 기능

### 원탭 AI 코딩 에이전트 관리
- 실시간 진행 단계와 스트리밍 로그를 보면서 인기 CLI 코딩 에이전트를 앱 안에서 바로 설치, 활성화, 업데이트 및 제거할 수 있습니다:
  - **Pi** (`@earendil-works/pi-coding-agent`)
  - **Codex** (`@openai/codex`)
  - **OpenCode** (V2)
  - **Oh My Pi** (`omp`)
- 설치는 백그라운드에서 계속 진행되므로 다른 화면으로 이동해도 중단되지 않습니다.
- Claude Code, Gemini CLI 같은 다른 에이전트가 필요하면 Linux 환경 안에 설치하기만 하면 자동으로 감지됩니다.

### 멀티 Linux 환경 관리자
- 한 대의 기기에서 완전히 격리된 여러 Linux 환경을 생성하고 관리할 수 있습니다.
- **엄선된 10종의 ARM64 Linux 배포판** 지원:
  - **APT**: Debian 13 (Trixie), Debian 12 (Bookworm), Ubuntu 24.04 LTS (Noble), Ubuntu 26.04 LTS (Resolute), Kali Linux
  - **DNF**: Fedora Linux (Latest), Rocky Linux 9, AlmaLinux 9
  - **Pacman / Zypper**: Arch Linux ARM, openSUSE Tumbleweed
- 최대 동시 실행 개수 설정 및 유휴 환경 자동 정리 정책을 지원합니다.
- **복구 마운트**: 중지된 환경을 실행 중인 다른 환경에 마운트해 파일을 확인·복사하거나 문제가 생긴 환경을 복구할 수 있습니다.

### 통합 API 키 및 실시간 모델 조회
- **DeepSeek**, **OpenAI**, **OpenRouter**, **OpenCode Go** 빠른 프리셋과 모든 **OpenAI 호환 커스텀 게이트웨이**를 지원합니다.
- 앱 내에서 연결 테스트 및 `/models` 실시간 조회, 모델 ID 검색·복사, 아이콘 커스터마이징, 적용 대상 에이전트 선택이 가능합니다.

### 선택적 휴대폰 저장소 마운트 (기본 꺼짐)
- 모든 Linux 환경은 기본적으로 완전히 격리되어 있습니다.
- 휴대폰 파일에 접근해야 할 때(Android 11+)는 명확한 위험 확인 후 지정 폴더(`Download`, `Documents`, `Taseo`) 또는 전체 공유 저장소를 `/mnt/sdcard`에 마운트할 수 있습니다.

### 환경 유지보수, 로그 및 다국어 지원
- Linux 환경 사용 용량과 기기 여유 공간을 한눈에 확인할 수 있습니다.
- 캐시 일괄 정리, 프로바이더 새로고침, 민감 정보가 마스킹된 엔진 로그 조회·복사, Paseo 업그레이드 및 로컬 엔진 재시작을 제공합니다.
- 로컬 우선 방식으로 동작하며 아랍어 RTL을 포함한 **9개 언어 UI**를 완벽하게 지원합니다.

## 요구 사항

- **기기**: Android 8.0 이상(API 26+), **ARM64(`arm64-v8a`)**
- **저장 공간**: Linux 환경당 약 1.5 GB 이상의 여유 공간
- **네트워크**: 초기 환경 구성, 에이전트 설치 및 모델 API 호출 시 필요
- **선택 사항**: 휴대폰 공유 저장소 마운트는 Android 11 이상 필요

## 빠른 시작

1. **GitHub Releases**에서 최신 APK를 다운로드하여 설치합니다.
2. **Taseo**를 실행하고 최초 자동 초기화가 끝날 때까지 기다립니다.
3. **Taseo 제어 센터 → API 키**에서 모델 제공자 키를 추가합니다.
4. **에이전트** 탭에서 **Pi**, **Codex**, **OpenCode** 또는 **Oh My Pi**를 설치하고 바로 코딩을 시작하세요.

## 소스에서 빌드하기

```bash
# 1. 내장 플러그인 타입 검사
cd plugin
npm ci
npm run typecheck

# 2. Android Debug APK 빌드
cd ../android
./gradlew :app:assembleDebug
```

로컬에서 서명된 Release APK / AAB를 빌드하려면 [android/keystore.properties.example](../android/keystore.properties.example)을 `android/keystore.properties`로 복사해 설정한 뒤 실행합니다:

```bash
cd android
./gradlew :app:assembleRelease :app:bundleRelease
```

자동 빌드와 서명된 릴리스 배포는 GitHub Actions([CI](../.github/workflows/ci.yml) 및 [Release](../.github/workflows/release.yml))로 구성되어 있습니다.

## 서드파티 고지

포함된 오픈소스 구성 요소와 라이선스는 [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md)를 참고하세요.
