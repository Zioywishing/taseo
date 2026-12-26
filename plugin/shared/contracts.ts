import { defineRpc, defineSettings, defineSubscription } from "@getpaseo/plugin";
import { z } from "zod";
import { KeyLogoConfigSchema } from "./logos";

export const PLUGIN_VERSION = "0.4.2";

export const MsgParamsSchema = z.record(z.string(), z.union([z.string(), z.number()]));
export type MsgParams = z.infer<typeof MsgParamsSchema>;

export const SupportedAgentIdSchema = z.enum(["pi", "codex", "opencode", "omp"]);
export type SupportedAgentId = z.infer<typeof SupportedAgentIdSchema>;

export const SUPPORTED_AGENT_IDS: readonly SupportedAgentId[] = [
  "pi",
  "codex",
  "opencode",
  "omp",
] as const;

export const KeyPresetIdSchema = z.enum([
  "deepseek",
  "openai",
  "openrouter",
  "opencode-go",
  "custom",
]);
export type KeyPresetId = z.infer<typeof KeyPresetIdSchema>;

export const EnvVarNameSchema = z
  .string()
  .trim()
  .regex(/^[A-Z][A-Z0-9_]{1,63}$/, "Invalid POSIX env var name");

/**
 * Non-secret UI display metadata for user-created API key cards (name, base URL, logo).
 * Stored natively by Paseo via defineSettings/registerSettings (ZERO secret API keys stored here;
 * all actual secrets live strictly in Paseo's config.json under `agents.providers.<id>.env`).
 */
export const KeyProfileMetaSchema = z.object({
  id: z.string().min(1).max(64),
  name: z.string().trim().min(1).max(48),
  preset: KeyPresetIdSchema,
  baseUrl: z.string().trim().max(300),
  envVar: EnvVarNameSchema,
  baseUrlEnvVar: EnvVarNameSchema.nullable().optional(),
  logo: KeyLogoConfigSchema,
});
export type KeyProfileMeta = z.infer<typeof KeyProfileMetaSchema>;

export const apiKeyProfilesSettings = defineSettings({
  id: "api-key-profiles",
  scope: "host",
  version: 1,
  schema: z
    .object({
      profiles: z.array(KeyProfileMetaSchema).default([]),
    })
    .default({ profiles: [] }),
});

export const PaseoProviderStatusSchema = z.enum([
  "ready",
  "loading",
  "error",
  "unavailable",
  "unregistered",
]);
export type PaseoProviderStatus = z.infer<typeof PaseoProviderStatusSchema>;

export const JobKindSchema = z.enum([
  "install",
  "reinstall",
  "uninstall",
  "upgrade_paseo",
]);
export type JobKind = z.infer<typeof JobKindSchema>;

export const JobStatusSchema = z.enum([
  "queued",
  "running",
  "verifying",
  "succeeded",
  "failed",
  "cancelled",
]);
export type JobStatus = z.infer<typeof JobStatusSchema>;

export const JobStepSchema = z.object({
  id: z.string(),
  label: z.string(),
  status: z.enum(["pending", "active", "done", "error"]),
});
export type JobStep = z.infer<typeof JobStepSchema>;

export const JobSummarySchema = z.object({
  id: z.string(),
  kind: JobKindSchema,
  targetId: z.string(),
  targetLabel: z.string(),
  status: JobStatusSchema,
  phase: z.string(),
  progressPercent: z.number().min(0).max(100),
  steps: z.array(JobStepSchema),
  estimatedHint: z.string().nullable(),
  activityDetail: z.string().nullable(),
  detailCode: z.string().nullable().optional(),
  detailParams: MsgParamsSchema.nullable().optional(),
  lastActivityAt: z.string(),
  startedAt: z.string(),
  finishedAt: z.string().nullable(),
  message: z.string().nullable(),
  error: z.string().nullable(),
  resultCode: z.string().nullable().optional(),
  resultParams: MsgParamsSchema.nullable().optional(),
  logCount: z.number(),
  recentLogs: z.array(z.string()),
});
export type JobSummary = z.infer<typeof JobSummarySchema>;

export const AgentModelInfoSchema = z.object({
  id: z.string(),
  label: z.string(),
  description: z.string().optional(),
  isDefault: z.boolean().optional(),
});
export type AgentModelInfo = z.infer<typeof AgentModelInfoSchema>;

/**
 * Live state for one of the 4 built-in agents — assembled dynamically from Paseo SDK + PATH binary.
 * The plugin stores ZERO persistent agent state.
 */
export const SupportedAgentOverviewSchema = z.object({
  id: SupportedAgentIdSchema,
  name: z.string(),
  shortDescription: z.string(),
  installMethodSummary: z.string(),
  minDiskMb: z.number(),
  nativeUpdateHint: z.string(),
  binaryFound: z.boolean(),
  binaryPath: z.string().nullable(),
  installedVersion: z.string().nullable(),
  paseoRecognized: z.boolean(),
  paseoEnabled: z.boolean(),
  paseoStatus: PaseoProviderStatusSchema,
  paseoError: z.string().nullable(),
  canNativeUpdate: z.boolean(),
  modelCount: z.number(),
  configuredEnvKeys: z.array(z.string()),
  activeJob: JobSummarySchema.nullable(),
});
export type SupportedAgentOverview = z.infer<typeof SupportedAgentOverviewSchema>;

/**
 * Any other provider dynamically discovered by Paseo (e.g. Claude, Gemini, Hermes, custom ACP
 * installed by the user or an AI agent). Pure read-only live view.
 */
export const DiscoveredOtherProviderSchema = z.object({
  id: z.string(),
  label: z.string(),
  description: z.string().nullable(),
  source: z.enum(["builtin", "custom"]).nullable(),
  enabled: z.boolean(),
  status: PaseoProviderStatusSchema,
  error: z.string().nullable(),
  installedVersion: z.string().nullable(),
  modelCount: z.number(),
  canNativeUpdate: z.boolean(),
});
export type DiscoveredOtherProvider = z.infer<typeof DiscoveredOtherProviderSchema>;

export const AgentDetailSchema = z.object({
  id: z.string(),
  isSupported: z.boolean(),
  supported: SupportedAgentOverviewSchema.nullable(),
  other: DiscoveredOtherProviderSchema.nullable(),
  models: z.array(AgentModelInfoSchema),
  modelsError: z.string().nullable(),
  diagnosticText: z.string().nullable(),
  envVars: z.array(
    z.object({
      envVar: z.string(),
      keyMask: z.string(),
    }),
  ),
  diskAvailableMb: z.number(),
  recentJob: JobSummarySchema.nullable(),
});
export type AgentDetail = z.infer<typeof AgentDetailSchema>;

export const ApiKeyPresetTemplateSchema = z.object({
  preset: KeyPresetIdSchema,
  label: z.string(),
  defaultName: z.string(),
  defaultBaseUrl: z.string(),
  defaultEnvVar: z.string(),
  defaultBaseUrlEnvVar: z.string().nullable(),
  defaultLogo: KeyLogoConfigSchema,
  recommendedProviders: z.array(SupportedAgentIdSchema),
  note: z.string(),
});
export type ApiKeyPresetTemplate = z.infer<typeof ApiKeyPresetTemplateSchema>;

/**
 * Live configured API key card dynamically assembled from Paseo's config.json
 * (`agents.providers.<id>.env`) merged with optional non-secret UI display metadata.
 */
export const ConfiguredApiKeyViewSchema = z.object({
  id: z.string(),
  name: z.string(),
  preset: KeyPresetIdSchema,
  baseUrl: z.string(),
  envVar: z.string(),
  baseUrlEnvVar: z.string().nullable(),
  liveBaseUrl: z.string().nullable(),
  logo: KeyLogoConfigSchema,
  keyMask: z.string(),
  appliedProviders: z.array(z.string()),
  recommendedProviders: z.array(SupportedAgentIdSchema),
  source: z.enum(["profile", "discovered"]),
});
export type ConfiguredApiKeyView = z.infer<typeof ConfiguredApiKeyViewSchema>;

export const RemoteModelItemSchema = z.object({
  id: z.string(),
  ownedBy: z.string().optional(),
});
export type RemoteModelItem = z.infer<typeof RemoteModelItemSchema>;

export const HostStorageModeSchema = z.enum(["off", "scoped", "full"]);
export type HostStorageMode = z.infer<typeof HostStorageModeSchema>;

export const EnvStatusSchema = z.object({
  pluginVersion: z.string(),
  envId: z.string(),
  envName: z.string(),
  distroId: z.string(),
  hostStorageMode: HostStorageModeSchema,
  rescueTargetEnvId: z.string().nullable(),
  debianVersion: z.string(),
  nodeVersion: z.string(),
  npmVersion: z.string(),
  paseoVersion: z.string(),
  processCount: z.number(),
  rootfsSizeMb: z.number(),
  diskAvailableMb: z.number(),
  workspaceDir: z.string(),
  activeJob: JobSummarySchema.nullable(),
});
export type EnvStatus = z.infer<typeof EnvStatusSchema>;

// ===== Agents / Dynamic Discovery RPCs =====

export const getAgentsOverviewRpc = defineRpc({
  name: "taseo.agents.overview",
  input: z.object({}),
  output: z.object({
    pluginVersion: z.string(),
    diskAvailableMb: z.number(),
    paseoConnected: z.boolean(),
    paseoError: z.string().nullable(),
    supported: z.array(SupportedAgentOverviewSchema),
    others: z.array(DiscoveredOtherProviderSchema),
    activeJob: JobSummarySchema.nullable(),
  }),
});

export const getAgentDetailRpc = defineRpc({
  name: "taseo.agents.detail",
  input: z.object({
    agentId: z.string().min(1),
    includeDiagnostic: z.boolean().optional(),
  }),
  output: AgentDetailSchema,
});

export const toggleAgentEnabledRpc = defineRpc({
  name: "taseo.agents.toggle_enabled",
  input: z.object({
    agentId: z.string().min(1),
    enabled: z.boolean(),
  }),
  output: z.object({
    ok: z.boolean(),
    message: z.string(),
    msgCode: z.string().optional(),
    msgParams: MsgParamsSchema.optional(),
  }),
});

export const refreshAgentRpc = defineRpc({
  name: "taseo.agents.refresh",
  input: z.object({
    agentId: z.string().min(1).optional(),
  }),
  output: z.object({
    ok: z.boolean(),
    message: z.string(),
    msgCode: z.string().optional(),
    msgParams: MsgParamsSchema.optional(),
  }),
});

// ===== Stateless Paseo Provider Env Keys + Dynamic Models RPCs =====

export const listKeysRpc = defineRpc({
  name: "taseo.keys.list",
  input: z.object({}),
  output: z.object({
    entries: z.array(ConfiguredApiKeyViewSchema),
    presets: z.array(ApiKeyPresetTemplateSchema),
  }),
});

export const saveKeyRpc = defineRpc({
  name: "taseo.keys.save",
  input: z.object({
    envVar: EnvVarNameSchema,
    apiKey: z.string().trim().optional(),
    baseUrl: z.string().trim().max(300).optional(),
    baseUrlEnvVar: EnvVarNameSchema.nullable().optional(),
    writeBaseUrl: z.boolean().optional(),
    providers: z.array(SupportedAgentIdSchema).min(1),
  }),
  output: z.object({
    ok: z.boolean(),
    message: z.string(),
    msgCode: z.string().optional(),
    msgParams: MsgParamsSchema.optional(),
  }),
});

export const deleteKeyRpc = defineRpc({
  name: "taseo.keys.delete",
  input: z.object({
    envVar: EnvVarNameSchema,
    baseUrlEnvVar: EnvVarNameSchema.nullable().optional(),
  }),
  output: z.object({
    ok: z.boolean(),
    message: z.string(),
    msgCode: z.string().optional(),
    msgParams: MsgParamsSchema.optional(),
  }),
});

export const fetchModelsRpc = defineRpc({
  name: "taseo.keys.models",
  input: z.object({
    baseUrl: z.string().trim().min(4).max(300),
    apiKey: z.string().trim().optional(),
    envVar: EnvVarNameSchema.optional(),
  }),
  output: z.object({
    ok: z.boolean(),
    statusCode: z.number().nullable(),
    latencyMs: z.number(),
    message: z.string(),
    msgCode: z.string().optional(),
    msgParams: MsgParamsSchema.optional(),
    resolvedUrl: z.string().nullable(),
    totalCount: z.number(),
    models: z.array(RemoteModelItemSchema),
  }),
});

// ===== Detached Server-Managed Job Manager RPCs & Subscription =====

export const startJobRpc = defineRpc({
  name: "taseo.jobs.start",
  input: z.object({
    kind: JobKindSchema,
    targetId: z.string().min(1),
  }),
  output: z.object({
    ok: z.boolean(),
    jobId: z.string().nullable(),
    message: z.string(),
    msgCode: z.string().optional(),
    msgParams: MsgParamsSchema.optional(),
    existingJobId: z.string().nullable().optional(),
  }),
});

export const getJobRpc = defineRpc({
  name: "taseo.jobs.get",
  input: z.object({
    jobId: z.string().min(1),
  }),
  output: z.object({
    found: z.boolean(),
    job: JobSummarySchema.nullable(),
    logs: z.array(z.string()),
  }),
});

export const listJobsRpc = defineRpc({
  name: "taseo.jobs.list",
  input: z.object({}),
  output: z.object({
    activeJob: JobSummarySchema.nullable(),
    recentJobs: z.array(JobSummarySchema),
  }),
});

export const cancelJobRpc = defineRpc({
  name: "taseo.jobs.cancel",
  input: z.object({
    jobId: z.string().min(1),
  }),
  output: z.object({
    ok: z.boolean(),
    message: z.string(),
    msgCode: z.string().optional(),
    msgParams: MsgParamsSchema.optional(),
  }),
});

export const streamJobSub = defineSubscription({
  name: "taseo.jobs.stream",
  input: z.object({
    jobId: z.string().min(1),
  }),
  event: z.object({
    type: z.enum(["snapshot", "log", "status", "done"]),
    job: JobSummarySchema.optional(),
    line: z.string().optional(),
    logs: z.array(z.string()).optional(),
  }),
});

// ===== Environment Storage & Basic Maintenance RPCs =====

export const getEnvStatusRpc = defineRpc({
  name: "taseo.env.status",
  input: z.object({}),
  output: EnvStatusSchema,
});

export const cleanCacheRpc = defineRpc({
  name: "taseo.env.clean_cache",
  input: z.object({}),
  output: z.object({
    ok: z.boolean(),
    message: z.string(),
    msgCode: z.string().optional(),
    msgParams: MsgParamsSchema.optional(),
  }),
});

export const getRecentLogsRpc = defineRpc({
  name: "taseo.env.logs",
  input: z.object({
    lines: z.number().int().min(10).max(500).optional(),
  }),
  output: z.object({
    logs: z.string(),
  }),
});

export const restartEngineRpc = defineRpc({
  name: "taseo.env.restart",
  input: z.object({}),
  output: z.object({
    ok: z.boolean(),
    message: z.string(),
    msgCode: z.string().optional(),
    msgParams: MsgParamsSchema.optional(),
  }),
});

export const openHostUiRpc = defineRpc({
  name: "taseo.env.host_ui",
  input: z.object({
    target: z.enum(["env_manager", "storage_settings"]),
  }),
  output: z.object({
    ok: z.boolean(),
    message: z.string(),
    msgCode: z.string().optional(),
    msgParams: MsgParamsSchema.optional(),
  }),
});
