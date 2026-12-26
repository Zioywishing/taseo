<p align="center">
  <img src="../design/taseo-logo.svg" width="112" height="112" alt="Taseo Logo" />
</p>

<h1 align="center">Taseo</h1>

<p align="center">
  <strong>Un ordenador Linux para tu IA. Un espacio para trabajar con ella. Todo en tu móvil.</strong><br>
  <em dir="ltr">A Linux computer for your AI. A workspace for you. All on your phone.</em>
</p>

<p align="center">
  <a href="../README.md">English</a> ·
  <a href="README.zh-CN.md">简体中文</a> ·
  <a href="README.ja.md">日本語</a> ·
  <a href="README.ko.md">한국어</a> ·
  <strong>Español</strong> ·
  <a href="README.fr.md">Français</a> ·
  <a href="README.pt-BR.md">Português (BR)</a> ·
  <a href="README.ru.md">Русский</a> ·
  <a href="README.ar.md">العربية</a>
</p>

---

**Taseo = [PRoot](https://github.com/termux/proot) + [Paseo](https://github.com/getpaseo/paseo)**

Taseo es una aplicación ligera para Android que ofrece a tu IA un entorno Linux propio en el móvil. Puedes instalar y ejecutar los agentes de IA que elijas.

Paseo proporciona un entorno de desarrollo con agentes (ADE) para conversar y colaborar con distintos agentes y gestionar tareas desde una única interfaz.

**El APK ocupa unos 4 MB. No necesitas acceso root, un ordenador ni configurar la terminal a mano.**

[Descargar la última versión](https://github.com/Zioywishing/taseo/releases/latest)

## Filosofía de diseño

**Reutilizar al máximo y reducir el mantenimiento al mínimo.**

Linux ya cuenta con un amplio ecosistema de software. Paseo facilita el trabajo con agentes y los propios agentes de IA evolucionan rápidamente.

Taseo reúne todo esto en tu móvil Android.

- **PRoot** permite ejecutar el entorno Linux.
- **Paseo** ofrece una interfaz común para interactuar con los agentes y gestionarlos.
- Los **agentes de IA** se instalan y actualizan de forma independiente.

Siempre que podemos, usamos directamente las versiones publicadas por cada proyecto. Así evitamos duplicar trabajo o mantener bifurcaciones propias y nos centramos en las integraciones y adaptaciones necesarias.

**Reducir el coste de mantenimiento es un objetivo explícito de Taseo.**

Queremos que sigas aprovechando los avances de la comunidad de código abierto aunque Taseo publique pocas actualizaciones.

## Funciones principales

### Gestión de agentes de IA

Instala, activa, actualiza y desinstala los principales agentes de IA desde la aplicación.

- [Pi](https://github.com/earendil-works/pi)
- [Codex](https://github.com/openai/codex)
- [OpenCode](https://github.com/anomalyco/opencode)
- [Oh My Pi](https://github.com/can1357/oh-my-pi)

También puedes instalar otros agentes en Linux o pedírselo a un agente que ya tengas. Paseo detecta automáticamente los agentes compatibles.

### Varios entornos Linux

Crea y ejecuta varios entornos Linux independientes a la vez en un mismo móvil. Elige entre 10 combinaciones de distribuciones y versiones para ARM64.

| Distribución | Versión |
| --- | --- |
| Debian | 12 / 13 |
| Ubuntu | 24.04 LTS / 26.04 LTS |
| Kali Linux | Rolling |
| Fedora | Latest |
| Rocky Linux | 9 |
| AlmaLinux | 9 |
| Arch Linux ARM | Rolling |
| openSUSE | Tumbleweed |

Configura los límites de concurrencia e inactividad. En el entorno de origen activo, abre «Acceso desde…», elige el destino y permite SSH. Ejecuta `taseo-ssh <id>`. Si falla SSH, concede acceso a archivos por MCP y vuelve a abrir la sesión del agente.

### Configuración centralizada de API

- Usa los ajustes predefinidos de DeepSeek, OpenAI, OpenRouter y OpenCode Go.
- Añade servicios personalizados compatibles con OpenAI.
- Prueba la conexión y consulta los modelos disponibles.
- Elige una configuración de API para cada agente.

### Acceso opcional al almacenamiento del móvil

El almacenamiento compartido está desmontado de forma predeterminada. Puedes montar carpetas concretas o todo el almacenamiento compartido en `/mnt/sdcard` dentro de Linux.

### Mantenimiento del entorno

- Consulta el espacio que ocupa Linux y el espacio libre del móvil.
- Borra las cachés del sistema y de npm.
- Consulta y copia los registros con los datos sensibles ocultos.
- Actualiza Paseo desde la aplicación.
- Reinicia el motor local con un toque.

### Idiomas

La interfaz está disponible en inglés, chino simplificado, japonés, coreano, español, francés, portugués de Brasil, ruso y árabe.

## Inicio rápido

1. Descarga e instala el APK más reciente desde [GitHub Releases](https://github.com/Zioywishing/taseo/releases/latest).
2. Abre Taseo y espera a que termine la configuración inicial.
3. Instala el agente de IA que prefieras desde Taseo Control.
4. Configura una clave de API o inicia sesión con la cuenta correspondiente.

Ya puedes empezar a trabajar con tu IA.

## Requisitos

| Elemento | Requisito |
| --- | --- |
| Sistema operativo | Android 8.0 o posterior |
| Arquitectura de CPU | ARM64 (`arm64-v8a`) |
| Almacenamiento | Se recomiendan unos 1,5 GB libres por entorno Linux |
| Red | Necesaria para la configuración inicial, la instalación de agentes y el acceso a modelos en línea |
| Almacenamiento compartido | Opcional, requiere Android 11 o posterior |

El APK solo incluye los componentes básicos. Taseo descarga Linux y las herramientas necesarias durante la configuración inicial.

## Compilar desde el código fuente

Comprueba los tipos del complemento incluido.

```bash
cd plugin
npm ci
npm run typecheck
```

Genera un APK de depuración.

```bash
cd ../android
./gradlew :app:assembleDebug
```

Para generar un APK o AAB de publicación firmado, configura la firma siguiendo [keystore.properties.example](../android/keystore.properties.example) y ejecuta el siguiente comando en el directorio `android`.

```bash
./gradlew :app:assembleRelease :app:bundleRelease
```

GitHub Actions solo ejecuta comprobaciones en `main`. La rama `release` es la única que genera APK y AAB firmados. Para publicar una versión en GitHub, envía a esa rama los cambios de Android, del complemento o del entorno de ejecución con un nuevo `versionName`. Si solo cambia el README, se omiten ambos flujos.

[CI](../.github/workflows/ci.yml) · [Release](../.github/workflows/release.yml)

## Agradecimientos

Taseo se apoya en numerosos proyectos de código abierto. Agradecemos especialmente el trabajo de estos proyectos y de quienes contribuyen a ellos.

- [PRoot](https://github.com/termux/proot)
- [Paseo](https://github.com/getpaseo/paseo)
- [Termux](https://github.com/termux)
- [Node.js](https://github.com/nodejs/node)
- Las comunidades de las distribuciones de Linux y de los agentes de IA

Gracias a todas las personas que lo hacen posible.

## Licencia

El código y la documentación originales de Taseo se distribuyen bajo la [licencia MIT + NO CLAUDE (MITNC-1.0)](../LICENSE).

Los componentes de terceros conservan sus licencias originales. Consulta [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md).
