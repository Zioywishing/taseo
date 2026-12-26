import { randomUUID } from "node:crypto";
import { join } from "node:path";
import { PASEO_HOME, writePrivateFileAtomic } from "./server/paths";
import type { PluginServerContext } from "@getpaseo/plugin/server";
import {
  capturePaseoForIdleProbe,
  cleanCache,
  getEnvStatus,
  getRecentLogs,
  noteAgentTurnEnd,
  noteAgentTurnStart,
  noteJobStateChanged,
  openHostUi,
  restartEngine,
  startIdleStatusPublisher,
  stopIdleStatusPublisher,
} from "./server/env";
import {
  cancelJob,
  disposeAllJobs,
  getJobById,
  listJobs,
  setJobLifecycleListener,
  startJob,
  subscribeToJob,
} from "./server/jobs";
import { deleteKey, fetchModels, listKeys, saveKey } from "./server/keys";
import { getAgentDetail, getAgentsOverview } from "./server/providers";
import {
  apiKeyProfilesSettings,
  cancelJobRpc,
  cleanCacheRpc,
  deleteKeyRpc,
  fetchModelsRpc,
  getAgentDetailRpc,
  getAgentsOverviewRpc,
  getEnvStatusRpc,
  getJobRpc,
  getRecentLogsRpc,
  listJobsRpc,
  listKeysRpc,
  openHostUiRpc,
  refreshAgentRpc,
  restartEngineRpc,
  saveKeyRpc,
  startJobRpc,
  streamJobSub,
  toggleAgentEnabledRpc,
} from "./shared/contracts";

export default function contribute(server: PluginServerContext) {
  const stopSessions = server.addHook("agent.open.before", async ({ request }) => {
    const hostId = process.env.TASEO_RUN_ID;
    if (!hostId || request.purpose !== "interactive" || request.background ||
        !request.capabilities.mcpServers || request.mcpServers.taseo) return;
    return {
      ...request,
      mcpServers: {
        ...request.mcpServers,
        taseo: {
          type: "stdio" as const, command: "/opt/node/bin/node",
          args: ["/opt/taseo-plugin/server/taseo.mjs", PASEO_HOME, hostId, request.agentId],
        },
      },
    };
  });
  setJobLifecycleListener(() => {
    noteJobStateChanged();
  });

  // Event-driven hooks to report BUSY/IDLE conservatively to Android host (0 idle polling!)
  const stopTurnBefore = server.addHook("agent.turn.before", async ({ agent }, { paseo }) => {
    // Pass skipAutoProbe=true so an async agents.list() can never race ahead of noteAgentTurnStart
    capturePaseoForIdleProbe(paseo, true);
    noteAgentTurnStart(agent.id);
  });
  const stopTurnAfter = server.addHook("agent.turn.after", async ({ agent }, { paseo }) => {
    capturePaseoForIdleProbe(paseo, true);
    noteAgentTurnEnd(agent.id);
  });
  const stopAgentClose = server.addHook("agent.close.after", async ({ agent }, { paseo }) => {
    capturePaseoForIdleProbe(paseo, true);
    noteAgentTurnEnd(agent.id);
    const hostId = process.env.TASEO_RUN_ID;
    if (hostId) {
      writePrivateFileAtomic(join(PASEO_HOME, `taseo-mcp-${randomUUID()}.req`),
        JSON.stringify({ hostId, session: agent.id, tool: "session", args: { action: "ended" }, expires: Date.now() + 15000 }));
    }
  });

  // Native Paseo host-scoped settings for non-secret API key card metadata (name, base URL, logo).
  const keyProfilesSettings = server.registerSettings(apiKeyProfilesSettings);

  // ===== Dynamic Provider Discovery (100% live from Paseo SDK, zero plugin state) =====
  server.handle(getAgentsOverviewRpc, async (_input, { paseo }) => {
    capturePaseoForIdleProbe(paseo);
    return getAgentsOverview(paseo);
  });

  server.handle(getAgentDetailRpc, async (input, { paseo }) => {
    capturePaseoForIdleProbe(paseo);
    return getAgentDetail(paseo, input.agentId, Boolean(input.includeDiagnostic));
  });

  server.handle(toggleAgentEnabledRpc, async (input, { paseo }) => {
    capturePaseoForIdleProbe(paseo);
    try {
      await paseo.config.patch({
        providers: {
          [input.agentId]: { enabled: input.enabled },
        },
      });
      await Promise.race([
        paseo.providers.refresh({ providers: [input.agentId] }),
        new Promise<void>((resolve) => setTimeout(resolve, 10_000)),
      ]);
      return {
        ok: true,
        message: input.enabled ? `Enabled ${input.agentId}` : `Disabled ${input.agentId}`,
        msgCode: input.enabled ? "server.agentEnabled" : "server.agentDisabled",
        msgParams: { id: input.agentId },
      };
    } catch (err) {
      return {
        ok: false,
        message: err instanceof Error ? err.message : String(err),
      };
    }
  });

  server.handle(refreshAgentRpc, async (input, { paseo }) => {
    capturePaseoForIdleProbe(paseo);
    try {
      await Promise.race([
        paseo.providers.refresh(input.agentId ? { providers: [input.agentId] } : undefined),
        new Promise<void>((resolve) => setTimeout(resolve, 12_000)),
      ]);
      return {
        ok: true,
        message: input.agentId ? `Refreshed ${input.agentId}` : "Refreshed all providers",
        msgCode: input.agentId ? "server.agentRefreshed" : "server.allProvidersRefreshed",
        msgParams: input.agentId ? { id: input.agentId } : undefined,
      };
    } catch (err) {
      return {
        ok: false,
        message: err instanceof Error ? err.message : String(err),
      };
    }
  });

  // ===== Dynamic Paseo Provider Env Keys + Live Remote Model Discovery =====
  server.handle(listKeysRpc, async (_input, { paseo }) => {
    capturePaseoForIdleProbe(paseo);
    return listKeys(keyProfilesSettings);
  });
  server.handle(saveKeyRpc, async (input, { paseo }) => {
    capturePaseoForIdleProbe(paseo);
    return saveKey(paseo, input);
  });
  server.handle(deleteKeyRpc, async (input, { paseo }) => {
    capturePaseoForIdleProbe(paseo);
    return deleteKey(paseo, input);
  });
  server.handle(fetchModelsRpc, async (input) => fetchModels(input));

  // ===== Detached Server-Managed Job Manager =====
  server.handle(startJobRpc, async (input, { paseo }) => {
    capturePaseoForIdleProbe(paseo, true);
    return startJob(paseo, input);
  });
  server.handle(getJobRpc, async (input) => getJobById(input.jobId));
  server.handle(listJobsRpc, async () => listJobs());
  server.handle(cancelJobRpc, async (input) => cancelJob(input.jobId));
  server.handle(streamJobSub, (input, { push, signal }) =>
    subscribeToJob(input.jobId, signal, push),
  );

  // ===== Environment Storage, Multi-Env Host UI & Maintenance =====
  server.handle(getEnvStatusRpc, async (_input, { paseo }) => {
    capturePaseoForIdleProbe(paseo);
    return getEnvStatus();
  });
  server.handle(cleanCacheRpc, async () => cleanCache());
  server.handle(getRecentLogsRpc, async (input) => getRecentLogs(input.lines ?? 120));
  server.handle(restartEngineRpc, async () => restartEngine());
  server.handle(openHostUiRpc, async (input) => openHostUi(input.target));

  // Publish this launch's first status only after all hooks and RPCs are registered.
  startIdleStatusPublisher();
  return () => {
    stopSessions();
    setJobLifecycleListener(null);
    stopAgentClose();
    stopTurnAfter();
    stopTurnBefore();
    stopIdleStatusPublisher();
    disposeAllJobs();
  };
}
