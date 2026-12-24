#!/bin/sh
set -eu

STAGE="${1:-all}"
NODE_VERSION="${TASEO_NODE_VERSION:-22.24.0}"
NODE_URL_PRIMARY="${TASEO_NODE_URL_PRIMARY:-https://npmmirror.com/mirrors/node/v${NODE_VERSION}/node-v${NODE_VERSION}-linux-arm64.tar.xz}"
NODE_URL_FALLBACK="${TASEO_NODE_URL_FALLBACK:-https://nodejs.org/dist/v${NODE_VERSION}/node-v${NODE_VERSION}-linux-arm64.tar.xz}"
NODE_SHA256="${TASEO_NODE_SHA256:-}"
PASEO_CLI_TAG="${TASEO_PASEO_CLI_TAG:-latest}"
FORCE_PASEO_REINSTALL="${TASEO_FORCE_PASEO_REINSTALL:-0}"
NPM_REGISTRY="${TASEO_NPM_REGISTRY:-https://registry.npmmirror.com}"
MIRROR_REGION="${TASEO_MIRROR_REGION:-cn}"
PLUGIN_ID="${TASEO_PLUGIN_ID:-taseo-control}"

log() {
  echo "[taseo-init] $*"
}

read_os_field() {
  KEY="$1"
  if [ -r /etc/os-release ]; then
    awk -F= -v k="$KEY" '$1==k {gsub(/"/,"",$2); print $2; exit}' /etc/os-release 2>/dev/null || true
  fi
}

install_debian_deps() {
  CODENAME="$(read_os_field VERSION_CODENAME)"
  [ -n "${CODENAME}" ] || CODENAME="trixie"
  log "Configuring Debian (${CODENAME}, region=${MIRROR_REGION})..."
  export DEBIAN_FRONTEND=noninteractive

  write_debian_mirror() {
    MIRROR_HOST="$1"
    if [ -f /etc/apt/sources.list.d/debian.sources ]; then
      cat > /etc/apt/sources.list.d/debian.sources <<EOF
Types: deb
URIs: http://${MIRROR_HOST}/debian
Suites: ${CODENAME} ${CODENAME}-updates
Components: main contrib non-free non-free-firmware
Signed-By: /usr/share/keyrings/debian-archive-keyring.gpg

Types: deb
URIs: http://${MIRROR_HOST}/debian-security
Suites: ${CODENAME}-security
Components: main contrib non-free non-free-firmware
Signed-By: /usr/share/keyrings/debian-archive-keyring.gpg
EOF
      [ -f /etc/apt/sources.list ] && : > /etc/apt/sources.list
    else
      cat > /etc/apt/sources.list <<EOF
deb http://${MIRROR_HOST}/debian ${CODENAME} main contrib non-free non-free-firmware
deb http://${MIRROR_HOST}/debian ${CODENAME}-updates main contrib non-free non-free-firmware
deb http://${MIRROR_HOST}/debian-security ${CODENAME}-security main contrib non-free non-free-firmware
EOF
    fi
  }

  dpkg --configure -a || true
  if [ "${MIRROR_REGION}" = "cn" ]; then
    MIRRORS="mirrors.aliyun.com mirrors.tuna.tsinghua.edu.cn deb.debian.org"
  else
    MIRRORS="deb.debian.org mirrors.tuna.tsinghua.edu.cn mirrors.aliyun.com"
  fi

  APT_OK=0
  for M in ${MIRRORS}; do
    log "Trying Debian mirror: ${M}"
    write_debian_mirror "${M}"
    if apt-get -o Acquire::Retries=2 -o Acquire::http::Timeout=15 -o Acquire::Languages=none update; then
      APT_OK=1
      break
    fi
  done
  [ "${APT_OK}" = "1" ] || { log "ERROR: All Debian apt mirrors failed"; exit 1; }

  apt-get -o Acquire::Retries=3 -o Acquire::http::Timeout=30 -o Acquire::Languages=none install -y --no-install-recommends \
    ca-certificates curl git python3 xz-utils tar gzip procps openssl libatomic1 unzip bash
  rm -rf /var/lib/apt/lists/*
}

install_ubuntu_deps() {
  CODENAME="$(read_os_field VERSION_CODENAME)"
  [ -n "${CODENAME}" ] || CODENAME="noble"
  log "Configuring Ubuntu ARM64 ubuntu-ports (${CODENAME}, region=${MIRROR_REGION})..."
  export DEBIAN_FRONTEND=noninteractive

  write_ubuntu_mirror() {
    MIRROR_URI="$1"
    if [ -f /etc/apt/sources.list.d/ubuntu.sources ]; then
      cat > /etc/apt/sources.list.d/ubuntu.sources <<EOF
Types: deb
URIs: ${MIRROR_URI}
Suites: ${CODENAME} ${CODENAME}-updates ${CODENAME}-backports ${CODENAME}-security
Components: main restricted universe multiverse
Signed-By: /usr/share/keyrings/ubuntu-archive-keyring.gpg
EOF
      [ -f /etc/apt/sources.list ] && : > /etc/apt/sources.list
    else
      cat > /etc/apt/sources.list <<EOF
deb ${MIRROR_URI} ${CODENAME} main restricted universe multiverse
deb ${MIRROR_URI} ${CODENAME}-updates main restricted universe multiverse
deb ${MIRROR_URI} ${CODENAME}-security main restricted universe multiverse
EOF
    fi
  }

  dpkg --configure -a || true
  if [ "${MIRROR_REGION}" = "cn" ]; then
    MIRRORS="http://mirrors.aliyun.com/ubuntu-ports http://mirrors.tuna.tsinghua.edu.cn/ubuntu-ports http://ports.ubuntu.com/ubuntu-ports"
  else
    MIRRORS="http://ports.ubuntu.com/ubuntu-ports http://mirrors.tuna.tsinghua.edu.cn/ubuntu-ports"
  fi

  APT_OK=0
  for M in ${MIRRORS}; do
    log "Trying Ubuntu Ports mirror: ${M}"
    write_ubuntu_mirror "${M}"
    if apt-get -o Acquire::Retries=2 -o Acquire::http::Timeout=15 -o Acquire::Languages=none update; then
      APT_OK=1
      break
    fi
  done
  [ "${APT_OK}" = "1" ] || { log "ERROR: All Ubuntu apt mirrors failed"; exit 1; }

  apt-get -o Acquire::Retries=3 -o Acquire::http::Timeout=30 -o Acquire::Languages=none install -y --no-install-recommends \
    ca-certificates curl git python3 xz-utils tar gzip procps openssl libatomic1 unzip bash
  rm -rf /var/lib/apt/lists/*
}

install_kali_deps() {
  log "Configuring Kali Linux (region=${MIRROR_REGION})..."
  export DEBIAN_FRONTEND=noninteractive

  write_kali_mirror() {
    MIRROR_URI="$1"
    if [ -f /etc/apt/sources.list.d/kali.sources ]; then
      sed -i "s|https\?://[^[:space:]]*/kali|${MIRROR_URI}|g" /etc/apt/sources.list.d/kali.sources || true
    elif [ -f /etc/apt/sources.list ]; then
      sed -i "s|https\?://[^[:space:]]*/kali|${MIRROR_URI}|g" /etc/apt/sources.list || true
    else
      echo "deb ${MIRROR_URI} kali-rolling main contrib non-free non-free-firmware" > /etc/apt/sources.list
    fi
  }

  dpkg --configure -a || true
  if [ "${MIRROR_REGION}" = "cn" ]; then
    MIRRORS="http://mirrors.aliyun.com/kali http://mirrors.tuna.tsinghua.edu.cn/kali http://http.kali.org/kali"
  else
    MIRRORS="http://http.kali.org/kali http://mirrors.tuna.tsinghua.edu.cn/kali"
  fi

  APT_OK=0
  for M in ${MIRRORS}; do
    log "Trying Kali mirror: ${M}"
    write_kali_mirror "${M}"
    if apt-get -o Acquire::Retries=2 -o Acquire::http::Timeout=15 -o Acquire::Languages=none update; then
      APT_OK=1
      break
    fi
  done
  [ "${APT_OK}" = "1" ] || { log "ERROR: All Kali apt mirrors failed"; exit 1; }

  apt-get -o Acquire::Retries=3 -o Acquire::http::Timeout=30 -o Acquire::Languages=none install -y --no-install-recommends \
    ca-certificates curl git python3 xz-utils tar gzip procps openssl libatomic1 unzip bash
  rm -rf /var/lib/apt/lists/*
}

install_dnf_deps() {
  OS_ID="$1"
  log "Configuring RPM/DNF (${OS_ID}, region=${MIRROR_REGION})..."
  DNF_BIN="dnf"
  command -v dnf >/dev/null 2>&1 || DNF_BIN="yum"

  # Preserve official repo configs & keys; swap mirror baseurl only if CN and /etc/yum.repos.d exists
  if [ "${MIRROR_REGION}" = "cn" ] && [ -d /etc/yum.repos.d ]; then
    case "${OS_ID}" in
      rocky)
        sed -i 's|^mirrorlist=|#mirrorlist=|g; s|^#baseurl=http://dl.rockylinux.org/\$contentdir|baseurl=https://mirrors.aliyun.com/rockylinux|g' /etc/yum.repos.d/rocky*.repo 2>/dev/null || true
        ;;
      almalinux)
        sed -i 's|^mirrorlist=|#mirrorlist=|g; s|^# *baseurl=https://repo.almalinux.org/almalinux|baseurl=https://mirrors.aliyun.com/almalinux|g' /etc/yum.repos.d/almalinux*.repo 2>/dev/null || true
        ;;
    esac
  fi

  "${DNF_BIN}" install -y --setopt=install_weak_deps=False --allowerasing \
    ca-certificates curl git python3 xz tar gzip findutils procps-ng openssl libatomic unzip bash
  "${DNF_BIN}" clean all || true
}

install_arch_deps() {
  log "Configuring Arch Linux ARM (region=${MIRROR_REGION})..."
  # PRoot lacks kernel Landlock sandbox support required by newer pacman DownloadUser sandbox
  if [ -f /etc/pacman.conf ] && ! grep -q '^DisableSandbox' /etc/pacman.conf; then
    sed -i '/^\[options\]/a DisableSandbox' /etc/pacman.conf || true
  fi

  if [ "${MIRROR_REGION}" = "cn" ]; then
    cat > /etc/pacman.d/mirrorlist <<'EOF'
Server = https://mirrors.tuna.tsinghua.edu.cn/archlinuxarm/$arch/$repo
Server = https://mirrors.ustc.edu.cn/archlinuxarm/$arch/$repo
Server = http://mirror.archlinuxarm.org/$arch/$repo
EOF
  fi

  if [ ! -d /etc/pacman.d/gnupg/private-keys-v1.d ]; then
    pacman-key --init || true
    pacman-key --populate archlinuxarm || true
  fi

  pacman -Sy --noconfirm --needed ca-certificates curl git python xz tar gzip findutils procps-ng openssl unzip bash
  pacman -Scc --noconfirm || true
}

install_zypper_deps() {
  log "Configuring openSUSE (region=${MIRROR_REGION})..."
  if [ "${MIRROR_REGION}" = "cn" ] && [ -d /etc/zypp/repos.d ]; then
    sed -i 's|http://download.opensuse.org|https://mirrors.tuna.tsinghua.edu.cn/opensuse|g; s|https://download.opensuse.org|https://mirrors.tuna.tsinghua.edu.cn/opensuse|g' /etc/zypp/repos.d/*.repo 2>/dev/null || true
  fi

  zypper --non-interactive --gpg-auto-import-keys refresh
  zypper --non-interactive install --no-recommends \
    ca-certificates curl git python3 xz tar gzip findutils procps openssl libatomic1 unzip bash
  zypper clean --all || true
}

stage_system_deps() {
  OS_ID="$(read_os_field ID)"
  log "Detected distro ID=${OS_ID:-unknown}"
  case "${OS_ID}" in
    ubuntu) install_ubuntu_deps ;;
    kali) install_kali_deps ;;
    debian) install_debian_deps ;;
    fedora|rocky|almalinux|centos) install_dnf_deps "${OS_ID}" ;;
    arch|archarm) install_arch_deps ;;
    opensuse*|sles) install_zypper_deps ;;
    *)
      if command -v apt-get >/dev/null 2>&1; then
        install_debian_deps
      elif command -v dnf >/dev/null 2>&1; then
        install_dnf_deps "${OS_ID:-rpm}"
      elif command -v pacman >/dev/null 2>&1; then
        install_arch_deps
      elif command -v zypper >/dev/null 2>&1; then
        install_zypper_deps
      else
        log "ERROR: Unsupported package manager for distro ${OS_ID}"
        exit 1
      fi
      ;;
  esac

  # Verify required tools across all distros
  curl --version >/dev/null
  git --version >/dev/null
  xz --version >/dev/null
  tar --version >/dev/null
  openssl version >/dev/null
  log "System dependencies ready (${OS_ID})"
}

stage_node_runtime() {
  if [ -x /usr/local/bin/node ] && [ "$(/usr/local/bin/node -v 2>/dev/null || true)" = "v${NODE_VERSION}" ]; then
    log "Node.js v${NODE_VERSION} already ready, skipping"
    return 0
  fi

  if [ -z "${NODE_SHA256}" ]; then
    log "ERROR: Missing mandatory Node.js SHA-256 checksum"
    exit 1
  fi

  log "Downloading Node.js v${NODE_VERSION} (linux-arm64)..."
  NODE_TAR="/tmp/node-v${NODE_VERSION}-linux-arm64.tar.xz"
  rm -f "${NODE_TAR}"
  if ! curl -fL --silent --show-error --retry 3 --connect-timeout 20 -o "${NODE_TAR}" "${NODE_URL_PRIMARY}"; then
    log "Primary Node mirror failed, trying fallback..."
    curl -fL --silent --show-error --retry 3 --connect-timeout 20 -o "${NODE_TAR}" "${NODE_URL_FALLBACK}"
  fi

  ACTUAL_SHA="$(sha256sum "${NODE_TAR}" | awk '{print $1}')"
  if [ "${ACTUAL_SHA}" != "${NODE_SHA256}" ]; then
    rm -f "${NODE_TAR}"
    log "ERROR: Node.js SHA-256 mismatch: got ${ACTUAL_SHA}, expected ${NODE_SHA256}"
    exit 1
  fi
  log "Node.js SHA-256 verified"

  log "Extracting Node.js v${NODE_VERSION}..."
  rm -rf /opt/node
  mkdir -p /opt/node
  tar -xJf "${NODE_TAR}" --strip-components=1 -C /opt/node
  rm -f "${NODE_TAR}"

  mkdir -p /usr/local/bin
  ln -sf /opt/node/bin/node /usr/local/bin/node
  ln -sf /opt/node/bin/npm /usr/local/bin/npm
  ln -sf /opt/node/bin/npx /usr/local/bin/npx
  if [ -x /opt/node/bin/corepack ]; then
    ln -sf /opt/node/bin/corepack /usr/local/bin/corepack
  fi

  log "Node.js ready: $(/usr/local/bin/node -v), npm $(/usr/local/bin/npm -v)"
}

stage_paseo_cli() {
  export PATH="/opt/node/bin:/root/.local/bin:/root/.opencode/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
  export npm_config_registry="${NPM_REGISTRY}"
  export npm_config_maxsockets=4
  export npm_config_audit=false
  export npm_config_fund=false
  export npm_config_update_notifier=false

  CURRENT_PASEO="$(paseo --version 2>/dev/null | head -n 1 || true)"
  if [ "${FORCE_PASEO_REINSTALL}" != "1" ] && [ -n "${CURRENT_PASEO}" ] && { [ "${PASEO_CLI_TAG}" = "latest" ] || [ "${CURRENT_PASEO}" = "${PASEO_CLI_TAG}" ]; }; then
    log "Paseo CLI ${CURRENT_PASEO} already ready, skipping install"
  else
    log "Installing @getpaseo/cli@${PASEO_CLI_TAG} (registry=${NPM_REGISTRY})..."
    npm install -g "@getpaseo/cli@${PASEO_CLI_TAG}"
    npm cache clean --force || true
  fi

  log "Verifying Paseo CLI & node-pty native module..."
  paseo --version
  node -e '
    const path = require("node:path");
    const fs = require("node:fs");
    const bases = [
      "/opt/node/lib/node_modules/@getpaseo/cli/node_modules",
      "/usr/local/lib/node_modules/@getpaseo/cli/node_modules",
    ];
    const candidates = bases.flatMap((base) => [
      path.join(base, "@getpaseo/server/node_modules/node-pty"),
      path.join(base, "node-pty"),
    ]);
    const target = candidates.find((p) => fs.existsSync(p));
    if (!target) {
      console.error("TASEO_PTY_INCOMPATIBLE: node-pty not found under", bases);
      process.exit(1);
    }
    let pty;
    try {
      pty = require(target);
    } catch (err) {
      console.error("TASEO_PTY_INCOMPATIBLE:", err && err.message ? err.message : String(err));
      process.exit(1);
    }
    const term = pty.spawn("/bin/sh", ["-c", "echo TASEO_PTY_OK"], { cols: 80, rows: 24, cwd: "/root" });
    let out = "";
    term.onData((d) => { out += d; });
    term.onExit(({ exitCode }) => {
      if (exitCode !== 0 || !out.includes("TASEO_PTY_OK")) {
        console.error("TASEO_PTY_INCOMPATIBLE: exit=" + exitCode + " out=" + out);
        process.exit(1);
      }
      console.log("PTY_VERIFIED_OK");
      process.exit(0);
    });
    setTimeout(() => { console.error("TASEO_PTY_INCOMPATIBLE: timeout"); process.exit(1); }, 10000);
  '
  log "Paseo ($(paseo --version 2>/dev/null | head -n 1)) & node-pty verified"
}

stage_paseo_config_and_plugin() {
  mkdir -p /root/.paseo /root/workspace

  if [ ! -f /root/.npmrc ]; then
    cat > /root/.npmrc <<EOF
registry=${NPM_REGISTRY}
maxsockets=4
audit=false
fund=false
update-notifier=false
EOF
  fi

  node -e '
    const fs = require("node:fs");
    const cfgPath = "/root/.paseo/config.json";
    let cfg = {};
    let existed = false;
    if (fs.existsSync(cfgPath)) {
      existed = true;
      const raw = fs.readFileSync(cfgPath, "utf8").trim();
      if (raw.length > 0) {
        try {
          const parsed = JSON.parse(raw);
          if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
            process.exit(0);
          }
          cfg = parsed;
        } catch {
          process.exit(0);
        }
      }
    }
    let changed = !existed;
    if (cfg.pluginsEnabled === undefined) {
      cfg.pluginsEnabled = true;
      changed = true;
    }
    if (!cfg.features || typeof cfg.features !== "object") {
      cfg.features = {};
      changed = true;
    }
    if (!cfg.features.webUi || typeof cfg.features.webUi !== "object") {
      cfg.features.webUi = { enabled: true };
      changed = true;
    } else if (cfg.features.webUi.enabled === undefined) {
      cfg.features.webUi.enabled = true;
      changed = true;
    }
    if (changed) {
      const tmpPath = cfgPath + ".taseo.tmp";
      fs.writeFileSync(tmpPath, JSON.stringify(cfg, null, 2) + "\n", { mode: 0o600 });
      fs.chmodSync(tmpPath, 0o600);
      fs.renameSync(tmpPath, cfgPath);
    }
  '

  if [ ! -f /root/workspace/AGENTS.md ]; then
    cat > /root/workspace/AGENTS.md <<'EOF'
# Taseo Mobile AI Workstation

You are running inside an isolated Linux arm64 environment (PRoot) on an Android device via Taseo + Paseo.
- Default working directory: `/root/workspace`.
- Kernel sandboxes (bubblewrap / Landlock / user namespaces) are unavailable under Android PRoot.
- Keep responses concise and mobile-friendly.
EOF
  fi

  if [ -f /opt/taseo-plugin/package.json ]; then
    HAS_DEPS="$(node -e 'const p=require("/opt/taseo-plugin/package.json"); console.log(p.dependencies && Object.keys(p.dependencies).length > 0 ? "1" : "0")' 2>/dev/null || echo 0)"
    if [ "${HAS_DEPS}" = "1" ] && [ ! -d /opt/taseo-plugin/node_modules ]; then
      log "Installing bundled plugin ${PLUGIN_ID} runtime deps..."
      (cd /opt/taseo-plugin && npm install --omit=dev --no-audit --no-fund)
    fi
  fi

  log "Default Paseo config & plugin ready"
}

case "${STAGE}" in
  system_deps) stage_system_deps ;;
  node_runtime) stage_node_runtime ;;
  paseo_cli) stage_paseo_cli ;;
  paseo_config) stage_paseo_config_and_plugin ;;
  all)
    stage_system_deps
    stage_node_runtime
    stage_paseo_cli
    stage_paseo_config_and_plugin
    ;;
  *)
    echo "Unknown stage: ${STAGE}" >&2
    exit 2
    ;;
esac
