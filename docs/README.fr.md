<p align="center">
  <img src="../design/taseo-logo.svg" width="112" height="112" alt="Taseo Logo" />
</p>

<h1 align="center">Taseo</h1>

<p align="center">
  <strong>Station de travail mobile de développement IA pour Android</strong>
</p>

<p align="center">
  <a href="../README.md">English</a> ·
  <a href="README.zh-CN.md">简体中文</a> ·
  <a href="README.ja.md">日本語</a> ·
  <a href="README.ko.md">한국어</a> ·
  <a href="README.es.md">Español</a> ·
  <strong>Français</strong> ·
  <a href="README.pt-BR.md">Português (BR)</a> ·
  <a href="README.ru.md">Русский</a> ·
  <a href="README.ar.md">العربية</a>
</p>

---

**Taseo** transforme votre téléphone Android en station de travail Linux et IA locale dans un seul APK léger (~4 Mo), sans root et sans configuration manuelle de terminal. Ouvrez l'application, ajoutez votre clé API, installez vos agents de code favoris et développez où que vous soyez.

## Fonctionnalités principales

### Agents de code IA en un clic
- Installez, activez, mettez à jour et désinstallez des agents CLI populaires directement dans l'application, avec suivi étape par étape et journaux en direct :
  - **Pi** (`@earendil-works/pi-coding-agent`)
  - **Codex** (`@openai/codex`)
  - **OpenCode** (V2)
  - **Oh My Pi** (`omp`)
- Les installations continuent en arrière-plan même si vous changez d'écran.
- Besoin d'un autre agent (comme Claude Code ou Gemini CLI) ? Installez-le dans votre environnement Linux ou demandez à un agent existant de le faire : Taseo le détecte automatiquement.

### Gestionnaire multi-environnements Linux
- Créez et gérez plusieurs environnements Linux totalement isolés sur un même appareil.
- Choisissez parmi **10 distributions Linux ARM64** :
  - **APT** : Debian 13 (Trixie), Debian 12 (Bookworm), Ubuntu 24.04 LTS (Noble), Ubuntu 26.04 LTS (Resolute), Kali Linux
  - **DNF** : Fedora Linux (Latest), Rocky Linux 9, AlmaLinux 9
  - **Pacman / Zypper** : Arch Linux ARM, openSUSE Tumbleweed
- Exécutez plusieurs environnements simultanément avec limites configurables et arrêt automatique en cas d'inactivité.
- **Montage de secours** : montez un environnement arrêté dans un autre environnement actif pour consulter des fichiers, copier des données ou réparer une installation.

### Clés API unifiées et découverte des modèles en direct
- Préréglages rapides pour **DeepSeek**, **OpenAI**, **OpenRouter**, **OpenCode Go** ainsi que toute **passerelle personnalisée compatible OpenAI**.
- Vérifiez la connexion et récupérez `/models` en direct, recherchez et copiez les identifiants de modèles, personnalisez les icônes et choisissez les agents associés à chaque clé.

### Accès optionnel au stockage du téléphone
- Chaque environnement Linux reste complètement isolé par défaut.
- Si nécessaire (Android 11+), vous pouvez activer après confirmation explicite des risques le montage de dossiers ciblés (`Download`, `Documents`, `Taseo`) ou du stockage partagé complet dans `/mnt/sdcard`.

### Maintenance, journaux et multilingue
- Visualisez en un coup d'œil l'espace utilisé par Linux et le stockage libre du téléphone.
- Nettoyage du cache en un clic, rafraîchissement des fournisseurs, journaux expurgés avec filtre d'erreurs, mise à jour de Paseo et redémarrage du moteur local.
- Approche locale avant tout et interface complète en **9 langues** (incluant la prise en charge RTL pour l'arabe).

## Prérequis

- **Appareil** : Android 8.0+ (API 26+), **ARM64 (`arm64-v8a`)**
- **Stockage** : ~1,5 Go d'espace libre par environnement Linux
- **Réseau** : Requis pour l'initialisation, l'installation des agents et les appels API
- **Optionnel** : Android 11+ pour activer le montage du stockage partagé

## Démarrage rapide

1. Téléchargez et installez le dernier APK depuis **GitHub Releases**.
2. Lancez **Taseo** et attendez la fin de l'initialisation automatique.
3. Ouvrez **Contrôle Taseo → Clés API** pour ajouter votre clé de fournisseur de modèles.
4. Dans **Agents**, installez **Pi**, **Codex**, **OpenCode** ou **Oh My Pi**, puis commencez à coder.

## Compiler depuis les sources

```bash
# 1. Vérifier les types du plugin intégré
cd plugin
npm ci
npm run typecheck

# 2. Compiler l'APK Debug Android
cd ../android
./gradlew :app:assembleDebug
```

Pour compiler un APK / AAB Release signé localement, copiez [android/keystore.properties.example](../android/keystore.properties.example) vers `android/keystore.properties` (ignoré par Git) puis lancez :

```bash
cd android
./gradlew :app:assembleRelease :app:bundleRelease
```

Les builds automatisés et publications signées sont gérés par GitHub Actions ([CI](../.github/workflows/ci.yml) et [Release](../.github/workflows/release.yml)).

## Licences tierces

Consultez [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md) pour la liste des composants intégrés et leurs licences open source.
