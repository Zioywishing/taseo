import {
  execCommand,
  type PluginHandlerContext,
  type PluginSettings,
} from "@getpaseo/plugin/server";
import type {
  ApiKeyPresetTemplate,
  apiKeyProfilesSettings,
  ConfiguredApiKeyView,
  KeyProfileMeta,
  MsgParams,
  RemoteModelItem,
  SupportedAgentId,
} from "../shared/contracts";
import type { KeyLogoConfig } from "../shared/logos";
import {
  maskSecret,
  PASEO_CONFIG_PATH,
  readJsonObjectStrict,
  redactSecrets,
  standardChildEnv,
  writePrivateFileAtomic,
} from "./paths";

type PaseoApi = PluginHandlerContext["paseo"];
type ProfilesSettingsHandle = PluginSettings<typeof apiKeyProfilesSettings.schema>;

export const KEY_PRESETS: readonly ApiKeyPresetTemplate[] = [
  {
    preset: "deepseek",
    label: "DeepSeek",
    defaultName: "DeepSeek",
    defaultBaseUrl: "https://api.deepseek.com",
    defaultEnvVar: "DEEPSEEK_API_KEY",
    defaultBaseUrlEnvVar: null,
    defaultLogo: { kind: "preset", presetLogo: "deepseek" },
    recommendedProviders: ["pi", "opencode", "omp"],
    note: "Writes standard DEEPSEEK_API_KEY to Paseo env; works out of the box with Pi, OpenCode & Oh My Pi",
  },
  {
    preset: "openai",
    label: "OpenAI",
    defaultName: "OpenAI",
    defaultBaseUrl: "https://api.openai.com/v1",
    defaultEnvVar: "OPENAI_API_KEY",
    defaultBaseUrlEnvVar: "OPENAI_BASE_URL",
    defaultLogo: { kind: "preset", presetLogo: "openai" },
    recommendedProviders: ["pi", "codex", "opencode", "omp"],
    note: "Writes standard OPENAI_API_KEY; optionally write OPENAI_BASE_URL for proxy gateways",
  },
  {
    preset: "openrouter",
    label: "OpenRouter",
    defaultName: "OpenRouter",
    defaultBaseUrl: "https://openrouter.ai/api/v1",
    defaultEnvVar: "OPENROUTER_API_KEY",
    defaultBaseUrlEnvVar: null,
    defaultLogo: { kind: "preset", presetLogo: "openrouter" },
    recommendedProviders: ["pi", "opencode", "omp"],
    note: "Writes standard OPENROUTER_API_KEY to route models across major providers",
  },
  {
    preset: "opencode-go",
    label: "OpenCode Go",
    defaultName: "OpenCode Go",
    defaultBaseUrl: "https://opencode.ai/zen/go/v1",
    defaultEnvVar: "OPENCODE_API_KEY",
    defaultBaseUrlEnvVar: null,
    defaultLogo: { kind: "preset", presetLogo: "opencode" },
    recommendedProviders: ["opencode", "pi", "omp"],
    note: "Writes standard OPENCODE_API_KEY; natively recognized by OpenCode, Pi & Oh My Pi",
  },
  {
    preset: "custom",
    label: "Custom",
    defaultName: "",
    defaultBaseUrl: "",
    defaultEnvVar: "OPENAI_API_KEY",
    defaultBaseUrlEnvVar: "OPENAI_BASE_URL",
    defaultLogo: { kind: "preset", presetLogo: "gateway" },
    recommendedProviders: ["pi", "codex", "opencode", "omp"],
    note: "Writes standard Paseo env vars; OpenAI-compatible gateways use OPENAI_API_KEY + OPENAI_BASE_URL",
  },
] as const;

const PRESET_BY_ENV_VAR = new Map<string, ApiKeyPresetTemplate>(
  KEY_PRESETS.filter((p) => p.preset !== "custom").map((p) => [p.defaultEnvVar, p]),
);

const BUILTIN_AGENT_SET = new Set<string>(["pi", "codex", "opencode", "omp"]);

/**
 * Dynamically reads `agents.providers.<id>.env` straight from Paseo's real config.json.
 * Zero plugin-owned secret database.
 */
export function readProviderEnvMap(): Record<string, Record<string, string>> {
  const parsed = readJsonObjectStrict(PASEO_CONFIG_PATH);
  if (parsed.kind !== "ok") return {};
  const agents = parsed.data.agents;
  if (!agents || typeof agents !== "object" || Array.isArray(agents)) return {};
  const providers = (agents as Record<string, unknown>).providers;
  if (!providers || typeof providers !== "object" || Array.isArray(providers)) return {};

  const out: Record<string, Record<string, string>> = {};
  for (const [providerId, rawCfg] of Object.entries(providers as Record<string, unknown>)) {
    if (!rawCfg || typeof rawCfg !== "object" || Array.isArray(rawCfg)) continue;
    const rawEnv = (rawCfg as Record<string, unknown>).env;
    if (!rawEnv || typeof rawEnv !== "object" || Array.isArray(rawEnv)) continue;
    const envObj: Record<string, string> = {};
    for (const [k, v] of Object.entries(rawEnv as Record<string, unknown>)) {
      if (typeof v === "string" && v.trim()) {
        envObj[k] = v.trim();
      }
    }
    if (Object.keys(envObj).length > 0) {
      out[providerId] = envObj;
    }
  }
  return out;
}

function inferDiscoveredMeta(envVar: string): {
  name: string;
  baseUrl: string;
  logo: KeyLogoConfig;
} {
  if (/GEMINI|GOOGLE/i.test(envVar)) {
    return {
      name: "Google Gemini",
      baseUrl: "https://generativelanguage.googleapis.com/v1beta/openai",
      logo: { kind: "preset", presetLogo: "gemini" },
    };
  }
  if (/QWEN|DASHSCOPE/i.test(envVar)) {
    return {
      name: "Qwen",
      baseUrl: "https://dashscope.aliyuncs.com/compatible-mode/v1",
      logo: { kind: "preset", presetLogo: "qwen" },
    };
  }
  if (/ZHIPU|GLM/i.test(envVar)) {
    return {
      name: "Zhipu GLM",
      baseUrl: "https://open.bigmodel.cn/api/paas/v4",
      logo: { kind: "preset", presetLogo: "zhipu" },
    };
  }
  if (/MOONSHOT|KIMI/i.test(envVar)) {
    return {
      name: "Kimi",
      baseUrl: "https://api.moonshot.cn/v1",
      logo: { kind: "preset", presetLogo: "moonshot" },
    };
  }
  if (/GROQ/i.test(envVar)) {
    return {
      name: "Groq",
      baseUrl: "https://api.groq.com/openai/v1",
      logo: { kind: "preset", presetLogo: "groq" },
    };
  }
  if (/XAI|GROK/i.test(envVar)) {
    return {
      name: "xAI / Grok",
      baseUrl: "https://api.x.ai/v1",
      logo: { kind: "preset", presetLogo: "xai" },
    };
  }
  if (/MISTRAL/i.test(envVar)) {
    return {
      name: "Mistral",
      baseUrl: "https://api.mistral.ai/v1",
      logo: { kind: "preset", presetLogo: "mistral" },
    };
  }
  const cleanName = envVar
    .replace(/_(API_KEY|KEY|TOKEN|SECRET)$/i, "")
    .split("_")
    .filter(Boolean)
    .map((part) => part.charAt(0).toUpperCase() + part.slice(1).toLowerCase())
    .join(" ");
  return {
    name: cleanName || envVar,
    baseUrl: "",
    logo: { kind: "preset", presetLogo: "gateway" },
  };
}

export async function listKeys(settingsHandle: ProfilesSettingsHandle): Promise<{
  entries: ConfiguredApiKeyView[];
  presets: ApiKeyPresetTemplate[];
}> {
  const envMap = readProviderEnvMap();

  // Read optional non-secret UI display metadata (name, baseUrl, logo) from Paseo settings
  let profiles: KeyProfileMeta[] = [];
  try {
    const st = await settingsHandle.read();
    if (st.status === "ready" && Array.isArray(st.values.profiles)) {
      profiles = st.values.profiles;
    }
  } catch {
    profiles = [];
  }

  const profileByEnvVar = new Map<string, KeyProfileMeta>();
  for (const p of profiles) {
    if (!profileByEnvVar.has(p.envVar)) {
      profileByEnvVar.set(p.envVar, p);
    }
  }

  // Group all live secret env vars present in Paseo config.json
  const liveByVar = new Map<string, { firstSecret: string; providers: string[] }>();
  const liveBaseUrlByVar = new Map<string, string>();

  for (const [providerId, env] of Object.entries(envMap)) {
    for (const [envVar, val] of Object.entries(env)) {
      if (/(BASE_URL|API_BASE|ENDPOINT)/i.test(envVar)) {
        if (!liveBaseUrlByVar.has(envVar)) {
          liveBaseUrlByVar.set(envVar, val);
        }
        continue;
      }
      if (!profileByEnvVar.has(envVar) && !/(KEY|TOKEN|SECRET)/i.test(envVar)) continue;
      const existing = liveByVar.get(envVar);
      if (existing) {
        existing.providers.push(providerId);
      } else {
        liveByVar.set(envVar, { firstSecret: val, providers: [providerId] });
      }
    }
  }

  const entries: ConfiguredApiKeyView[] = [];
  const handledEnvVars = new Set<string>();

  // 1. Saved profiles that actually exist live in config.json (zero ghost state)
  for (const profile of profiles) {
    const live = liveByVar.get(profile.envVar);
    if (!live || handledEnvVars.has(profile.envVar)) continue;
    handledEnvVars.add(profile.envVar);
    const presetSpec = PRESET_BY_ENV_VAR.get(profile.envVar);
    const baseUrlEnvVar = profile.baseUrlEnvVar ?? presetSpec?.defaultBaseUrlEnvVar ?? null;
    const liveBaseUrl = baseUrlEnvVar ? (liveBaseUrlByVar.get(baseUrlEnvVar) ?? null) : null;
    entries.push({
      id: profile.id,
      name: profile.name,
      preset: profile.preset,
      baseUrl: liveBaseUrl || profile.baseUrl || presetSpec?.defaultBaseUrl || "",
      envVar: profile.envVar,
      baseUrlEnvVar,
      liveBaseUrl,
      logo: profile.logo,
      keyMask: maskSecret(live.firstSecret),
      appliedProviders: live.providers,
      recommendedProviders: presetSpec?.recommendedProviders ?? ["pi", "codex", "opencode", "omp"],
      source: "profile",
    });
  }

  // 2. Any other keys discovered dynamically from config.json (added by user or AI outside plugin)
  for (const [envVar, live] of liveByVar.entries()) {
    if (handledEnvVars.has(envVar)) continue;
    handledEnvVars.add(envVar);
    const presetSpec = PRESET_BY_ENV_VAR.get(envVar);
    if (presetSpec) {
      const liveBaseUrl = presetSpec.defaultBaseUrlEnvVar
        ? (liveBaseUrlByVar.get(presetSpec.defaultBaseUrlEnvVar) ?? null)
        : null;
      entries.push({
        id: `discovered_${envVar}`,
        name: presetSpec.defaultName,
        preset: presetSpec.preset,
        baseUrl: liveBaseUrl || presetSpec.defaultBaseUrl,
        envVar,
        baseUrlEnvVar: presetSpec.defaultBaseUrlEnvVar,
        liveBaseUrl,
        logo: presetSpec.defaultLogo,
        keyMask: maskSecret(live.firstSecret),
        appliedProviders: live.providers,
        recommendedProviders: [...presetSpec.recommendedProviders],
        source: "discovered",
      });
    } else {
      const inferred = inferDiscoveredMeta(envVar);
      entries.push({
        id: `discovered_${envVar}`,
        name: inferred.name,
        preset: "custom",
        baseUrl: inferred.baseUrl,
        envVar,
        baseUrlEnvVar: null,
        liveBaseUrl: null,
        logo: inferred.logo,
        keyMask: maskSecret(live.firstSecret),
        appliedProviders: live.providers,
        recommendedProviders: ["pi", "codex", "opencode", "omp"],
        source: "discovered",
      });
    }
  }

  return {
    entries,
    presets: KEY_PRESETS.map((p) => ({
      ...p,
      recommendedProviders: [...p.recommendedProviders],
    })),
  };
}

async function reloadAndRefreshPaseo(
  paseo: PaseoApi,
  providerIds: string[],
): Promise<{ message: string; msgCode: string; msgParams: MsgParams } | null> {
  try {
    await execCommand("paseo", ["reload", "--json"], {
      timeout: 10_000,
      env: standardChildEnv(),
    });
  } catch (err) {
    const error = err instanceof Error ? err.message : String(err);
    return {
      message: `Config saved, but Paseo reload failed (${error}); please restart the engine manually`,
      msgCode: "server.keySavedReloadFailed",
      msgParams: { error },
    };
  }
  try {
    await Promise.race([
      paseo.providers.refresh(providerIds.length > 0 ? { providers: providerIds } : undefined),
      new Promise<void>((resolve) => setTimeout(resolve, 12_000)),
    ]);
  } catch {
    // Non-fatal
  }
  return null;
}

function findExistingLiveKey(envVar: string): string | null {
  const envMap = readProviderEnvMap();
  for (const env of Object.values(envMap)) {
    if (env[envVar]) return env[envVar];
  }
  return null;
}

export async function saveKey(
  paseo: PaseoApi,
  input: {
    envVar: string;
    apiKey?: string;
    baseUrl?: string;
    baseUrlEnvVar?: string | null;
    writeBaseUrl?: boolean;
    providers: SupportedAgentId[];
  },
): Promise<{ ok: boolean; message: string; msgCode?: string; msgParams?: MsgParams }> {
  const resolvedKey = input.apiKey?.trim() || findExistingLiveKey(input.envVar) || "";
  if (resolvedKey.length < 4) {
    return {
      ok: false,
      message: `Please enter a valid API key (${input.envVar})`,
      msgCode: "server.keyInvalid",
      msgParams: { envVar: input.envVar },
    };
  }

  const parsed = readJsonObjectStrict(PASEO_CONFIG_PATH);
  if (parsed.kind === "invalid") {
    return {
      ok: false,
      message: `${parsed.message}; original file untouched`,
      msgCode: parsed.msgCode,
      msgParams: parsed.msgParams,
    };
  }

  const cfg = parsed.kind === "ok" ? structuredClone(parsed.data) : {};
  const agents =
    cfg.agents && typeof cfg.agents === "object" && !Array.isArray(cfg.agents)
      ? (cfg.agents as Record<string, unknown>)
      : {};
  const providersMap =
    agents.providers && typeof agents.providers === "object" && !Array.isArray(agents.providers)
      ? (agents.providers as Record<string, unknown>)
      : {};

  const selectedSet = new Set<string>(input.providers);
  const cleanBaseUrl = input.baseUrl?.trim().replace(/\/+$/, "") || "";
  const urlEnvVar = input.baseUrlEnvVar?.trim() || null;

  for (const targetId of input.providers) {
    const prev =
      providersMap[targetId] &&
      typeof providersMap[targetId] === "object" &&
      !Array.isArray(providersMap[targetId])
        ? (providersMap[targetId] as Record<string, unknown>)
        : {};
    const prevEnv =
      prev.env && typeof prev.env === "object" && !Array.isArray(prev.env)
        ? (prev.env as Record<string, string>)
        : {};
    prevEnv[input.envVar] = resolvedKey;
    if (urlEnvVar) {
      if (input.writeBaseUrl && cleanBaseUrl) {
        prevEnv[urlEnvVar] = cleanBaseUrl;
      } else if (input.writeBaseUrl === false && urlEnvVar in prevEnv) {
        delete prevEnv[urlEnvVar];
      }
    }
    prev.env = prevEnv;
    providersMap[targetId] = prev;
  }

  // Only prune unselected built-in providers so external/AI-managed custom providers stay untouched
  for (const [id, raw] of Object.entries(providersMap)) {
    if (selectedSet.has(id) || !BUILTIN_AGENT_SET.has(id)) continue;
    if (!raw || typeof raw !== "object" || Array.isArray(raw)) continue;
    const rec = raw as Record<string, unknown>;
    if (rec.env && typeof rec.env === "object" && !Array.isArray(rec.env)) {
      const envObj = rec.env as Record<string, unknown>;
      let mutated = false;
      if (input.envVar in envObj) {
        delete envObj[input.envVar];
        mutated = true;
      }
      if (urlEnvVar && input.writeBaseUrl && urlEnvVar in envObj) {
        delete envObj[urlEnvVar];
        mutated = true;
      }
      if (mutated && Object.keys(envObj).length === 0) {
        delete rec.env;
      }
    }
  }

  agents.providers = providersMap;
  cfg.agents = agents;

  const writeRes = writePrivateFileAtomic(
    PASEO_CONFIG_PATH,
    JSON.stringify(cfg, null, 2) + "\n",
    parsed.sha256,
  );
  if (!writeRes.ok) {
    return {
      ok: false,
      message: writeRes.message,
      msgCode: writeRes.msgCode,
      msgParams: writeRes.msgParams,
    };
  }

  const reloadWarn = await reloadAndRefreshPaseo(paseo, input.providers);
  if (reloadWarn) {
    return {
      ok: true,
      message: reloadWarn.message,
      msgCode: reloadWarn.msgCode,
      msgParams: reloadWarn.msgParams,
    };
  }
  const writtenVars =
    urlEnvVar && input.writeBaseUrl && cleanBaseUrl
      ? `${input.envVar} + ${urlEnvVar}`
      : input.envVar;
  return {
    ok: true,
    message: `Saved ${writtenVars} and reloaded Paseo (${input.providers.join(", ")})`,
    msgCode: "server.keySaved",
    msgParams: { vars: writtenVars, providers: input.providers.join(", ") },
  };
}

export async function deleteKey(
  paseo: PaseoApi,
  input: {
    envVar: string;
    baseUrlEnvVar?: string | null;
  },
): Promise<{ ok: boolean; message: string; msgCode?: string; msgParams?: MsgParams }> {
  const parsed = readJsonObjectStrict(PASEO_CONFIG_PATH);
  if (parsed.kind === "missing") {
    return {
      ok: true,
      message: `${input.envVar} not found`,
      msgCode: "server.keyNotFound",
      msgParams: { envVar: input.envVar },
    };
  }
  if (parsed.kind === "invalid") {
    return {
      ok: false,
      message: `${parsed.message}; original file untouched`,
      msgCode: parsed.msgCode,
      msgParams: parsed.msgParams,
    };
  }

  const cfg = structuredClone(parsed.data);
  const agents = cfg.agents as Record<string, unknown> | undefined;
  const providersMap = agents?.providers as Record<string, unknown> | undefined;
  const touched: string[] = [];

  if (providersMap && typeof providersMap === "object" && !Array.isArray(providersMap)) {
    for (const [id, raw] of Object.entries(providersMap)) {
      if (!raw || typeof raw !== "object" || Array.isArray(raw)) continue;
      const rec = raw as Record<string, unknown>;
      if (rec.env && typeof rec.env === "object" && !Array.isArray(rec.env)) {
        const envObj = rec.env as Record<string, unknown>;
        let changed = false;
        if (input.envVar in envObj) {
          delete envObj[input.envVar];
          changed = true;
        }
        if (input.baseUrlEnvVar && input.baseUrlEnvVar in envObj) {
          delete envObj[input.baseUrlEnvVar];
          changed = true;
        }
        if (changed) {
          if (Object.keys(envObj).length === 0) delete rec.env;
          touched.push(id);
        }
      }
    }
  }

  if (touched.length === 0) {
    return {
      ok: true,
      message: `${input.envVar} is not set in Paseo config`,
      msgCode: "server.keyNotSet",
      msgParams: { envVar: input.envVar },
    };
  }

  const writeRes = writePrivateFileAtomic(
    PASEO_CONFIG_PATH,
    JSON.stringify(cfg, null, 2) + "\n",
    parsed.sha256,
  );
  if (!writeRes.ok) {
    return {
      ok: false,
      message: writeRes.message,
      msgCode: writeRes.msgCode,
      msgParams: writeRes.msgParams,
    };
  }

  const reloadWarn = await reloadAndRefreshPaseo(paseo, touched);
  if (reloadWarn) {
    return {
      ok: true,
      message: reloadWarn.message,
      msgCode: reloadWarn.msgCode,
      msgParams: reloadWarn.msgParams,
    };
  }
  return {
    ok: true,
    message: `Removed ${input.envVar} from Paseo config`,
    msgCode: "server.keyRemoved",
    msgParams: { envVar: input.envVar },
  };
}

function buildModelsCandidateUrls(rawBaseUrl: string): string[] {
  const trimmed = rawBaseUrl.trim().replace(/\/+$/, "");
  if (!trimmed) return [];
  const normalized = /^https?:\/\//i.test(trimmed) ? trimmed : `https://${trimmed}`;
  if (/\/models$/i.test(normalized)) return [normalized];
  if (/\/(v\d+[a-z0-9_-]*|openai)$/i.test(normalized)) {
    return [`${normalized}/models`];
  }
  return [`${normalized}/models`, `${normalized}/v1/models`];
}

function extractModelsFromPayload(payload: unknown): RemoteModelItem[] {
  let rawList: unknown[] = [];
  if (Array.isArray(payload)) {
    rawList = payload;
  } else if (payload && typeof payload === "object") {
    const obj = payload as Record<string, unknown>;
    if (Array.isArray(obj.data)) rawList = obj.data;
    else if (Array.isArray(obj.models)) rawList = obj.models;
  }

  const seen = new Set<string>();
  const items: RemoteModelItem[] = [];
  for (const entry of rawList) {
    if (typeof entry === "string" && entry.trim()) {
      const id = entry.trim();
      if (!seen.has(id)) {
        seen.add(id);
        items.push({ id });
      }
    } else if (entry && typeof entry === "object") {
      const rec = entry as Record<string, unknown>;
      const rawId =
        typeof rec.id === "string"
          ? rec.id
          : typeof rec.name === "string"
            ? rec.name
            : typeof rec.model === "string"
              ? rec.model
              : "";
      const id = rawId.trim();
      if (!id || seen.has(id)) continue;
      seen.add(id);
      const ownedBy =
        typeof rec.owned_by === "string" && rec.owned_by.trim()
          ? rec.owned_by.trim()
          : typeof rec.provider === "string" && rec.provider.trim()
            ? rec.provider.trim()
            : undefined;
      items.push(ownedBy ? { id, ownedBy } : { id });
    }
  }
  items.sort((a, b) => a.id.localeCompare(b.id));
  return items;
}

export async function fetchModels(input: {
  baseUrl: string;
  apiKey?: string;
  envVar?: string;
}): Promise<{
  ok: boolean;
  statusCode: number | null;
  latencyMs: number;
  message: string;
  msgCode?: string;
  msgParams?: MsgParams;
  resolvedUrl: string | null;
  totalCount: number;
  models: RemoteModelItem[];
}> {
  const candidates = buildModelsCandidateUrls(input.baseUrl);
  if (candidates.length === 0) {
    return {
      ok: false,
      statusCode: null,
      latencyMs: 0,
      message: "Please enter a valid API URL first",
      msgCode: "server.modelsUrlInvalid",
      resolvedUrl: null,
      totalCount: 0,
      models: [],
    };
  }

  let key = input.apiKey?.trim() || "";
  if (!key && input.envVar) {
    key = findExistingLiveKey(input.envVar) || "";
  }
  if (!key) {
    return {
      ok: false,
      statusCode: null,
      latencyMs: 0,
      message: "Please enter an API key (or use a saved key) before fetching models",
      msgCode: "server.modelsKeyMissing",
      resolvedUrl: candidates[0],
      totalCount: 0,
      models: [],
    };
  }

  const started = Date.now();
  let lastStatus: number | null = null;
  let lastSnippet = "";
  let lastUrl = candidates[0];

  for (const url of candidates) {
    lastUrl = url;
    const ctrl = new AbortController();
    const timer = setTimeout(() => ctrl.abort(), 15_000);
    try {
      const res = await fetch(url, {
        method: "GET",
        headers: {
          Authorization: `Bearer ${key}`,
          Accept: "application/json",
        },
        signal: ctrl.signal,
      });
      const latencyMs = Date.now() - started;
      const bodyText = await res.text();
      lastStatus = res.status;

      if (res.ok) {
        let parsedJson: unknown = null;
        try {
          parsedJson = JSON.parse(bodyText);
        } catch {
          return {
            ok: false,
            statusCode: res.status,
            latencyMs,
            message: `Endpoint returned non-JSON response (${url})`,
            msgCode: "server.modelsNonJson",
            msgParams: { url },
            resolvedUrl: url,
            totalCount: 0,
            models: [],
          };
        }
        const allModels = extractModelsFromPayload(parsedJson);
        return {
          ok: true,
          statusCode: res.status,
          latencyMs,
          message:
            allModels.length > 0
              ? `Connected; fetched ${allModels.length} models (${latencyMs}ms)`
              : `Connected (HTTP ${res.status} · ${latencyMs}ms), but no models returned`,
          msgCode: allModels.length > 0 ? "server.modelsOk" : "server.modelsEmpty",
          msgParams:
            allModels.length > 0
              ? { count: allModels.length, ms: latencyMs }
              : { status: res.status, ms: latencyMs },
          resolvedUrl: url,
          totalCount: allModels.length,
          models: allModels.slice(0, 200),
        };
      }

      lastSnippet = redactSecrets(bodyText.slice(0, 140), [key]).replace(/\s+/g, " ").trim();
      // Only fall through to /v1/models when /models returns 404/405
      if (res.status !== 404 && res.status !== 405) {
        return {
          ok: false,
          statusCode: res.status,
          latencyMs,
          message: `Failed to fetch models (HTTP ${res.status})${lastSnippet ? `: ${lastSnippet}` : ""}`,
          msgCode: "server.modelsHttpErr",
          msgParams: { status: res.status, detail: lastSnippet ? `: ${lastSnippet}` : "" },
          resolvedUrl: url,
          totalCount: 0,
          models: [],
        };
      }
    } catch (err) {
      const latencyMs = Date.now() - started;
      const isTimeout = err instanceof Error && err.name === "AbortError";
      const errText = redactSecrets(err instanceof Error ? err.message : String(err), [key]);
      return {
        ok: false,
        statusCode: null,
        latencyMs,
        message: isTimeout
          ? "Request timed out (15s); check network or API URL"
          : `Connection error: ${errText}`,
        msgCode: isTimeout ? "server.modelsTimeout" : "server.modelsConnErr",
        msgParams: isTimeout ? undefined : { error: errText },
        resolvedUrl: url,
        totalCount: 0,
        models: [],
      };
    } finally {
      clearTimeout(timer);
    }
  }

  return {
    ok: false,
    statusCode: lastStatus,
    latencyMs: Date.now() - started,
    message: `Models endpoint not found (HTTP ${lastStatus ?? "?"})${lastSnippet ? `: ${lastSnippet}` : ""}`,
    msgCode: "server.modelsNotFound",
    msgParams: { status: String(lastStatus ?? "?"), detail: lastSnippet ? `: ${lastSnippet}` : "" },
    resolvedUrl: lastUrl,
    totalCount: 0,
    models: [],
  };
}
