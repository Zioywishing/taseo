<p align="center">
  <img src="../design/taseo-logo.svg" width="112" height="112" alt="Taseo Logo" />
</p>

<h1 align="center">Taseo</h1>

<p align="center">
  <strong>Un ordinateur Linux pour votre IA. Un espace pour travailler avec elle. Le tout sur votre téléphone.</strong><br>
  <em dir="ltr">A Linux computer for your AI. A workspace for you. All on your phone.</em>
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

**Taseo = [PRoot](https://github.com/termux/proot) + [Paseo](https://github.com/getpaseo/paseo)**

Taseo est une application Android légère qui offre à votre IA son propre environnement Linux sur votre téléphone. Vous pouvez y installer et exécuter les agents IA de votre choix.

Paseo fournit un environnement de développement agentique (ADE) qui vous permet de dialoguer avec vos agents, de collaborer avec eux et de gérer vos tâches dans une même interface.

**L’APK pèse environ 4 Mo. Aucun accès root, ordinateur ou réglage manuel du terminal n’est nécessaire.**

[Télécharger la dernière version](https://github.com/Zioywishing/taseo/releases/latest)

## Philosophie de conception

**Réutiliser au maximum, réduire la maintenance au minimum.**

Linux dispose déjà d’un riche écosystème logiciel. Paseo facilite la collaboration avec les agents, et les agents IA eux-mêmes évoluent rapidement.

Taseo réunit ces éléments sur votre téléphone Android.

- **PRoot** permet d’exécuter l’environnement Linux.
- **Paseo** fournit une interface commune pour gérer vos agents et dialoguer avec eux.
- Les **agents IA** s’installent et se mettent à jour indépendamment.

Nous utilisons autant que possible les versions publiées par les projets d’origine. Nous évitons ainsi de dupliquer leur travail ou de maintenir nos propres branches et nous nous limitons aux intégrations et adaptations nécessaires.

**Limiter les coûts de maintenance est un objectif de conception de Taseo.**

Nous souhaitons que vous puissiez bénéficier des avancées de la communauté open source même si les mises à jour de Taseo se font rares.

## Fonctionnalités

### Gestion des agents IA

Installez, activez, mettez à jour et désinstallez les principaux agents IA depuis l’application.

- [Pi](https://github.com/earendil-works/pi)
- [Codex](https://github.com/openai/codex)
- [OpenCode](https://github.com/anomalyco/opencode)
- [Oh My Pi](https://github.com/can1357/oh-my-pi)

Vous pouvez aussi installer d’autres agents sous Linux ou demander à un agent de le faire pour vous. Paseo détecte automatiquement les agents compatibles.

### Environnements Linux multiples

Créez et exécutez simultanément plusieurs environnements Linux indépendants sur un seul téléphone. Vous disposez de 10 combinaisons de distributions et de versions pour ARM64.

| Distribution | Version |
| --- | --- |
| Debian | 12 / 13 |
| Ubuntu | 24.04 LTS / 26.04 LTS |
| Kali Linux | Rolling |
| Fedora | Latest |
| Rocky Linux | 9 |
| AlmaLinux | 9 |
| Arch Linux ARM | Rolling |
| openSUSE | Tumbleweed |

Réglez les limites de concurrence et d’inactivité. Dans l’environnement source actif, ouvrez « Accès depuis… », choisissez la cible et autorisez SSH. Lancez `taseo-ssh <id>`. Si SSH est indisponible, autorisez l’accès aux fichiers par MCP et rouvrez la session de l’agent.

### Configuration centralisée des API

- Utilisez les préréglages de DeepSeek, OpenAI, OpenRouter et OpenCode Go.
- Ajoutez des services personnalisés compatibles avec OpenAI.
- Testez les connexions et consultez la liste des modèles disponibles.
- Choisissez les paramètres d’API de chaque agent.

### Accès facultatif au stockage du téléphone

Le stockage partagé n’est pas monté par défaut. Vous pouvez monter certains dossiers ou tout le stockage partagé sous `/mnt/sdcard` dans Linux.

### Maintenance des environnements

- Consultez l’espace occupé par Linux et l’espace disponible sur le téléphone.
- Videz les caches du système et de npm.
- Consultez et copiez les journaux dont les données sensibles sont masquées.
- Mettez à jour Paseo depuis l’application.
- Redémarrez le moteur local d’un geste.

### Langues

L’interface est disponible en anglais, chinois simplifié, japonais, coréen, espagnol, français, portugais du Brésil, russe et arabe.

## Démarrage rapide

1. Téléchargez et installez le dernier APK depuis [GitHub Releases](https://github.com/Zioywishing/taseo/releases/latest).
2. Ouvrez Taseo et attendez la fin de la configuration initiale.
3. Installez l’agent IA de votre choix depuis Taseo Control.
4. Ajoutez une clé API ou connectez-vous avec le compte approprié.

Vous pouvez commencer à travailler avec votre IA.

## Prérequis

| Élément | Configuration requise |
| --- | --- |
| Système d’exploitation | Android 8.0 ou version ultérieure |
| Architecture du processeur | ARM64 (`arm64-v8a`) |
| Stockage | Prévoyez environ 1,5 Go par environnement Linux |
| Réseau | Nécessaire pour la configuration initiale, l’installation des agents et l’accès aux modèles en ligne |
| Stockage partagé | Facultatif, nécessite Android 11 ou version ultérieure |

L’APK ne contient que les composants de base. Taseo télécharge Linux et les outils nécessaires lors de la configuration initiale.

## Compiler à partir des sources

Vérifiez les types du module intégré.

```bash
cd plugin
npm ci
npm run typecheck
```

Générez un APK de débogage.

```bash
cd ../android
./gradlew :app:assembleDebug
```

Pour générer un APK ou un AAB de production signé, configurez la signature en suivant [keystore.properties.example](../android/keystore.properties.example) puis exécutez la commande suivante dans le répertoire `android`.

```bash
./gradlew :app:assembleRelease :app:bundleRelease
```

Sur `main`, GitHub Actions exécute uniquement les vérifications. Seule la branche `release` produit les APK et AAB signés. Pour publier une version sur GitHub, poussez sur cette branche les modifications Android, du plugin ou de l’environnement d’exécution avec un nouveau `versionName`. Si seul le README change, les deux workflows sont ignorés.

[CI](../.github/workflows/ci.yml) · [Release](../.github/workflows/release.yml)

## Remerciements

Taseo s’appuie sur de nombreux projets open source. Nous remercions tout particulièrement les projets suivants et les personnes qui y contribuent.

- [PRoot](https://github.com/termux/proot)
- [Paseo](https://github.com/getpaseo/paseo)
- [Termux](https://github.com/termux)
- [Node.js](https://github.com/nodejs/node)
- Les communautés des distributions Linux et des agents IA

Merci à toutes celles et ceux qui rendent ce projet possible.

## Licence

Le code et la documentation d’origine de Taseo sont distribués sous la [licence MIT + NO CLAUDE (MITNC-1.0)](../LICENSE).

Les composants tiers conservent leurs licences d’origine. Voir [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md).
