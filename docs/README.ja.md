<p align="center">
  <img src="../design/taseo-logo.svg" width="112" height="112" alt="Taseo Logo" />
</p>

<h1 align="center">Taseo</h1>

<p align="center">
  <strong>Android 向けモバイル AI コーディングワークステーション</strong>
</p>

<p align="center">
  <a href="../README.md">English</a> ·
  <a href="README.zh-CN.md">简体中文</a> ·
  <strong>日本語</strong> ·
  <a href="README.ko.md">한국어</a> ·
  <a href="README.es.md">Español</a> ·
  <a href="README.fr.md">Français</a> ·
  <a href="README.pt-BR.md">Português (BR)</a> ·
  <a href="README.ru.md">Русский</a> ·
  <a href="README.ar.md">العربية</a>
</p>

---

**Taseo** は、約 4 MB の軽量 APK ひとつで Android スマートフォンを独立したローカル Linux ＆ AI コーディングワークステーションに変えるアプリです。Root 権限や面倒なターミナル構築は不要。アプリを開き、API キーを設定してコーディングエージェントをインストールするだけで、どこでも開発を始められます。

## 主な機能

### ワンタップで AI コーディングエージェント管理
- 主要な CLI コーディングエージェントのインストール・有効化・更新・アンインストールを、ステップ進捗とリアルタイムログ付きでアプリ内から実行できます：
  - **Pi**（`@earendil-works/pi-coding-agent`）
  - **Codex**（`@openai/codex`）
  - **OpenCode**（V2）
  - **Oh My Pi**（`omp`）
- インストールはバックグラウンドで継続されるため、画面を切り替えても中断されません。
- Claude Code や Gemini CLI など他のエージェントを使いたい場合も、Linux 環境内にインストールするだけで自動的に検出されます。

### マルチ Linux 環境マネージャー
- 1 台の端末上で、完全に隔離された複数の Linux 環境を作成・切り替えできます。
- **10 種類の厳選 ARM64 Linux ディストリビューション** に対応：
  - **APT**：Debian 13 (Trixie)、Debian 12 (Bookworm)、Ubuntu 24.04 LTS (Noble)、Ubuntu 26.04 LTS (Resolute)、Kali Linux
  - **DNF**：Fedora Linux (Latest)、Rocky Linux 9、AlmaLinux 9
  - **Pacman / Zypper**：Arch Linux ARM、openSUSE Tumbleweed
- 同時起動数の上限設定やアイドル時の自動回収ポリシーに対応。
- **レスキューマウント**：停止中の環境を稼働中の別環境へマウントし、ファイルの閲覧・コピーや環境修復を行えます。

### 統合 API キー管理 ＆ ライブモデル取得
- **DeepSeek**、**OpenAI**、**OpenRouter**、**OpenCode Go** のプリセットに加え、任意の **OpenAI 互換カスタムゲートウェイ** に対応。
- アプリ内で接続テストと `/models` のリアルタイム取得、モデル ID の検索・コピー、アイコンのカスタマイズ、適用先エージェントの選択が可能です。

### 任意の端末ストレージアクセス（デフォルト無効）
- 各 Linux 環境はデフォルトで完全に隔離されています。
- 端末のファイルを扱いたい場合（Android 11 以上）は、明示的なリスク確認のうえ、限定フォルダー（`Download`、`Documents`、`Taseo`）または共有ストレージ全体を `/mnt/sdcard` にマウントできます。

### メンテナンス・ログ・多言語対応
- Linux 環境の使用容量と端末の空き容量をひと目で確認可能。
- キャッシュ一括削除、プロバイダー再検出、マスク済みエンジンログの閲覧・コピー、Paseo アップグレード、ローカルエンジン再起動に対応。
- ローカルファースト設計で、**9 言語**（アラビア語 RTL 含む）の UI に完全対応しています。

## 動作要件

- **端末**：Android 8.0 以上（API 26+）、**ARM64（`arm64-v8a`）**
- **空き容量**：Linux 環境 1 つあたり約 1.5 GB 以上
- **ネットワーク**：初回セットアップ、エージェント導入、モデル API 利用時に必要
- **任意**：端末共有ストレージのマウントには Android 11 以上が必要

## クイックスタート

1. **GitHub Releases** から最新の APK をダウンロードしてインストールします。
2. **Taseo** を起動し、初回の自動セットアップが完了するまで待ちます。
3. **Taseo コントロール → API キー** からモデルプロバイダーのキーを追加します。
4. **エージェント** から **Pi**・**Codex**・**OpenCode**・**Oh My Pi** をインストールして開発を始めましょう。

## ソースからビルド

```bash
# 1. 内蔵プラグインの型チェック
cd plugin
npm ci
npm run typecheck

# 2. Android Debug APK をビルド
cd ../android
./gradlew :app:assembleDebug
```

署名済み Release APK / AAB をローカルでビルドする場合は、[android/keystore.properties.example](../android/keystore.properties.example) を `android/keystore.properties` にコピーして設定したうえで実行します：

```bash
cd android
./gradlew :app:assembleRelease :app:bundleRelease
```

自動ビルドおよび署名済みリリースは GitHub Actions（[CI](../.github/workflows/ci.yml) / [Release](../.github/workflows/release.yml)）で実行されます。

## サードパーティライセンス

バンドルされたコンポーネントとライセンス一覧は [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md) をご覧ください。
