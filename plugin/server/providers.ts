import { existsSync } from "node:fs";
import path from "node:path";
import { execCommand, type PluginHandlerContext } from "@getpaseo/plugin/server";
import {
  type AgentDetail,
  type AgentModelInfo,
  type DiscoveredOtherProvider,
  type PaseoProviderStatus,
  PLUGIN_VERSION,
  SUPPORTED_AGENT_IDS,
  type SupportedAgentId,
  type SupportedAgentOverview,
} from "../shared/contracts";
import { getActiveJob, getLatestJobForTarget } from "./jobs";
import { readProviderEnvMap } from "./keys";
import { buildStandardPath, maskSecret, redactSecrets, standardChildEnv } from "./paths";

type PaseoApi = PluginHandlerContext["paseo"];

export interface SupportedAgentCatalogEntry {
  id: SupportedAgentId;
  name: string;
  binary: string;
  shortDescription: string;
  installMethodSummary: string;
  minDiskMb: number;
  nativeUpdateHint: string;
}

export const SUPPORTED_AGENT_CATALOG: Record<SupportedAgentId, SupportedAgentCatalogEntry> = {
  pi: {
    id: "pi",
    name: "Pi",
    binary: "pi",
    shortDescription: "Lightweight multi-model CLI agent with native DeepSeek, OpenAI, OpenRouter & OpenCode Go support",
    installMethodSummary: "npm global install (@earendil-works/pi-coding-agent)",
    minDiskMb: 350,
    nativeUpdateHint: "Update directly from Paseo Providers -> Pi after installation",
  },
  codex: {
    id: "codex",
    name: "Codex",
    binary: "codex",
    shortDescription: "OpenAI terminal workspace agent (uses OPENAI_API_KEY; Full Access recommended)",
    installMethodSummary: "npm global install (@openai/codex)",
    minDiskMb: 600,
    nativeUpdateHint: "Update directly from Paseo Providers -> Codex after installation",
  },
  opencode: {
    id: "opencode",
    name: "OpenCode",
    binary: "opencode",
    shortDescription: "Open-source multi-model agent (V2) with native DeepSeek, OpenAI, OpenRouter & OpenCode Go support",
    installMethodSummary: "Official V2 installer (~/.opencode/bin/opencode)",
    minDiskMb: 400,
    nativeUpdateHint: "Update directly from Paseo Providers -> OpenCode (restart recommended after update)",
  },
  omp: {
    id: "omp",
    name: "Oh My Pi",
    binary: "omp",
    shortDescription: "Enhanced Pi fork with Rust core; native DeepSeek, OpenAI, OpenRouter & OpenCode Go support",
    installMethodSummary: "Official signed binary (~/.local/bin/omp, ~350 MB)",
    minDiskMb: 550,
    nativeUpdateHint: "Update directly from Paseo Providers -> Oh My Pi after installation",
  },
};

export function isSupportedAgentId(id: string): id is SupportedAgentId {
  return id === "pi" || id === "codex" || id === "opencode" || id === "omp";
}

export function findBinaryInPath(binary: string): string | null {
  for (const dir of buildStandardPath(process.env.PATH).split(":")) {
    if (!dir) continue;
    const candidate = path.join(dir, binary);
    if (existsSync(candidate)) return candidate;
  }
  return null;
}

export async function probeBinaryVersion(binPath: string): Promise<string | null> {
  try {
    const res = await execCommand(binPath, ["--version"], {
      timeout: 8_000,
      env: standardChildEnv(),
    });
    const line = (res.stdout || res.stderr).trim().split("\n")[0]?.trim() || "";
    return line ? line.slice(0, 64) : "installed";
  } catch {
    return null;
  }
}

export async function getAvailableDiskMb(): Promise<number> {
  try {
    const res = await execCommand(
      "/bin/sh",
      ["-c", "df -m /root 2>/dev/null | tail -n 1 | awk '{print $4}'"],
      { timeout: 5_000, env: standardChildEnv() },
    );
    return Number.parseInt(res.stdout.trim(), 10) || 0;
  } catch {
    return 0;
  }
}

function normalizePaseoStatus(raw: string | undefined): PaseoProviderStatus {
  if (raw === "ready" || raw === "loading" || raw === "error" || raw === "unavailable") {
    return raw;
  }
  return "unregistered";
}

interface SnapshotProviderLike {
  provider: string;
  label?: string;
  description?: string;
  source?: "builtin" | "custom";
  enabled?: boolean;
  status?: string;
  error?: string | null;
  installation?: {
    updateUrl?: string;
    canUpdate?: boolean;
    inspection?: {
      status?: "installed" | "not_installed" | "error";
      version?: string;
    };
  };
  models?: Array<{ id: string; label: string; description?: string; isDefault?: boolean }>;
}

async function fetchPaseoSnapshot(paseo: PaseoApi): Promise<{
  connected: boolean;
  error: string | null;
  byId: Map<string, SnapshotProviderLike>;
}> {
  try {
    const snap = (await paseo.providers.snapshot()) as {
      entries?: SnapshotProviderLike[];
    };
    const byId = new Map<string, SnapshotProviderLike>();
    for (const p of snap?.entries ?? []) {
      byId.set(p.provider, p);
    }
    return { connected: true, error: null, byId };
  } catch (err) {
    return {
      connected: false,
      error: err instanceof Error ? err.message : String(err),
      byId: new Map(),
    };
  }
}

function isPaseoInstalled(entry: SnapshotProviderLike | undefined): boolean {
  return entry?.installation?.inspection?.status === "installed";
}

function paseoInstalledVersion(entry: SnapshotProviderLike | undefined): string | null {
  return entry?.installation?.inspection?.status === "installed"
    ? (entry.installation.inspection.version ?? null)
    : null;
}

async function buildSupportedOverview(
  id: SupportedAgentId,
  paseoEntry: SnapshotProviderLike | undefined,
  envMap: Record<string, Record<string, string>>,
): Promise<SupportedAgentOverview> {
  const spec = SUPPORTED_AGENT_CATALOG[id];
  const binPath = findBinaryInPath(spec.binary);
  const version =
    paseoInstalledVersion(paseoEntry) ||
    (binPath ? await probeBinaryVersion(binPath) : null);

  const activeJob = getActiveJob();
  const providerEnv = envMap[id] ?? {};
  const configuredEnvKeys = Object.keys(providerEnv).filter((k) => Boolean(providerEnv[k]?.trim()));

  return {
    id,
    name: spec.name,
    shortDescription: spec.shortDescription,
    installMethodSummary: spec.installMethodSummary,
    minDiskMb: spec.minDiskMb,
    nativeUpdateHint: spec.nativeUpdateHint,
    binaryFound: Boolean(binPath) || isPaseoInstalled(paseoEntry),
    binaryPath: binPath,
    installedVersion: version,
    paseoRecognized: Boolean(paseoEntry),
    paseoEnabled: Boolean(paseoEntry?.enabled),
    paseoStatus: normalizePaseoStatus(paseoEntry?.status),
    paseoError: paseoEntry?.error ? redactSecrets(paseoEntry.error) : null,
    canNativeUpdate: Boolean(paseoEntry?.installation?.canUpdate || paseoEntry?.installation?.updateUrl),
    modelCount: paseoEntry?.models?.length ?? 0,
    configuredEnvKeys,
    activeJob: activeJob && activeJob.targetId === id ? activeJob : null,
  };
}

export async function getAgentsOverview(paseo: PaseoApi) {
  const [snap, diskAvailableMb] = await Promise.all([
    fetchPaseoSnapshot(paseo),
    getAvailableDiskMb(),
  ]);
  const envMap = readProviderEnvMap();

  const supported = await Promise.all(
    SUPPORTED_AGENT_IDS.map((id) => buildSupportedOverview(id, snap.byId.get(id), envMap)),
  );

  const supportedSet = new Set<string>(SUPPORTED_AGENT_IDS);
  const others: DiscoveredOtherProvider[] = [];
  for (const [id, entry] of snap.byId.entries()) {
    if (supportedSet.has(id)) continue;
    const status = normalizePaseoStatus(entry.status);
    const isInstalled = isPaseoInstalled(entry);
    const hasActivity = status === "ready" || status === "loading" || status === "error";
    if (!isInstalled && !hasActivity) continue;
    others.push({
      id,
      label: entry.label || id,
      description: entry.description ?? null,
      source: entry.source ?? null,
      enabled: Boolean(entry.enabled),
      status,
      error: entry.error ? redactSecrets(entry.error) : null,
      installedVersion: paseoInstalledVersion(entry),
      modelCount: entry.models?.length ?? 0,
      canNativeUpdate: Boolean(entry.installation?.canUpdate || entry.installation?.updateUrl),
    });
  }
  others.sort((a, b) => Number(b.status === "ready") - Number(a.status === "ready") || a.label.localeCompare(b.label));

  return {
    pluginVersion: PLUGIN_VERSION,
    diskAvailableMb,
    paseoConnected: snap.connected,
    paseoError: snap.error,
    supported,
    others,
    activeJob: getActiveJob(),
  };
}

export async function getAgentDetail(
  paseo: PaseoApi,
  agentId: string,
  includeDiagnostic: boolean,
): Promise<AgentDetail> {
  const [snap, diskAvailableMb] = await Promise.all([
    fetchPaseoSnapshot(paseo),
    getAvailableDiskMb(),
  ]);
  const envMap = readProviderEnvMap();
  const paseoEntry = snap.byId.get(agentId);
  const supported = isSupportedAgentId(agentId)
    ? await buildSupportedOverview(agentId, paseoEntry, envMap)
    : null;

  const other: DiscoveredOtherProvider | null =
    !supported && paseoEntry
      ? {
          id: paseoEntry.provider,
          label: paseoEntry.label || paseoEntry.provider,
          description: paseoEntry.description ?? null,
          source: paseoEntry.source ?? null,
          enabled: Boolean(paseoEntry.enabled),
          status: normalizePaseoStatus(paseoEntry.status),
          error: paseoEntry.error ? redactSecrets(paseoEntry.error) : null,
          installedVersion: paseoInstalledVersion(paseoEntry),
          modelCount: paseoEntry.models?.length ?? 0,
          canNativeUpdate: Boolean(paseoEntry.installation?.canUpdate || paseoEntry.installation?.updateUrl),
        }
      : null;

  let models: AgentModelInfo[] =
    paseoEntry?.models?.map((m) => ({
      id: m.id,
      label: m.label || m.id,
      description: m.description,
      isDefault: m.isDefault,
    })) ?? [];
  let modelsError: string | null = null;

  if (paseoEntry?.enabled && models.length === 0) {
    try {
      const res = (await paseo.providers.listModels(agentId)) as {
        models?: Array<{ id: string; label?: string; description?: string; isDefault?: boolean }>;
        error?: string | null;
      };
      if (Array.isArray(res?.models) && res.models.length > 0) {
        models = res.models.map((m) => ({
          id: m.id,
          label: m.label || m.id,
          description: m.description,
          isDefault: m.isDefault,
        }));
      }
      if (res?.error) modelsError = redactSecrets(res.error);
    } catch (err) {
      modelsError = redactSecrets(err instanceof Error ? err.message : String(err));
    }
  }

  let diagnosticText: string | null = null;
  if (includeDiagnostic && paseoEntry) {
    try {
      const diag = (await paseo.providers.diagnostic(agentId)) as { diagnostic?: string; text?: string };
      const rawText = diag?.diagnostic ?? diag?.text ?? null;
      diagnosticText = rawText ? redactSecrets(rawText) : null;
    } catch (err) {
      diagnosticText = `Diagnostic read failed: ${redactSecrets(err instanceof Error ? err.message : String(err))}`;
    }
  }

  const providerEnv = envMap[agentId] ?? {};
  const envVars = Object.entries(providerEnv)
    .filter(([, val]) => Boolean(val?.trim()))
    .map(([envVar, val]) => ({
      envVar,
      keyMask: maskSecret(val),
    }));

  return {
    id: agentId,
    isSupported: Boolean(supported),
    supported,
    other,
    models: models.slice(0, 80),
    modelsError,
    diagnosticText,
    envVars,
    diskAvailableMb,
    recentJob: getLatestJobForTarget(agentId),
  };
}
