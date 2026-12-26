#!/bin/sh
set -eu

PORT="${PASEO_PORT:-6768}"
export PASEO_HOME="/root/.paseo"
export PASEO_LISTEN="127.0.0.1:${PORT}"
export PASEO_WEB_UI_ENABLED="true"
export PASEO_RELAY_ENABLED="false"
export PASEO_VOICE_MODE_ENABLED="false"
export PASEO_DICTATION_ENABLED="false"
export PASEO_CORS_ORIGINS="${PASEO_CORS_ORIGINS:-http://127.0.0.1:6767,http://localhost:6767}"
export PATH="/opt/node/bin:/root/.local/bin:/root/.opencode/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:/opt/taseo-scripts"
export npm_config_registry="${TASEO_NPM_REGISTRY:-https://registry.npmmirror.com}"

mkdir -p /root/.paseo /root/workspace

# Fast path for normal cold starts: skip all extra Node/paseo CLI forks when
# workspace + bundled plugin have already been registered in this environment.
STAMP="/root/.paseo/.taseo-registered-v1"
NEED_SETUP=0
if [ ! -f "${STAMP}" ]; then
  NEED_SETUP=1
elif ! grep -q '/opt/taseo-plugin' /root/.paseo/config.json 2>/dev/null; then
  NEED_SETUP=1
fi

if [ "${NEED_SETUP}" = "1" ]; then
  # One-time post-startup helper:
  # 1) Wait cheaply via curl until HTTP /api/health returns 200 (0 Node forks during boot).
  # 2) Use this environment's loopback endpoint. CLI home discovery can
  #    fail under PRoot even when the daemon is healthy. Retry until WS is ready
  #    (HTTP listens before WS calls beginAcceptingConnections in Paseo 0.22.4).
  # 3) Write stamp ONLY when BOTH workspace project AND bundled plugin succeed.
  (
    i=0
    while [ "$i" -lt 120 ]; do
      if curl -sf --max-time 1 "http://127.0.0.1:${PORT}/api/health" >/dev/null 2>&1; then
        break
      fi
      sleep 1
      i=$((i + 1))
    done

    PROJECTS_OUT=""
    CLI_READY=0
    j=0
    while [ "$j" -lt 30 ]; do
      if PROJECTS_OUT="$(paseo project ls --host "${PASEO_LISTEN}" 2>/dev/null)"; then
        CLI_READY=1
        break
      fi
      sleep 1
      j=$((j + 1))
    done

    if [ "${CLI_READY}" = "1" ]; then
      PROJ_OK=0
      if printf '%s\n' "${PROJECTS_OUT}" | grep -q "/root/workspace"; then
        PROJ_OK=1
      elif paseo project create /root/workspace --host "${PASEO_LISTEN}" >/dev/null 2>&1; then
        PROJ_OK=1
      fi

      PLUGIN_OK=0
      if [ -f /opt/taseo-plugin/paseo-plugin.json ]; then
        PLUGINS_OUT="$(paseo plugin ls --host "${PASEO_LISTEN}" 2>/dev/null || true)"
        if printf '%s\n' "${PLUGINS_OUT}" | grep -q "/root/.taseo-plugin"; then
          paseo plugin remove taseo-control --host "${PASEO_LISTEN}" >/dev/null 2>&1 || true
          PLUGINS_OUT=""
        fi
        if printf '%s\n' "${PLUGINS_OUT}" | grep -q "taseo-control"; then
          PLUGIN_OK=1
        elif paseo plugin install /opt/taseo-plugin --id taseo-control --host "${PASEO_LISTEN}" >/dev/null 2>&1; then
          PLUGIN_OK=1
        fi
      fi

      if [ "${PROJ_OK}" = "1" ] && [ "${PLUGIN_OK}" = "1" ]; then
        touch "${STAMP}" 2>/dev/null || true
      fi
    fi
  ) &
fi

echo "$$" > /root/.paseo/taseo-daemon.pid
exec paseo daemon run
