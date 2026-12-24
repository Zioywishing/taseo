<p align="center">
  <img src="../design/taseo-logo.svg" width="112" height="112" alt="Taseo Logo" />
</p>

<h1 align="center">Taseo</h1>

<p align="center">
  <strong>Estación de trabajo móvil de programación con IA para Android</strong>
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

**Taseo** convierte tu teléfono Android en una estación de trabajo local con Linux y agentes de programación con IA en un único APK ligero (~4 MB), sin root y sin configuraciones manuales de terminal. Abre la app, añade tu clave API, instala tus agentes favoritos y programa desde cualquier lugar.

## Qué puedes hacer con Taseo

### Agentes de programación con IA en un toque
- Instala, activa, actualiza y desinstala agentes CLI populares directamente desde la app con progreso paso a paso y registros en tiempo real:
  - **Pi** (`@earendil-works/pi-coding-agent`)
  - **Codex** (`@openai/codex`)
  - **OpenCode** (V2)
  - **Oh My Pi** (`omp`)
- Las instalaciones continúan en segundo plano aunque cambies de pantalla.
- ¿Necesitas otro agente (como Claude Code o Gemini CLI)? Instálalo dentro de tu entorno Linux o pídele a un agente que lo haga: Taseo lo detecta automáticamente.

### Gestor de múltiples entornos Linux
- Crea y administra varios entornos Linux completamente aislados en un mismo dispositivo.
- Elige entre **10 distribuciones ARM64 seleccionadas**:
  - **APT**: Debian 13 (Trixie), Debian 12 (Bookworm), Ubuntu 24.04 LTS (Noble), Ubuntu 26.04 LTS (Resolute), Kali Linux
  - **DNF**: Fedora Linux (Latest), Rocky Linux 9, AlmaLinux 9
  - **Pacman / Zypper**: Arch Linux ARM, openSUSE Tumbleweed
- Ejecuta varios entornos en paralelo con límites configurables y recuperación automática por inactividad.
- **Montaje de rescate**: monta un entorno detenido dentro de otro entorno activo para explorar archivos, copiar datos o reparar problemas.

### Claves API unificadas y descubrimiento de modelos
- Plantillas rápidas para **DeepSeek**, **OpenAI**, **OpenRouter**, **OpenCode Go** y cualquier **pasarela personalizada compatible con OpenAI**.
- Comprueba la conexión, consulta `/models` en vivo, filtra y copia IDs de modelos, personaliza iconos y decide qué agentes usan cada clave.

### Acceso opcional al almacenamiento del teléfono
- Cada entorno Linux permanece totalmente aislado por defecto.
- Cuando lo necesites (Android 11+), puedes optar tras una confirmación explícita de riesgos por montar carpetas concretas (`Download`, `Documents`, `Taseo`) o el almacenamiento compartido completo en `/mnt/sdcard`.

### Mantenimiento, registros e idiomas
- Consulta de un vistazo el espacio usado por Linux y el espacio libre del teléfono.
- Limpieza de caché en un toque, actualización de proveedores, registros censurados con filtro de errores, actualización de Paseo y reinicio del motor local.
- Enfoque local-first con interfaz completa en **9 idiomas** (incluido soporte RTL para árabe).

## Requisitos

- **Dispositivo**: Android 8.0+ (API 26+), **ARM64 (`arm64-v8a`)**
- **Almacenamiento**: ~1,5 GB libres por entorno Linux
- **Red**: Necesaria para la configuración inicial, instalación de agentes y llamadas a APIs
- **Opcional**: Android 11+ para habilitar el montaje del almacenamiento compartido

## Inicio rápido

1. Descarga e instala el APK más reciente desde **GitHub Releases**.
2. Abre **Taseo** y espera a que finalice la inicialización automática.
3. Ve a **Control de Taseo → Claves API** y añade tu clave del proveedor de modelos.
4. En **Agentes**, instala **Pi**, **Codex**, **OpenCode** u **Oh My Pi** y empieza a programar.

## Compilar desde el código fuente

```bash
# 1. Comprobar tipos del plugin integrado
cd plugin
npm ci
npm run typecheck

# 2. Compilar APK Debug de Android
cd ../android
./gradlew :app:assembleDebug
```

Para compilar un APK / AAB Release firmado localmente, copia [android/keystore.properties.example](../android/keystore.properties.example) a `android/keystore.properties` (ignorado por Git) y ejecuta:

```bash
cd android
./gradlew :app:assembleRelease :app:bundleRelease
```

Las compilaciones automáticas y lanzamientos firmados se gestionan con GitHub Actions ([CI](../.github/workflows/ci.yml) y [Release](../.github/workflows/release.yml)).

## Avisos de terceros

Consulta [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md) para ver los componentes incluidos y sus licencias de código abierto.
