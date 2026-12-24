import { existsSync, readFileSync } from "node:fs";
import path from "node:path";
import { execCommand, type PluginHandlerContext } from "@getpaseo/plugin/server";
import { type EnvStatus, type HostStorageMode, type MsgParams, PLUGIN_VERSION } from "../shared/contracts";
import { getActiveJob } from "./jobs";
import {
  PASEO_HOME,
  redactSecrets,
  standardChildEnv,
  WORKSPACE_DIR,
  writePrivateFileAtomic,
} from "./paths";

type PaseoApi = PluginHandlerContext["paseo"];

let cachedVersions: { npmVersion: string; paseoVersion: string; at: number } | null = null;
let latestPaseo: PaseoApi | null = null;
let safetyRecheckTimer: ReturnType<typeof setTimeout> | null = null;
let idleEpoch = 0;
let disposed = false;
let probeRetryCount = 0;
const activeTurnAgentIds = new Set<string>();

const SAFETY_RECHECK_MS = 30_000;
const MAX_UNKNOWN_RETRIES = 3;

async function runSimple(cmd: string, args: string[], fallback = "unknown", timeout = 10_000): Promise<string> {
  try {
    const res = await execCommand(cmd, args, {
      timeout,
      env: standardChildEnv(),
    });
    return res.stdout.trim().split("\n")[0]?.trim() || fallback;
  } catch {
    return fallback;
  }
}

export function invalidateVersionCache(): void {
  cachedVersions = null;
}

function readPackageJsonVersion(candidates: string[]): string | null {
  for (const pkgPath of candidates) {
    try {
      if (!existsSync(pkgPath)) continue;
      const parsed = JSON.parse(readFileSync(pkgPath, "utf8")) as { version?: unknown };
      if (typeof parsed.version === "string" && parsed.version.trim()) {
        return parsed.version.trim();
      }
    } catch {
      // try next candidate
    }
  }
  return null;
}

function clearSafetyTimer(): void {
  if (safetyRecheckTimer) {
    clearTimeout(safetyRecheckTimer);
    safetyRecheckTimer = null;
  }
}

function scheduleSafetyRecheck(delayMs = SAFETY_RECHECK_MS): void {
  if (disposed || !latestPaseo) return;
  clearSafetyTimer();
  safetyRecheckTimer = setTimeout(() => {
    safetyRecheckTimer = null;
    void calibrateIdleStateFromSdk();
  }, delayMs);
}

function writeIdleSnapshotFile(
  state: "busy" | "idle" | "unknown",
  activeCount: number,
  hasOpenTerminals: boolean,
): boolean {
  if (disposed) return false;
  const snapshotPath = path.join(PASEO_HOME, "taseo-idle.json");
  const payload = JSON.stringify({
    state,
    activeCount,
    hasOpenTerminals,
    pluginPid: process.pid,
    runId: process.env.TASEO_RUN_ID || "",
    updatedAtMs: Date.now(),
  });
  const res = writePrivateFileAtomic(snapshotPath, `${payload}\n`);
  return res.ok;
}

export function startIdleStatusPublisher(): void {
  disposed = false;
  idleEpoch += 1;
  probeRetryCount = 0;
  // Write initial UNKNOWN once and wait for real events — NO permanent polling timer while untouched!
  writeIdleSnapshotFile("unknown", 0, false);
}

export function stopIdleStatusPublisher(): void {
  disposed = true;
  idleEpoch += 1;
  clearSafetyTimer();
  latestPaseo = null;
  activeTurnAgentIds.clear();
}

export function capturePaseoForIdleProbe(paseo: PaseoApi, skipAutoProbe = false): void {
  const firstCapture = latestPaseo === null;
  latestPaseo = paseo;
  if (firstCapture && !skipAutoProbe && !getActiveJob() && activeTurnAgentIds.size === 0) {
    void publishIdleSnapshotNow();
  }
}

export function noteAgentTurnStart(agentId: string): void {
  if (disposed) return;
  idleEpoch += 1;
  activeTurnAgentIds.add(agentId);
  writeIdleSnapshotFile("busy", activeTurnAgentIds.size + (getActiveJob() ? 1 : 0), false);
  // Schedule 30s safety-net calibration in case a turn.after event is ever missed
  scheduleSafetyRecheck();
}

export function noteAgentTurnEnd(agentId: string): void {
  if (disposed) return;
  idleEpoch += 1;
  activeTurnAgentIds.delete(agentId);
  void publishIdleSnapshotNow();
}

export function noteJobStateChanged(): void {
  if (disposed) return;
  idleEpoch += 1;
  const activeJob = getActiveJob();
  if (activeJob) {
    writeIdleSnapshotFile("busy", activeTurnAgentIds.size + 1, false);
    scheduleSafetyRecheck();
  } else {
    void publishIdleSnapshotNow();
  }
}

interface AgentLike {
  id?: string | null;
  status?: string | null;
  waitingOn?: number | null;
  backgroundWork?: {
    count?: number | null;
    runningCount?: number | null;
    heartbeatCount?: number | null;
    totalCount?: number | null;
  } | null;
}

function isAgentEntryBusy(agent: AgentLike | null | undefined): boolean {
  if (!agent) return false;
  if (agent.status === "running") return true;
  if (typeof agent.waitingOn === "number" && agent.waitingOn > 0) return true;
  const bg = agent.backgroundWork;
  if (bg) {
    const running = typeof bg.runningCount === "number" ? bg.runningCount : 0;
    const count = typeof bg.count === "number" ? bg.count : 0;
    const hb = typeof bg.heartbeatCount === "number" ? bg.heartbeatCount : 0;
    const legacyTotal = typeof bg.totalCount === "number" ? bg.totalCount : 0;
    if (running > 0 || count > 0 || hb > 0 || legacyTotal > 0) return true;
  }
  return false;
}

async function querySdkActivity(paseo: PaseoApi): Promise<{
  ok: boolean;
  busyAgentIds: Set<string>;
  hasOpenTerminals: boolean;
}> {
  const busyAgentIds = new Set<string>();
  let cursor: string | undefined;
  let pages = 0;

  try {
    // Page through ALL agents including background agents (Paseo defaults includeBackground=false, limit=200)
    while (pages < 10) {
      pages += 1;
      const listFn = paseo.agents.list as unknown as (opts?: Record<string, unknown>) => Promise<{
        entries?: Array<{ agent?: AgentLike } | AgentLike>;
        pageInfo?: { hasMore?: boolean; nextCursor?: string | null } | null;
      }>;
      const res = await Promise.race([
        listFn({ includeBackground: true, ...(cursor ? { cursor } : {}) }),
        new Promise<never>((_, reject) => setTimeout(() => reject(new Error("timeout")), 4_000)),
      ]);

      const entries = Array.isArray(res?.entries) ? res.entries : [];
      for (const item of entries) {
        const candidate =
          item && typeof item === "object" && "agent" in item && item.agent
            ? item.agent
            : (item as AgentLike);
        if (isAgentEntryBusy(candidate)) {
          busyAgentIds.add(candidate.id || `busy_${busyAgentIds.size}`);
        }
      }

      if (res?.pageInfo?.hasMore) {
        if (!res.pageInfo.nextCursor) {
          // Incomplete page with no cursor -> refuse to declare IDLE
          return { ok: false, busyAgentIds, hasOpenTerminals: true };
        }
        cursor = res.pageInfo.nextCursor;
      } else {
        break;
      }
    }

    // Check open terminals separately: open terminals NEVER hold WakeLock, but block auto-reclaim
    let hasOpenTerminals = false;
    try {
      const termApi = (paseo as unknown as {
        terminals?: { list?: () => Promise<{ terminals?: unknown[]; entries?: unknown[] } | unknown[]> };
      }).terminals;
      if (termApi?.list) {
        const tRes = await Promise.race([
          termApi.list(),
          new Promise<never>((_, reject) => setTimeout(() => reject(new Error("timeout")), 3_000)),
        ]);
        const list = Array.isArray(tRes)
          ? tRes
          : Array.isArray(tRes?.terminals)
            ? tRes.terminals
            : Array.isArray(tRes?.entries)
              ? tRes.entries
              : [];
        hasOpenTerminals = list.length > 0;
      }
    } catch {
      // Conservative on terminal query error: block auto-reclaim but do not hold WakeLock
      hasOpenTerminals = true;
    }

    return { ok: true, busyAgentIds, hasOpenTerminals };
  } catch {
    return { ok: false, busyAgentIds, hasOpenTerminals: true };
  }
}

/**
 * Event-driven busy/idle publisher with monotonic epoch guard:
 * - Fast path when local active job or activeTurnAgentIds is non-empty -> immediately BUSY.
 * - Otherwise probes Paseo SDK; discards result if a newer event incremented `idleEpoch`.
 * - Once confirmed IDLE (and written), clears ALL timers => 0 wakeups while idle!
 */
export async function publishIdleSnapshotNow(): Promise<void> {
  if (disposed) return;
  const epoch = idleEpoch;

  if (getActiveJob() || activeTurnAgentIds.size > 0) {
    writeIdleSnapshotFile("busy", activeTurnAgentIds.size + (getActiveJob() ? 1 : 0), false);
    scheduleSafetyRecheck();
    return;
  }

  const paseo = latestPaseo;
  if (!paseo) {
    writeIdleSnapshotFile("unknown", 0, false);
    clearSafetyTimer();
    return;
  }

  const probe = await querySdkActivity(paseo);
  // Discard stale async probe if ANY newer state change happened while awaiting SDK
  if (disposed || epoch !== idleEpoch) return;
  // Re-check local job / turns right before committing snapshot
  if (getActiveJob() || activeTurnAgentIds.size > 0) {
    writeIdleSnapshotFile("busy", activeTurnAgentIds.size + (getActiveJob() ? 1 : 0), probe.hasOpenTerminals);
    scheduleSafetyRecheck();
    return;
  }

  if (!probe.ok) {
    writeIdleSnapshotFile("unknown", 0, true);
    if (probeRetryCount < MAX_UNKNOWN_RETRIES) {
      probeRetryCount += 1;
      scheduleSafetyRecheck(SAFETY_RECHECK_MS * probeRetryCount);
    } else {
      clearSafetyTimer();
    }
    return;
  }

  probeRetryCount = 0;
  if (probe.busyAgentIds.size > 0) {
    writeIdleSnapshotFile("busy", probe.busyAgentIds.size, probe.hasOpenTerminals);
    scheduleSafetyRecheck();
  } else {
    const wrote = writeIdleSnapshotFile("idle", 0, probe.hasOpenTerminals);
    if (wrote) {
      // Confirmed IDLE and persisted => zero periodic wakeups until next real event!
      clearSafetyTimer();
    } else {
      scheduleSafetyRecheck();
    }
  }
}

/**
 * Safety-net 30s calibration: bypasses `activeTurnAgentIds` by checking real Paseo SDK state
 * so a missed `agent.turn.after` event can NEVER leave WakeLock stuck on BUSY forever.
 */
async function calibrateIdleStateFromSdk(): Promise<void> {
  if (disposed) return;
  const epoch = idleEpoch;

  if (getActiveJob()) {
    writeIdleSnapshotFile("busy", activeTurnAgentIds.size + 1, false);
    scheduleSafetyRecheck();
    return;
  }

  const paseo = latestPaseo;
  if (!paseo) {
    writeIdleSnapshotFile("unknown", 0, false);
    clearSafetyTimer();
    return;
  }

  const probe = await querySdkActivity(paseo);
  if (disposed || epoch !== idleEpoch) return;
  if (getActiveJob()) {
    writeIdleSnapshotFile("busy", activeTurnAgentIds.size + 1, probe.hasOpenTerminals);
    scheduleSafetyRecheck();
    return;
  }

  if (!probe.ok) {
    // Keep conservative UNKNOWN on probe failure with bounded backoff
    writeIdleSnapshotFile("unknown", 0, true);
    if (probeRetryCount < MAX_UNKNOWN_RETRIES) {
      probeRetryCount += 1;
      scheduleSafetyRecheck(SAFETY_RECHECK_MS * probeRetryCount);
    } else {
      clearSafetyTimer();
    }
    return;
  }

  probeRetryCount = 0;
  // Reconcile stale local activeTurnAgentIds against real Paseo SDK state
  if (probe.busyAgentIds.size === 0 && activeTurnAgentIds.size > 0) {
    activeTurnAgentIds.clear();
  }

  if (probe.busyAgentIds.size > 0) {
    writeIdleSnapshotFile("busy", probe.busyAgentIds.size, probe.hasOpenTerminals);
    scheduleSafetyRecheck();
  } else {
    const wrote = writeIdleSnapshotFile("idle", 0, probe.hasOpenTerminals);
    if (wrote) {
      clearSafetyTimer();
    } else {
      scheduleSafetyRecheck();
    }
  }
}

function sendHostAction(actionName: string): { ok: true } | { ok: false; message: string; msgCode?: string; msgParams?: MsgParams } {
  const actionPath = path.join(PASEO_HOME, "taseo-control.action");
  return writePrivateFileAtomic(actionPath, `${actionName}\n`);
}

function getRootfsSizeMbFromHost(): number {
  const hostStatPath = path.join(PASEO_HOME, "taseo-storage.mb");
  try {
    if (existsSync(hostStatPath)) {
      const mb = Number.parseInt(readFileSync(hostStatPath, "utf8").trim(), 10);
      if (Number.isFinite(mb) && mb > 0) return mb;
    }
  } catch {
    // ignore
  }
  return 0;
}

/**
 * Resolves npm & Paseo CLI versions in 0ms by reading package.json directly across
 * standard Taseo Node prefixes (/opt/node & /usr/local), falling back lazily to CLI only if missing.
 */
async function resolveVersionsCached(): Promise<{ npmVersion: string; paseoVersion: string }> {
  if (cachedVersions && Date.now() - cachedVersions.at < 300_000) {
    return cachedVersions;
  }
  const npmFromPkg = readPackageJsonVersion([
    "/opt/node/lib/node_modules/npm/package.json",
    "/usr/local/lib/node_modules/npm/package.json",
  ]);
  const paseoFromPkg = readPackageJsonVersion([
    "/opt/node/lib/node_modules/@getpaseo/cli/package.json",
    "/usr/local/lib/node_modules/@getpaseo/cli/package.json",
  ]);

  const [npmVersion, paseoVersion] = await Promise.all([
    npmFromPkg ? Promise.resolve(npmFromPkg) : runSimple("npm", ["-v"]),
    paseoFromPkg ? Promise.resolve(paseoFromPkg) : runSimple("paseo", ["--version"]),
  ]);
  cachedVersions = { npmVersion, paseoVersion, at: Date.now() };
  return cachedVersions;
}

function readOsPrettyName(): string {
  try {
    if (existsSync("/etc/os-release")) {
      const text = readFileSync("/etc/os-release", "utf8");
      const m = text.match(/^PRETTY_NAME="?([^"\n]+)"?/m);
      if (m?.[1]) return m[1];
    }
  } catch {
    // ignore
  }
  return "Linux (glibc ARM64)";
}

function parseHostStorageMode(raw: string | undefined): HostStorageMode {
  if (raw === "scoped" || raw === "full") return raw;
  return "off";
}

export async function getEnvStatus(): Promise<EnvStatus> {
  const [versions, psOut, dfOut] = await Promise.all([
    resolveVersionsCached(),
    runSimple("/bin/sh", ["-c", "ps -e --no-headers 2>/dev/null | wc -l"], "0"),
    runSimple("/bin/sh", ["-c", "df -m /root 2>/dev/null | tail -n 1 | awk '{print $4}'"], "0"),
  ]);
  const rootfsSizeMb = getRootfsSizeMbFromHost();
  if (rootfsSizeMb === 0) {
    sendHostAction("refresh_storage");
  }

  return {
    pluginVersion: PLUGIN_VERSION,
    envId: process.env.TASEO_ENV_ID || "default",
    envName: process.env.TASEO_ENV_NAME || "Taseo",
    distroId: process.env.TASEO_DISTRO_ID || "debian-trixie",
    hostStorageMode: parseHostStorageMode(process.env.TASEO_HOST_STORAGE_MODE),
    rescueTargetEnvId: process.env.TASEO_RESCUE_TARGET?.trim() || null,
    debianVersion: readOsPrettyName(),
    nodeVersion: process.version,
    npmVersion: versions.npmVersion,
    paseoVersion: versions.paseoVersion,
    processCount: Number.parseInt(psOut, 10) || 0,
    rootfsSizeMb,
    diskAvailableMb: Number.parseInt(dfOut, 10) || 0,
    workspaceDir: WORKSPACE_DIR,
    activeJob: getActiveJob(),
  };
}

export async function cleanCache(): Promise<{
  ok: boolean;
  message: string;
  msgCode?: string;
  msgParams?: MsgParams;
}> {
  const active = getActiveJob();
  if (active) {
    return {
      ok: false,
      message: `Job in progress (${active.targetLabel}); wait for it to finish before cleaning cache.`,
      msgCode: "server.cleanBusy",
      msgParams: { target: active.targetLabel },
    };
  }
  try {
    const before = await runSimple(
      "/bin/sh",
      ["-c", "df -m /root 2>/dev/null | tail -n 1 | awk '{print $4}'"],
      "0",
    );
    await execCommand(
      "/bin/sh",
      [
        "-c",
        [
          "npm cache clean --force >/dev/null 2>&1 || true",
          "rm -rf /var/lib/apt/lists/* /var/cache/apt/archives/*.deb /var/cache/apt/*.bin 2>/dev/null || true",
          "rm -rf /var/cache/dnf/* /var/cache/libdnf5/* /var/cache/yum/* 2>/dev/null || true",
          "rm -rf /var/cache/pacman/pkg/* /var/cache/zypp/packages/* 2>/dev/null || true",
          "rm -rf /tmp/node-*.tar.xz /root/.npm/_cacache/* /root/.paseo/models 2>/dev/null || true",
        ].join("; "),
      ],
      { timeout: 60_000, env: standardChildEnv() },
    );
    const after = await runSimple(
      "/bin/sh",
      ["-c", "df -m /root 2>/dev/null | tail -n 1 | awk '{print $4}'"],
      "0",
    );
    sendHostAction("refresh_storage");
    const freed = Math.max(0, (Number.parseInt(after, 10) || 0) - (Number.parseInt(before, 10) || 0));
    return {
      ok: true,
      message: `Freed ~${freed} MB (${after} MB free)`,
      msgCode: "server.cleanFreed",
      msgParams: { freed, after },
    };
  } catch (err) {
    return { ok: false, message: err instanceof Error ? err.message : String(err) };
  }
}

export async function getRecentLogs(maxLines = 120): Promise<{ logs: string; lineCount: number }> {
  const logPath = path.join(PASEO_HOME, "daemon.log");
  if (!existsSync(logPath)) {
    return { logs: "", lineCount: 0 };
  }
  try {
    const content = readFileSync(logPath, "utf8");
    const lines = content
      .split("\n")
      .filter((line) => line.trim().length > 0 && !line.includes('"msg":"ws_runtime_metrics"'))
      .slice(-maxLines)
      .map((line) => {
        if (line.startsWith("{") && line.endsWith("}")) {
          try {
            const obj = JSON.parse(line) as {
              time?: number;
              level?: number;
              module?: string;
              pluginId?: string;
              msg?: string;
              message?: string;
              err?: { message?: string };
            };
            const ts = obj.time ? new Date(obj.time).toISOString().slice(11, 19) : "";
            const lvl = (obj.level ?? 30) >= 50 ? "ERR" : (obj.level ?? 30) >= 40 ? "WARN" : "INFO";
            const mod = obj.pluginId || obj.module || "daemon";
            const text = obj.message || obj.msg || line;
            const errSuffix = obj.err?.message ? ` (${obj.err.message})` : "";
            return `[${ts}] [${lvl}] [${mod}] ${text}${errSuffix}`;
          } catch {
            return line;
          }
        }
        return line;
      });
    const redacted = redactSecrets(lines.join("\n"));
    return { logs: redacted, lineCount: lines.length };
  } catch (err) {
    return {
      logs: err instanceof Error ? err.message : String(err),
      lineCount: 0,
    };
  }
}

export async function restartEngine(): Promise<{
  ok: boolean;
  message: string;
  msgCode?: string;
  msgParams?: MsgParams;
}> {
  const active = getActiveJob();
  if (active) {
    return {
      ok: false,
      message: `Job in progress (${active.targetLabel}); finish or cancel before restarting.`,
      msgCode: "server.restartBusy",
      msgParams: { target: active.targetLabel },
    };
  }
  const writeRes = sendHostAction("restart");
  if (!writeRes.ok) {
    return {
      ok: false,
      message: writeRes.message,
      msgCode: writeRes.msgCode,
      msgParams: writeRes.msgParams,
    };
  }
  return {
    ok: true,
    message: "Restart requested",
    msgCode: "server.restartRequested",
  };
}

export async function openHostUi(
  target: "env_manager" | "storage_settings",
): Promise<{ ok: boolean; message: string; msgCode?: string; msgParams?: MsgParams }> {
  const cmd = target === "storage_settings" ? "open_storage_settings" : "open_env_manager";
  const writeRes = sendHostAction(cmd);
  if (!writeRes.ok) {
    return {
      ok: false,
      message: writeRes.message,
      msgCode: writeRes.msgCode,
      msgParams: writeRes.msgParams,
    };
  }
  return {
    ok: true,
    message: "Opening Android host UI",
    msgCode: "server.openingHostUi",
  };
}
