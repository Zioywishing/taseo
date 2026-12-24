<p align="center">
  <img src="../design/taseo-logo.svg" width="112" height="112" alt="Taseo Logo" />
</p>

<h1 align="center">Taseo</h1>

<p align="center">
  <strong>Estação de trabalho móvel de programação com IA para Android</strong>
</p>

<p align="center">
  <a href="../README.md">English</a> ·
  <a href="README.zh-CN.md">简体中文</a> ·
  <a href="README.ja.md">日本語</a> ·
  <a href="README.ko.md">한국어</a> ·
  <a href="README.es.md">Español</a> ·
  <a href="README.fr.md">Français</a> ·
  <strong>Português (BR)</strong> ·
  <a href="README.ru.md">Русский</a> ·
  <a href="README.ar.md">العربية</a>
</p>

---

**Taseo** transforma seu celular Android em uma estação de trabalho local com Linux e agentes de programação com IA em um único APK leve (~4 MB) — sem root e sem configuração manual de terminal. Abra o app, adicione sua chave de API, instale seus agentes favoritos e programe de qualquer lugar.

## O que você pode fazer com o Taseo

### Agentes de programação com IA em um toque
- Instale, ative, atualize e desinstale agentes CLI populares direto no aplicativo, com progresso por etapas e logs em tempo real:
  - **Pi** (`@earendil-works/pi-coding-agent`)
  - **Codex** (`@openai/codex`)
  - **OpenCode** (V2)
  - **Oh My Pi** (`omp`)
- As instalações continuam em segundo plano mesmo se você mudar de tela.
- Precisa de outro agente (como Claude Code ou Gemini CLI)? Basta instalá-lo no seu ambiente Linux ou pedir para um agente existente instalar — o Taseo o detecta automaticamente.

### Gerenciador de múltiplos ambientes Linux
- Crie e gerencie vários ambientes Linux totalmente isolados no mesmo dispositivo.
- Escolha entre **10 distribuições ARM64 selecionadas**:
  - **APT**: Debian 13 (Trixie), Debian 12 (Bookworm), Ubuntu 24.04 LTS (Noble), Ubuntu 26.04 LTS (Resolute), Kali Linux
  - **DNF**: Fedora Linux (Latest), Rocky Linux 9, AlmaLinux 9
  - **Pacman / Zypper**: Arch Linux ARM, openSUSE Tumbleweed
- Execute vários ambientes simultaneamente com limites configuráveis e encerramento automático por inatividade.
- **Montagem de resgate**: monte um ambiente parado dentro de outro ambiente em execução para inspecionar arquivos, copiar dados ou reparar problemas.

### Chaves de API unificadas e descoberta de modelos ao vivo
- Predefinições rápidas para **DeepSeek**, **OpenAI**, **OpenRouter**, **OpenCode Go** e qualquer **gateway personalizado compatível com OpenAI**.
- Teste a conectividade, consulte `/models` em tempo real, filtre e copie IDs de modelos, personalize ícones e escolha quais agentes usam cada chave.

### Acesso opcional ao armazenamento do celular
- Todo ambiente Linux permanece totalmente isolado por padrão.
- Quando precisar acessar arquivos do celular (Android 11+), você pode habilitar após confirmação explícita de risco a montagem de pastas selecionadas (`Download`, `Documents`, `Taseo`) ou do armazenamento compartilhado completo em `/mnt/sdcard`.

### Manutenção, logs e suporte multilíngue
- Acompanhe o espaço ocupado pelo ambiente Linux e o armazenamento livre do dispositivo.
- Limpeza de cache em um toque, atualização de provedores, logs com segredos ocultados e filtro de erros, atualização do Paseo e reinicialização do motor local.
- Foco local-first e interface completa em **9 idiomas** (incluindo suporte RTL para árabe).

## Requisitos

- **Dispositivo**: Android 8.0+ (API 26+), **ARM64 (`arm64-v8a`)**
- **Armazenamento**: ~1,5 GB livres por ambiente Linux
- **Rede**: Necessária para a inicialização, instalação de agentes e chamadas às APIs
- **Opcional**: Android 11+ para habilitar a montagem do armazenamento compartilhado

## Início rápido

1. Baixe e instale o APK mais recente em **GitHub Releases**.
2. Abra o **Taseo** e aguarde a inicialização automática.
3. Acesse **Controle Taseo → Chaves de API** e adicione sua chave de provedor de modelos.
4. Em **Agentes**, instale **Pi**, **Codex**, **OpenCode** ou **Oh My Pi** e comece a programar.

## Compilar a partir do código-fonte

```bash
# 1. Verificar tipos do plugin integrado
cd plugin
npm ci
npm run typecheck

# 2. Compilar APK Debug do Android
cd ../android
./gradlew :app:assembleDebug
```

Para compilar um APK / AAB Release assinado localmente, copie [android/keystore.properties.example](../android/keystore.properties.example) para `android/keystore.properties` (ignorado pelo Git) e execute:

```bash
cd android
./gradlew :app:assembleRelease :app:bundleRelease
```

Builds automatizados e releases assinados são executados via GitHub Actions ([CI](../.github/workflows/ci.yml) e [Release](../.github/workflows/release.yml)).

## Avisos de terceiros

Veja [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md) para os componentes incluídos e suas licenças de código aberto.
