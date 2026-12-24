# Third-Party Notices

This application bundles and/or downloads the following open-source components. Their original licenses and source code access details are listed below.

## 1. PRoot (`jniLibs/arm64-v8a/libproot.so`, `libproot-loader.so`)
- **License**: GNU General Public License v2.0 (GPL-2.0)
- **Upstream / Build Source**: Built from Termux PRoot via `sorsama/dsh-mobile-runtime` release `2026.11.26-2`
- **Corresponding Source Archive**:
  - https://github.com/sorsama/dsh-mobile-runtime/releases/tag/2026.11.26-2
  - https://github.com/termux/proot
- **Execution Boundary**: Packaged as standalone executable binaries invoked via Android `ProcessBuilder` (`execve`).

## 2. talloc (statically linked inside `libproot.so`)
- **License**: GNU Lesser General Public License v3.0 (LGPL-3.0)
- **Corresponding Source**: Available alongside `proot` in the `sorsama/dsh-mobile-runtime` release `2026.11.26-2` (`talloc-source-*.tar.gz`) and https://talloc.samba.org/

## 3. Apache Commons Compress & XZ for Java
- **Apache Commons Compress**: Apache License 2.0 (https://commons.apache.org/proper/commons-compress/)
- **XZ for Java**: Public Domain / 0BSD (https://tukaani.org/xz/java.html)

## 4. Runtime Downloads (fetched at first launch from community sources)
- **Debian Bookworm arm64 rootfs** (`proot-distro` v4.7.0): Debian Free Software Guidelines / individual package licenses
- **Node.js v22.20.0 (linux-arm64)**: MIT License (https://nodejs.org/)
- **Paseo CLI & Server (`@getpaseo/cli`, `@getpaseo/server`)**: Apache License 2.0 (https://github.com/getpaseo/paseo)
- **Optional User-Installed Agents**:
  - `@earendil-works/pi-coding-agent` (MIT)
  - `@openai/codex` (Apache-2.0)
