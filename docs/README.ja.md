<p align="center">
  <img src="../design/taseo-logo.svg" width="112" height="112" alt="Taseo Logo" />
</p>

<h1 align="center">Taseo</h1>

<p align="center">
  <strong>AI には専用の Linux マシンを。あなたには AI と協働する場所を。すべてをスマートフォンに。</strong><br>
  <em dir="ltr">A Linux computer for your AI. A workspace for you. All on your phone.</em>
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

**Taseo = [PRoot](https://github.com/termux/proot) + [Paseo](https://github.com/getpaseo/paseo)**

Taseo は、スマートフォン上に AI 専用の Linux 環境を用意する軽量な Android アプリです。好きな AI エージェントをインストールして実行できます。

Paseo が提供するエージェント開発環境（ADE）では、さまざまなエージェントとの対話や共同作業、タスクの管理を一つの画面で行えます。

**APK は約 4 MB。Root 権限やパソコン、ターミナルでの手動設定は必要ありません。**

[最新版をダウンロード](https://github.com/Zioywishing/taseo/releases/latest)

## 設計理念

**既存のものを最大限に活用し、保守の手間を最小限に。**

Linux には豊富なソフトウェアがあり、Paseo にはエージェントと協働できる環境があります。AI エージェント自体も急速に進化しています。

Taseo の役割は、これらを Android スマートフォン上で使えるようにすることです。

- **PRoot** が Linux 環境を動かします。
- **Paseo** がエージェントとの対話と管理のための共通画面を提供します。
- **AI エージェント** はそれぞれ個別にインストール、更新できます。

できる限り開発元のリリースをそのまま利用し、独自の実装やフォークの保守を避け、必要な統合と Android への対応に絞っています。

**保守コストを低く抑えることは、Taseo の設計目標の一つです。**

Taseo 自体の更新頻度が低くても、オープンソースコミュニティの成果を継続して利用できることを目指しています。

## 主な機能

### AI エージェントの管理

主要な AI エージェントのインストール、有効化、更新、アンインストールをアプリ内で行えます。

- [Pi](https://github.com/earendil-works/pi)
- [Codex](https://github.com/openai/codex)
- [OpenCode](https://github.com/anomalyco/opencode)
- [Oh My Pi](https://github.com/can1357/oh-my-pi)

別のエージェントを Linux 環境に自分でインストールしたり、既存のエージェントに依頼したりすることもできます。Paseo が対応するエージェントを自動検出します。

### 複数の Linux 環境

1 台のスマートフォンで独立した複数の Linux 環境を作成し、同時に実行できます。ARM64 向けのディストリビューションとバージョンの組み合わせは 10 種類です。

| ディストリビューション | バージョン |
| --- | --- |
| Debian | 12 / 13 |
| Ubuntu | 24.04 LTS / 26.04 LTS |
| Kali Linux | Rolling |
| Fedora | Latest |
| Rocky Linux | 9 |
| AlmaLinux | 9 |
| Arch Linux ARM | Rolling |
| openSUSE | Tumbleweed |

同時実行数とアイドル時の自動停止を設定できます。実行中の接続元で「アクセス」を開き、接続先を選んで SSH を許可し、`taseo-ssh <id>` を実行します。SSH が使えない場合は MCP のファイルアクセスを許可し、エージェントのセッションを開き直してください。

### API 設定の一元管理

- DeepSeek、OpenAI、OpenRouter、OpenCode Go のプリセットを利用できます。
- 任意の OpenAI 互換サービスを追加できます。
- 接続をテストし、最新のモデル一覧を取得できます。
- エージェントごとに API 設定を選べます。

### スマートフォンのストレージへのアクセス（任意）

初期設定では共有ストレージをマウントしません。必要に応じて指定したフォルダーまたは共有ストレージ全体を Linux の `/mnt/sdcard` にマウントできます。

### 環境の管理とメンテナンス

- Linux 環境の使用容量と端末の空き容量を確認。
- システムと npm のキャッシュを削除。
- 機密情報をマスクしたログを表示、コピー。
- アプリ内で Paseo を更新。
- ワンタップでローカルエンジンを再起動。

### 対応言語

英語、簡体字中国語、日本語、韓国語、スペイン語、フランス語、ポルトガル語（ブラジル）、ロシア語、アラビア語に対応しています。

## クイックスタート

1. [GitHub Releases](https://github.com/Zioywishing/taseo/releases/latest) から最新版の APK をダウンロードしてインストールします。
2. Taseo を開き、初期設定の完了を待ちます。
3. Taseo Control から好きな AI エージェントをインストールします。
4. API キーを設定するか、対応するアカウントで認証します。

これで AI との共同作業を始められます。

## 動作要件

| 項目 | 要件 |
| --- | --- |
| OS | Android 8.0 以上 |
| CPU | ARM64（`arm64-v8a`） |
| 空き容量 | Linux 環境ごとに約 1.5 GB を推奨 |
| ネットワーク | 初期設定、エージェントのインストール、オンラインモデルの利用時に必要 |
| 共有ストレージのマウント | 任意、Android 11 以上 |

APK には基本コンポーネントのみが含まれます。Linux 環境と必要なツールは初期設定時にダウンロードされます。

## ソースからのビルド

同梱プラグインの型をチェックします。

```bash
cd plugin
npm ci
npm run typecheck
```

デバッグ用 APK をビルドします。

```bash
cd ../android
./gradlew :app:assembleDebug
```

署名付きのリリース用 APK または AAB をビルドする場合は、[keystore.properties.example](../android/keystore.properties.example) を参考に署名を設定し、`android` ディレクトリで以下を実行します。

```bash
./gradlew :app:assembleRelease :app:bundleRelease
```

GitHub Actions は `main` でチェックのみを実行します。署名付き APK と AAB を作成するのは `release` ブランチだけです。Android、プラグイン、ランタイムのいずれかの変更を新しい `versionName` とともにこのブランチにプッシュすると、GitHub Release が公開されます。README のみの変更では両方のワークフローをスキップします。

[CI](../.github/workflows/ci.yml) · [Release](../.github/workflows/release.yml)

## 謝辞

Taseo は多くのオープンソースプロジェクトに支えられています。特に以下のプロジェクトと貢献者の皆さまに感謝します。

- [PRoot](https://github.com/termux/proot)
- [Paseo](https://github.com/getpaseo/paseo)
- [Termux](https://github.com/termux)
- [Node.js](https://github.com/nodejs/node)
- 各 Linux ディストリビューションと AI エージェントのコミュニティ

このプロジェクトを支えてくださるすべての方に感謝します。

## ライセンス

Taseo 独自のコードとドキュメントには [MIT + NO CLAUDE License（MITNC-1.0）](../LICENSE) が適用されます。

第三者のコンポーネントにはそれぞれのライセンスが適用されます。詳細は [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md) をご覧ください。
