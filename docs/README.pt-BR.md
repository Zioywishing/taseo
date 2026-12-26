<p align="center">
  <img src="../design/taseo-logo.svg" width="112" height="112" alt="Taseo Logo" />
</p>

<h1 align="center">Taseo</h1>

<p align="center">
  <strong>Um computador Linux para sua IA. Um espaço para trabalhar com ela. Tudo no seu celular.</strong><br>
  <em dir="ltr">A Linux computer for your AI. A workspace for you. All on your phone.</em>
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

**Taseo = [PRoot](https://github.com/termux/proot) + [Paseo](https://github.com/getpaseo/paseo)**

O Taseo é um aplicativo leve para Android que oferece à sua IA um ambiente Linux próprio no celular. Você escolhe quais agentes de IA instalar e executar.

O Paseo oferece um ambiente de desenvolvimento com agentes (ADE) para conversar e colaborar com diferentes agentes e gerenciar tarefas em uma única interface.

**O APK tem cerca de 4 MB. Você não precisa de root, de um computador nem de configurar o terminal manualmente.**

[Baixar a versão mais recente](https://github.com/Zioywishing/taseo/releases/latest)

## Filosofia de design

**Reutilizar o máximo possível e reduzir a manutenção ao mínimo.**

O Linux já conta com um rico ecossistema de software. O Paseo facilita a colaboração com agentes, e os próprios agentes de IA evoluem rapidamente.

O Taseo reúne tudo isso no seu celular Android.

- O **PRoot** permite executar o ambiente Linux.
- O **Paseo** oferece uma interface única para interagir com os agentes e gerenciá-los.
- Os **agentes de IA** podem ser instalados e atualizados de forma independente.

Sempre que possível, usamos diretamente as versões publicadas pelos projetos de origem. Evitamos duplicar esforços e manter forks próprios, cuidando apenas das integrações e adaptações necessárias.

**Manter o custo de manutenção baixo é um objetivo do projeto Taseo.**

Queremos que você continue aproveitando os avanços da comunidade de código aberto mesmo que as atualizações do Taseo sejam pouco frequentes.

## Principais recursos

### Gerenciamento de agentes de IA

Instale, ative, atualize e desinstale os principais agentes de IA no próprio aplicativo.

- [Pi](https://github.com/earendil-works/pi)
- [Codex](https://github.com/openai/codex)
- [OpenCode](https://github.com/anomalyco/opencode)
- [Oh My Pi](https://github.com/can1357/oh-my-pi)

Você também pode instalar outros agentes no Linux ou pedir a um agente que faça isso. O Paseo detecta automaticamente os agentes compatíveis.

### Vários ambientes Linux

Crie e execute vários ambientes Linux independentes ao mesmo tempo em um só celular. Escolha entre 10 combinações de distribuições e versões para ARM64.

| Distribuição | Versão |
| --- | --- |
| Debian | 12 / 13 |
| Ubuntu | 24.04 LTS / 26.04 LTS |
| Kali Linux | Rolling |
| Fedora | Latest |
| Rocky Linux | 9 |
| AlmaLinux | 9 |
| Arch Linux ARM | Rolling |
| openSUSE | Tumbleweed |

Defina limites de concorrência e inatividade. No ambiente de origem ativo, abra “Acesso de…”, selecione o destino, permita SSH e execute `taseo-ssh <id>`. Se o SSH estiver indisponível, autorize o acesso a arquivos via MCP e reabra a sessão do agente.

### Configuração unificada de APIs

- Use as configurações predefinidas para DeepSeek, OpenAI, OpenRouter e OpenCode Go.
- Adicione serviços personalizados compatíveis com a OpenAI.
- Teste conexões e consulte a lista atualizada de modelos.
- Escolha configurações de API diferentes para cada agente.

### Acesso opcional ao armazenamento do celular

Por padrão, o armazenamento compartilhado não é montado. Você pode montar pastas específicas ou todo o armazenamento compartilhado em `/mnt/sdcard` no Linux.

### Manutenção dos ambientes

- Confira o espaço ocupado pelo Linux e o espaço livre no celular.
- Limpe os caches do sistema e do npm.
- Visualize e copie os logs com dados sensíveis ocultos.
- Atualize o Paseo no aplicativo.
- Reinicie o mecanismo local com um toque.

### Idiomas

A interface está disponível em inglês, chinês simplificado, japonês, coreano, espanhol, francês, português do Brasil, russo e árabe.

## Início rápido

1. Baixe e instale o APK mais recente em [GitHub Releases](https://github.com/Zioywishing/taseo/releases/latest).
2. Abra o Taseo e aguarde o fim da configuração inicial.
3. Instale o agente de IA de sua preferência no Taseo Control.
4. Configure uma chave de API ou entre com a conta correspondente.

Agora você já pode trabalhar com sua IA.

## Requisitos

| Item | Requisito |
| --- | --- |
| Sistema operacional | Android 8.0 ou superior |
| Arquitetura da CPU | ARM64 (`arm64-v8a`) |
| Armazenamento | Reserve cerca de 1,5 GB por ambiente Linux |
| Rede | Necessária para a configuração inicial, a instalação de agentes e o acesso a modelos on-line |
| Armazenamento compartilhado | Opcional, requer Android 11 ou superior |

O APK contém apenas os componentes básicos. O Taseo baixa o Linux e as ferramentas necessárias durante a configuração inicial.

## Compilar a partir do código-fonte

Verifique os tipos do plugin incluído.

```bash
cd plugin
npm ci
npm run typecheck
```

Gere o APK de depuração.

```bash
cd ../android
./gradlew :app:assembleDebug
```

Para gerar um APK ou AAB de lançamento assinado, configure a assinatura com base em [keystore.properties.example](../android/keystore.properties.example) e execute o comando a seguir no diretório `android`.

```bash
./gradlew :app:assembleRelease :app:bundleRelease
```

O GitHub Actions executa apenas verificações na `main`. Somente a branch `release` gera APKs e AABs assinados. Para publicar uma versão no GitHub, envie para essa branch as alterações do Android, do plugin ou do ambiente de execução com um novo `versionName`. Se apenas o README mudar, os dois fluxos serão ignorados.

[CI](../.github/workflows/ci.yml) · [Release](../.github/workflows/release.yml)

## Agradecimentos

O Taseo se apoia em muitos projetos de código aberto. Agradecemos em especial aos seguintes projetos e a todos que contribuem com eles.

- [PRoot](https://github.com/termux/proot)
- [Paseo](https://github.com/getpaseo/paseo)
- [Termux](https://github.com/termux)
- [Node.js](https://github.com/nodejs/node)
- Comunidades das distribuições Linux e dos agentes de IA

Agradecemos a todos que tornam este projeto possível.

## Licença

O código e a documentação originais do Taseo são distribuídos sob a [licença MIT + NO CLAUDE (MITNC-1.0)](../LICENSE).

Os componentes de terceiros mantêm suas licenças originais. Consulte [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md).
