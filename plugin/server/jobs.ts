import { existsSync, rmSync } from "node:fs";
import path from "node:path";
import { execCommand, type PluginHandlerContext, spawnProcess, terminateProcess } from "@getpaseo/plugin/server";
import type {
  JobKind,
  JobStatus,
  JobStep,
  JobSummary,
  MsgParams,
  SupportedAgentId,
} from "../shared/contracts";
import { invalidateVersionCache } from "./env";
import { HOME_DIR, NPM_REGISTRY, redactSecrets, standardChildEnv } from "./paths";
import {
  findBinaryInPath,
  getAvailableDiskMb,
  isSupportedAgentId,
  probeBinaryVersion,
  SUPPORTED_AGENT_CATALOG,
} from "./providers";

type PaseoApi = PluginHandlerContext["paseo"];

const MAX_LOG_LINES = 300;
const MAX_RECENT_JOBS = 10;
const RECENT_LOGS_COUNT = 12;

interface JobObserver {
  (event: {
    type: "log" | "status" | "done";
    job: JobSummary;
    line?: string;
  }): void;
}

interface InternalJob {
  id: string;
  kind: JobKind;
  targetId: string;
  targetLabel: string;
  status: JobStatus;
  phase: string;
  progressPercent: number;
  steps: JobStep[];
  estimatedHint: string | null;
  activityDetail: string | null;
  detailCode: string | null;
  detailParams: MsgParams | null;
  lastActivityAt: string;
  startedAt: string;
  startedMs: number;
  lastLogMs: number;
  lastHeartbeatLogMs: number;
  initialDiskMb: number;
  finishedAt: string | null;
  message: string | null;
  error: string | null;
  resultCode: string | null;
  resultParams: MsgParams | null;
  logs: string[];
  child: ReturnType<typeof spawnProcess> | null;
  heartbeatTimer: ReturnType<typeof setInterval> | null;
  cancelled: boolean;
  observers: Set<JobObserver>;
}

const jobs = new Map<string, InternalJob>();
const jobOrder: string[] = [];
let activeJobId: string | null = null;
let jobStarting = false;
let jobSeq = 0;
let lifecycleListener: (() => void) | null = null;

export function setJobLifecycleListener(cb: (() => void) | null): void {
  lifecycleListener = cb;
}

function notifyLifecycleChanged(): void {
  try {
    lifecycleListener?.();
  } catch {
    // ignore listener errors
  }
}

function buildInitialSteps(kind: JobKind): JobStep[] {
  if (kind === "uninstall") {
    return [
      { id: "stop", label: "Stop processes & uninstall", status: "active" },
      { id: "sync", label: "Sync Paseo state", status: "pending" },
    ];
  }
  if (kind === "upgrade_paseo") {
    return [
      { id: "preflight", label: "Check storage & network", status: "active" },
      { id: "download", label: "Download & upgrade @getpaseo/cli", status: "pending" },
      { id: "verify", label: "Verify new version", status: "pending" },
    ];
  }
  return [
    { id: "preflight", label: "Check storage & environment", status: "active" },
    { id: "download", label: "Install via official flow", status: "pending" },
    { id: "verify", label: "Verify executable", status: "pending" },
    { id: "sync", label: "Sync with Paseo engine", status: "pending" },
  ];
}

function estimatedHintForJob(kind: JobKind, targetId: string): string | null {
  if (kind === "uninstall") return "Usually takes 5-15s";
  if (kind === "upgrade_paseo") return "Usually takes 1-3 min";
  switch (targetId) {
    case "pi":
      return "~240 MB, usually takes 30-90s";
    case "codex":
      return "~420 MB, usually takes 1-2 min";
    case "opencode":
      return "~250 MB, usually takes 30-90s";
    case "omp":
      return "~350 MB, usually takes 1-2 min";
    default:
      return "Usually takes 1-2 min";
  }
}

function toSummary(job: InternalJob): JobSummary {
  return {
    id: job.id,
    kind: job.kind,
    targetId: job.targetId,
    targetLabel: job.targetLabel,
    status: job.status,
    phase: job.phase,
    progressPercent: Math.max(0, Math.min(100, Math.round(job.progressPercent))),
    steps: job.steps.map((s) => ({ ...s })),
    estimatedHint: job.estimatedHint,
    activityDetail: job.activityDetail,
    detailCode: job.detailCode,
    detailParams: job.detailParams ? { ...job.detailParams } : null,
    lastActivityAt: job.lastActivityAt,
    startedAt: job.startedAt,
    finishedAt: job.finishedAt,
    message: job.message,
    error: job.error,
    resultCode: job.resultCode,
    resultParams: job.resultParams ? { ...job.resultParams } : null,
    logCount: job.logs.length,
    recentLogs: job.logs.slice(-RECENT_LOGS_COUNT),
  };
}

function isRunningStatus(status: JobStatus): boolean {
  return status === "queued" || status === "running" || status === "verifying";
}

function emit(job: InternalJob, type: "log" | "status" | "done", line?: string): void {
  const summary = toSummary(job);
  for (const observer of job.observers) {
    try {
      observer({ type, job: summary, line });
    } catch {
      // observer error must never crash server job
    }
  }
}

function formatElapsedShort(startedMs: number): string {
  const secs = Math.max(0, Math.floor((Date.now() - startedMs) / 1000));
  const m = Math.floor(secs / 60);
  const s = secs % 60;
  return `${String(m).padStart(2, "0")}:${String(s).padStart(2, "0")}`;
}

function setDetail(
  job: InternalJob,
  fallbackText: string | null,
  code: string | null = null,
  params: MsgParams | null = null,
): void {
  job.activityDetail = fallbackText;
  job.detailCode = code;
  job.detailParams = params;
}

function activateStep(
  job: InternalJob,
  stepId: string,
  status: JobStatus,
  phase: string,
  progressPercent: number,
  activityDetail?: string,
  detailCode?: string | null,
  detailParams?: MsgParams | null,
): void {
  let reached = false;
  for (const s of job.steps) {
    if (s.id === stepId) {
      s.status = "active";
      reached = true;
    } else if (!reached) {
      s.status = "done";
    } else {
      s.status = "pending";
    }
  }
  job.status = status;
  job.phase = phase;
  if (progressPercent > job.progressPercent) {
    job.progressPercent = progressPercent;
  }
  if (activityDetail !== undefined) {
    setDetail(job, activityDetail, detailCode ?? null, detailParams ?? null);
  }
  job.lastActivityAt = new Date().toISOString();
  emit(job, "status");
}

function inferDownloadProgress(job: InternalJob, cleanLine: string): void {
  const pctMatch = cleanLine.match(/\b(\d{1,3})(?:\.\d+)?%/);
  if (pctMatch) {
    const rawPct = Number.parseInt(pctMatch[1], 10);
    if (Number.isFinite(rawPct) && rawPct >= 0 && rawPct <= 100) {
      const mapped = 18 + Math.round((rawPct / 100) * 60);
      if (mapped > job.progressPercent && job.progressPercent < 80) {
        job.progressPercent = mapped;
      }
    }
  } else if (job.status === "running" && job.progressPercent < 74) {
    if (/npm http fetch|GET 200|Downloading|Extracting|Unpacking|Installed/i.test(cleanLine)) {
      job.progressPercent = Math.min(74, job.progressPercent + 1.5);
    }
  }

  if (/npm http fetch GET 200/i.test(cleanLine)) {
    const pkgMatch = cleanLine.match(/\/([^/\s]+?)(?:\.tgz|\s|$)/);
    let pkgLabel = pkgMatch?.[1] ?? "";
    try {
      pkgLabel = decodeURIComponent(pkgLabel);
    } catch {
      // keep raw
    }
    if (pkgLabel) {
      const clippedPkg = pkgLabel.slice(0, 40);
      setDetail(job, `Fetching dependency: ${clippedPkg}`, "server.detailPullingPkg", { pkg: clippedPkg });
    } else {
      setDetail(job, "Fetching npm packages...", "server.detailPullingNpm");
    }
  } else if (/added \d+ packages/i.test(cleanLine)) {
    setDetail(job, cleanLine.slice(0, 80));
    job.progressPercent = Math.max(job.progressPercent, 76);
  } else if (/Downloading|Fetching/i.test(cleanLine)) {
    setDetail(job, cleanLine.slice(0, 80));
  } else if (/Extracting|Unpacking|Installing/i.test(cleanLine)) {
    setDetail(job, cleanLine.slice(0, 80));
    job.progressPercent = Math.max(job.progressPercent, 62);
  } else if (/Verifying|Checksum|signature/i.test(cleanLine)) {
    setDetail(job, "Verifying package signature & integrity...", "server.detailVerifyingSig");
    job.progressPercent = Math.max(job.progressPercent, 72);
  }
}

function appendJobLog(job: InternalJob, rawLine: string): void {
  const clean = redactSecrets(rawLine.replace(/\x1b\[[0-9;]*[a-zA-Z]/g, "").trim());
  if (!clean) return;
  const clipped = clean.slice(0, 320);
  const now = Date.now();
  job.lastLogMs = now;
  job.lastActivityAt = new Date(now).toISOString();
  inferDownloadProgress(job, clipped);
  job.logs.push(clipped);
  if (job.logs.length > MAX_LOG_LINES) {
    job.logs.splice(0, job.logs.length - MAX_LOG_LINES);
  }
  emit(job, "log", clipped);
}

function startHeartbeat(job: InternalJob): void {
  stopHeartbeat(job);
  job.heartbeatTimer = setInterval(() => {
    if (!isRunningStatus(job.status) || job.cancelled) {
      stopHeartbeat(job);
      return;
    }
    const now = Date.now();
    if (now - job.lastLogMs < 4000) return;

    void (async () => {
      try {
        const curAvail = await getAvailableDiskMb();
        const writtenMb =
          job.initialDiskMb > 0 && curAvail > 0 ? Math.max(0, job.initialDiskMb - curAvail) : 0;
        if (!isRunningStatus(job.status) || job.cancelled) return;

        const elapsed = formatElapsedShort(job.startedMs);
        const deltaText = writtenMb >= 2 ? ` (~${writtenMb} MB written)` : "";
        if (writtenMb >= 2) {
          setDetail(job, `Running in background: ${job.phase}${deltaText}`, "server.detailRunningBg", {
            mb: writtenMb,
          });
        } else {
          setDetail(job, `Running in background: ${job.phase}`, "server.detailRunningBgPlain");
        }
        job.lastActivityAt = new Date().toISOString();

        if (job.status === "running" && job.progressPercent < 72 && writtenMb > 0) {
          job.progressPercent = Math.min(72, Math.max(job.progressPercent, 20 + Math.floor(writtenMb / 6)));
        }

        if (now - job.lastHeartbeatLogMs >= 12_000 && now - job.lastLogMs >= 10_000) {
          job.lastHeartbeatLogMs = now;
          const hbLine = `[${elapsed}] Still running: ${job.phase}${deltaText}...`;
          job.logs.push(hbLine);
          if (job.logs.length > MAX_LOG_LINES) {
            job.logs.splice(0, job.logs.length - MAX_LOG_LINES);
          }
          emit(job, "log", hbLine);
        } else {
          emit(job, "status");
        }
      } catch {
        // ignore heartbeat errors
      }
    })();
  }, 4000);
}

function stopHeartbeat(job: InternalJob): void {
  if (job.heartbeatTimer) {
    clearInterval(job.heartbeatTimer);
    job.heartbeatTimer = null;
  }
}

function finishJob(
  job: InternalJob,
  status: "succeeded" | "failed" | "cancelled",
  message: string | null,
  error: string | null,
  resultCode: string | null = null,
  resultParams: MsgParams | null = null,
): void {
  if (!isRunningStatus(job.status)) return;
  stopHeartbeat(job);
  job.status = status;
  job.phase =
    status === "succeeded" ? "Completed" : status === "cancelled" ? "Cancelled" : "Failed";
  if (status === "succeeded") {
    job.progressPercent = 100;
    for (const s of job.steps) s.status = "done";
    setDetail(job, message ?? "All steps completed", resultCode ?? "server.detailAllDone", resultParams);
  } else if (status === "failed") {
    for (const s of job.steps) {
      if (s.status === "active") s.status = "error";
    }
    setDetail(job, error ?? "Encountered an error", resultCode ?? "server.detailFailed", resultParams);
  } else {
    setDetail(job, "Job cancelled", resultCode ?? "server.detailAborted", resultParams);
  }
  job.finishedAt = new Date().toISOString();
  job.lastActivityAt = job.finishedAt;
  job.message = message;
  job.error = error;
  job.resultCode = resultCode;
  job.resultParams = resultParams;
  job.child = null;
  if (activeJobId === job.id) activeJobId = null;
  emit(job, "done");
  pruneOldJobs();
  notifyLifecycleChanged();
}

function pruneOldJobs(): void {
  while (jobOrder.length > MAX_RECENT_JOBS) {
    const oldest = jobOrder[0];
    if (!oldest || oldest === activeJobId) break;
    jobOrder.shift();
    jobs.delete(oldest);
  }
}

export function getActiveJob(): JobSummary | null {
  if (!activeJobId) return null;
  const job = jobs.get(activeJobId);
  if (!job || !isRunningStatus(job.status)) {
    activeJobId = null;
    return null;
  }
  return toSummary(job);
}

export function getLatestJobForTarget(targetId: string): JobSummary | null {
  for (let i = jobOrder.length - 1; i >= 0; i -= 1) {
    const job = jobs.get(jobOrder[i]);
    if (job && job.targetId === targetId) return toSummary(job);
  }
  return null;
}

export function listJobs(): { activeJob: JobSummary | null; recentJobs: JobSummary[] } {
  const recent: JobSummary[] = [];
  for (let i = jobOrder.length - 1; i >= 0; i -= 1) {
    const job = jobs.get(jobOrder[i]);
    if (job) recent.push(toSummary(job));
  }
  return {
    activeJob: getActiveJob(),
    recentJobs: recent,
  };
}

export function getJobById(jobId: string): { found: boolean; job: JobSummary | null; logs: string[] } {
  const job = jobs.get(jobId);
  if (!job) return { found: false, job: null, logs: [] };
  return {
    found: true,
    job: toSummary(job),
    logs: [...job.logs],
  };
}

export function subscribeToJob(
  jobId: string,
  signal: AbortSignal,
  push: (ev: {
    type: "snapshot" | "log" | "status" | "done";
    job?: JobSummary;
    line?: string;
    logs?: string[];
  }) => Promise<void> | void,
): () => void {
  const job = jobs.get(jobId);
  if (!job) {
    void push({ type: "done" });
    return () => {};
  }

  void push({
    type: "snapshot",
    job: toSummary(job),
    logs: [...job.logs],
  });

  if (!isRunningStatus(job.status)) {
    void push({ type: "done", job: toSummary(job) });
    return () => {};
  }

  const observer: JobObserver = (ev) => {
    if (signal.aborted) return;
    if (ev.type === "log") void push({ type: "log", job: ev.job, line: ev.line });
    else if (ev.type === "status") void push({ type: "status", job: ev.job });
    else void push({ type: "done", job: ev.job });
  };

  job.observers.add(observer);
  const cleanup = () => {
    job.observers.delete(observer);
  };
  signal.addEventListener("abort", cleanup, { once: true });
  return cleanup;
}

export function cancelJob(jobId: string): {
  ok: boolean;
  message: string;
  msgCode?: string;
  msgParams?: MsgParams;
} {
  const job = jobs.get(jobId);
  if (!job) {
    return { ok: false, message: "Job not found or expired", msgCode: "server.jobNotFound" };
  }
  if (!isRunningStatus(job.status)) {
    return { ok: false, message: "Job has already finished", msgCode: "server.jobAlreadyEnded" };
  }
  job.cancelled = true;
  appendJobLog(job, "Cancellation requested; terminating child process...");
  const child = job.child;
  if (child) {
    try {
      terminateProcess(child);
    } catch {
      // ignore
    }
  }
  finishJob(job, "cancelled", null, "Cancelled by user", "server.jobCancelledByUser");
  return {
    ok: true,
    message: `Cancelled job (${job.targetLabel})`,
    msgCode: "server.jobCancelOk",
    msgParams: { target: job.targetLabel },
  };
}

function runSpawnedStep(
  job: InternalJob,
  cmd: string,
  args: string[],
  extraEnv?: Record<string, string>,
): Promise<number> {
  return new Promise((resolve) => {
    if (job.cancelled) {
      resolve(130);
      return;
    }
    const child = spawnProcess(cmd, args, {
      stdio: "pipe",
      env: standardChildEnv(extraEnv),
    });
    job.child = child;

    let lastCarriageProgressMs = 0;
    const handleChunk = (chunk: Buffer | string) => {
      const text = chunk.toString();
      for (const raw of text.split(/\r\n|\n|\r/)) {
        const trimmed = raw.trim();
        if (!trimmed) continue;
        const looksLikeProgressRedraw = /^#+\s*\d|^[\s\d.kMG%:-]{25,}$/.test(trimmed);
        if (looksLikeProgressRedraw) {
          const now = Date.now();
          if (now - lastCarriageProgressMs < 1500) {
            inferDownloadProgress(job, trimmed);
            continue;
          }
          lastCarriageProgressMs = now;
        }
        appendJobLog(job, trimmed);
      }
    };

    child.stdout?.on("data", handleChunk);
    child.stderr?.on("data", handleChunk);

    child.on("error", (err) => {
      appendJobLog(job, `Failed to start process: ${err.message}`);
      job.child = null;
      resolve(-1);
    });

    child.on("close", (code) => {
      job.child = null;
      resolve(code ?? -1);
    });
  });
}

async function cleanNpmCacheQuiet(): Promise<void> {
  try {
    await execCommand("npm", ["cache", "clean", "--force"], {
      timeout: 30_000,
      env: standardChildEnv(),
    });
  } catch {
    // ignore
  }
}

async function refreshPaseoProviderQuiet(paseo: PaseoApi, providerId: string): Promise<void> {
  try {
    await Promise.race([
      paseo.providers.refresh({ providers: [providerId] }),
      new Promise<void>((resolve) => setTimeout(resolve, 12_000)),
    ]);
  } catch {
    // ignore
  }
}

export async function startJob(
  paseo: PaseoApi,
  input: { kind: JobKind; targetId: string },
): Promise<{
  ok: boolean;
  jobId: string | null;
  message: string;
  msgCode?: string;
  msgParams?: MsgParams;
  existingJobId?: string | null;
}> {
  if (jobStarting) {
    return {
      ok: false,
      jobId: null,
      message: "Another job is starting; please wait a moment",
      msgCode: "server.jobAlreadyRunning",
      msgParams: { target: input.targetId },
    };
  }
  if (activeJobId) {
    const running = jobs.get(activeJobId);
    if (running && isRunningStatus(running.status)) {
      return {
        ok: false,
        jobId: null,
        existingJobId: running.id,
        message: `Another job is already running: ${running.targetLabel}`,
        msgCode: "server.jobAlreadyRunning",
        msgParams: { target: running.targetLabel },
      };
    }
    activeJobId = null;
  }

  // Reserve execution slot BEFORE any await so concurrent startJob RPCs cannot race
  jobStarting = true;
  try {
    const label = isSupportedAgentId(input.targetId)
      ? SUPPORTED_AGENT_CATALOG[input.targetId].name
      : input.targetId === "paseo"
        ? "Paseo Engine"
        : input.targetId;

    const availMb = await getAvailableDiskMb();
    if (input.kind === "install" || input.kind === "reinstall") {
      const minDiskMb = isSupportedAgentId(input.targetId)
        ? SUPPORTED_AGENT_CATALOG[input.targetId].minDiskMb
        : 300;
      if (availMb > 0 && availMb < minDiskMb) {
        return {
          ok: false,
          jobId: null,
          message: `Insufficient free storage (${availMb} MB available, ${minDiskMb} MB recommended). Clean cache in Environment first.`,
          msgCode: "server.jobLowDisk",
          msgParams: { avail: availMb, min: minDiskMb },
        };
      }
    }

    const now = Date.now();
    const iso = new Date(now).toISOString();
    const id = `job_${now}_${++jobSeq}`;
    const job: InternalJob = {
      id,
      kind: input.kind,
      targetId: input.targetId,
      targetLabel: label,
      status: "queued",
      phase: input.kind === "uninstall" ? "Stop processes & uninstall" : "Check storage & environment",
      progressPercent: 8,
      steps: buildInitialSteps(input.kind),
      estimatedHint: estimatedHintForJob(input.kind, input.targetId),
      activityDetail: availMb > 0 ? `Disk check passed (${availMb} MB free)` : "Preparing environment...",
      detailCode: availMb > 0 ? "server.detailDiskOk" : "server.detailPreparing",
      detailParams: availMb > 0 ? { mb: availMb } : null,
      lastActivityAt: iso,
      startedAt: iso,
      startedMs: now,
      lastLogMs: now,
      lastHeartbeatLogMs: now,
      initialDiskMb: availMb,
      finishedAt: null,
      message: null,
      error: null,
      resultCode: null,
      resultParams: null,
      logs: [],
      child: null,
      heartbeatTimer: null,
      cancelled: false,
      observers: new Set(),
    };

    jobs.set(id, job);
    jobOrder.push(id);
    activeJobId = id;
    startHeartbeat(job);
    notifyLifecycleChanged();

    void executeJob(job, paseo);

    return {
      ok: true,
      jobId: id,
      message: `Started background job: ${label}`,
      msgCode: "server.jobStarted",
      msgParams: { target: label },
    };
  } finally {
    jobStarting = false;
  }
}

async function executeJob(job: InternalJob, paseo: PaseoApi): Promise<void> {
  try {
    if (job.kind === "upgrade_paseo") {
      await runUpgradePaseoJob(job);
      return;
    }
    if (!isSupportedAgentId(job.targetId)) {
      finishJob(
        job,
        "failed",
        null,
        `Unsupported agent target: ${job.targetId}`,
        "server.jobUnsupportedTarget",
        { target: job.targetId },
      );
      return;
    }
    if (job.kind === "uninstall") {
      await runUninstallAgentJob(job, paseo, job.targetId);
    } else {
      await runInstallAgentJob(job, paseo, job.targetId);
    }
  } catch (err) {
    if (!job.cancelled) {
      finishJob(job, "failed", null, err instanceof Error ? err.message : String(err));
    }
  }
}

async function runInstallAgentJob(
  job: InternalJob,
  paseo: PaseoApi,
  agentId: SupportedAgentId,
): Promise<void> {
  const spec = SUPPORTED_AGENT_CATALOG[agentId];
  appendJobLog(
    job,
    `[preflight] target=${spec.name}, free=${job.initialDiskMb > 0 ? `${job.initialDiskMb} MB` : "unknown"}`,
  );

  activateStep(
    job,
    "download",
    "running",
    "Install via official flow",
    18,
    `Running: ${spec.installMethodSummary}`,
    "server.detailRunningInstaller",
  );

  let exitCode = -1;
  if (agentId === "pi" || agentId === "codex") {
    const pkg = agentId === "pi" ? "@earendil-works/pi-coding-agent" : "@openai/codex";
    appendJobLog(job, `Running standard global install: npm install -g ${pkg} (registry=${NPM_REGISTRY})`);
    exitCode = await runSpawnedStep(job, "npm", [
      "install",
      "-g",
      "--loglevel=http",
      "--registry",
      NPM_REGISTRY,
      "--maxsockets=4",
      "--no-audit",
      "--no-fund",
      pkg,
    ]);
    if (!job.cancelled) await cleanNpmCacheQuiet();
  } else if (agentId === "opencode") {
    appendJobLog(job, "Running official V2 installer: https://opencode.ai/v2/install");
    exitCode = await runSpawnedStep(job, "/bin/bash", [
      "-c",
      'set -euo pipefail; echo "[1/2] Downloading OpenCode official installer..."; curl -fsSL https://opencode.ai/v2/install -o /tmp/taseo-opencode-install.sh; echo "[2/2] Downloading & extracting OpenCode..."; bash /tmp/taseo-opencode-install.sh --no-modify-path; rm -f /tmp/taseo-opencode-install.sh',
    ]);
  } else if (agentId === "omp") {
    appendJobLog(job, "Running official installer: https://omp.sh/install");
    exitCode = await runSpawnedStep(job, "/bin/sh", [
      "-c",
      'set -eu; echo "[1/2] Downloading Oh My Pi official installer..."; curl -fsSL https://omp.sh/install -o /tmp/taseo-omp-install.sh; echo "[2/2] Downloading, verifying & installing Oh My Pi..."; sh /tmp/taseo-omp-install.sh --binary; rm -f /tmp/taseo-omp-install.sh',
    ]);
  }

  if (job.cancelled) return;
  if (exitCode !== 0) {
    finishJob(
      job,
      "failed",
      null,
      `Install failed (exit code ${exitCode}). Check logs for details.`,
      "server.jobInstallFailed",
      { code: exitCode },
    );
    return;
  }

  activateStep(
    job,
    "verify",
    "verifying",
    "Verify executable",
    82,
    `Verifying ${spec.binary} --version ...`,
    "server.detailVerifyingBin",
    { binary: spec.binary },
  );
  const binPath = findBinaryInPath(spec.binary);
  if (!binPath) {
    finishJob(
      job,
      "failed",
      null,
      `Executable ${spec.binary} not found in PATH. Check logs and retry.`,
      "server.jobBinaryMissing",
      { binary: spec.binary },
    );
    return;
  }

  const version = await probeBinaryVersion(binPath);
  if (!version) {
    finishJob(
      job,
      "failed",
      null,
      `${spec.name} executable failed to start. Check logs.`,
      "server.jobBinaryBroken",
      { target: spec.name },
    );
    return;
  }
  appendJobLog(job, `Executable verified: ${binPath} (${version})`);

  activateStep(
    job,
    "sync",
    "verifying",
    "Sync with Paseo engine",
    92,
    "Refreshing Paseo provider availability...",
    "server.detailSyncingPaseo",
  );
  await refreshPaseoProviderQuiet(paseo, agentId);

  finishJob(
    job,
    "succeeded",
    `${spec.name} installed (${version})`,
    null,
    "server.jobInstallDone",
    { target: spec.name, version },
  );
}

async function runUninstallAgentJob(
  job: InternalJob,
  paseo: PaseoApi,
  agentId: SupportedAgentId,
): Promise<void> {
  const spec = SUPPORTED_AGENT_CATALOG[agentId];
  activateStep(
    job,
    "stop",
    "running",
    "Stop processes & uninstall",
    30,
    `Uninstalling ${spec.name}...`,
    "server.detailUninstalling",
    { target: spec.name },
  );
  appendJobLog(job, `Starting uninstall for ${spec.name}...`);

  if (agentId === "pi" || agentId === "codex") {
    const pkgName = agentId === "pi" ? "@earendil-works/pi-coding-agent" : "@openai/codex";
    const code = await runSpawnedStep(job, "npm", ["uninstall", "-g", pkgName]);
    if (job.cancelled) return;
    if (code !== 0) {
      finishJob(
        job,
        "failed",
        null,
        `npm uninstall failed (exit code ${code})`,
        "server.jobNpmUninstallFailed",
        { code },
      );
      return;
    }
  } else if (agentId === "opencode") {
    // Environment-isolated PID termination: NEVER kill another running Taseo environment's OpenCode!
    await runSpawnedStep(job, "/bin/sh", [
      "-c",
      'ENV_ID="${TASEO_ENV_ID:-}"; for p in /proc/[0-9]*; do pid="${p#/proc/}"; [ "$pid" = "$$" ] && continue; [ -r "$p/cmdline" ] || continue; cmd=$(tr "\\0" " " < "$p/cmdline" 2>/dev/null || true); case "$cmd" in *"opencode serve"*) if [ -z "$ENV_ID" ] || ( [ -r "$p/environ" ] && tr "\\0" "\\n" < "$p/environ" 2>/dev/null | grep -Fxq "TASEO_ENV_ID=$ENV_ID" ); then kill "$pid" 2>/dev/null || true; fi ;; esac; done',
    ]);
    if (job.cancelled) return;
    for (const t of [path.join(HOME_DIR, ".opencode"), "/usr/local/bin/opencode"]) {
      if (existsSync(t)) {
        rmSync(t, { recursive: true, force: true });
        appendJobLog(job, `Removed ${t}`);
      }
    }
  } else if (agentId === "omp") {
    await runSpawnedStep(job, "/bin/sh", [
      "-c",
      'ENV_ID="${TASEO_ENV_ID:-}"; for p in /proc/[0-9]*; do pid="${p#/proc/}"; [ "$pid" = "$$" ] && continue; [ -r "$p/cmdline" ] || continue; cmd=$(tr "\\0" " " < "$p/cmdline" 2>/dev/null || true); case "$cmd" in *"__omp_worker_daemon"*|*"omp --mode"*) if [ -z "$ENV_ID" ] || ( [ -r "$p/environ" ] && tr "\\0" "\\n" < "$p/environ" 2>/dev/null | grep -Fxq "TASEO_ENV_ID=$ENV_ID" ); then kill "$pid" 2>/dev/null || true; fi ;; esac; done',
    ]);
    if (job.cancelled) return;
    for (const t of [path.join(HOME_DIR, ".local", "bin", "omp"), "/usr/local/bin/omp"]) {
      if (existsSync(t)) {
        rmSync(t, { recursive: true, force: true });
        appendJobLog(job, `Removed ${t}`);
      }
    }
  }

  activateStep(
    job,
    "sync",
    "verifying",
    "Sync Paseo state",
    88,
    "Refreshing Paseo providers...",
    "server.detailSyncingPaseo",
  );
  await refreshPaseoProviderQuiet(paseo, agentId);
  finishJob(
    job,
    "succeeded",
    `Uninstalled ${spec.name}`,
    null,
    "server.jobUninstallDone",
    { target: spec.name },
  );
}

async function runUpgradePaseoJob(job: InternalJob): Promise<void> {
  activateStep(
    job,
    "download",
    "running",
    "Download & upgrade @getpaseo/cli",
    20,
    `Pulling latest from ${NPM_REGISTRY}...`,
    "server.detailUpgradingPaseo",
    { registry: NPM_REGISTRY },
  );
  appendJobLog(job, `Upgrading @getpaseo/cli@latest (registry=${NPM_REGISTRY})...`);
  const code = await runSpawnedStep(job, "npm", [
    "install",
    "-g",
    "--loglevel=http",
    "--registry",
    NPM_REGISTRY,
    "--maxsockets=4",
    "--no-audit",
    "--no-fund",
    "@getpaseo/cli@latest",
  ]);
  if (!job.cancelled) await cleanNpmCacheQuiet();
  if (job.cancelled) return;
  if (code !== 0) {
    finishJob(
      job,
      "failed",
      null,
      `Paseo upgrade failed (exit code ${code})`,
      "server.jobUpgradeFailed",
      { code },
    );
    return;
  }
  activateStep(
    job,
    "verify",
    "verifying",
    "Verify new version",
    88,
    "Checking paseo --version ...",
    "server.detailCheckingPaseoVer",
  );
  invalidateVersionCache();
  const ver = await probeBinaryVersion(findBinaryInPath("paseo") || "paseo");
  if (job.cancelled) return;
  // This job is still running on the old daemon. Only the next boot can
  // confirm that the installed CLI can actually load the bundled plugin.
  if (!ver || ver === "installed") {
    finishJob(job, "failed", null, "Could not verify the installed Paseo CLI version",
      "server.jobUpgradeFailed", { code: 1 });
    return;
  }
  finishJob(
    job,
    "succeeded",
    `Paseo CLI ${ver} installed. Restart the local engine to verify plugin loading.`,
    null,
    "server.jobUpgradeDone",
    { version: ver },
  );
}

export function disposeAllJobs(): void {
  for (const job of jobs.values()) {
    stopHeartbeat(job);
    if (job.child) {
      try {
        terminateProcess(job.child);
      } catch {
        // ignore
      }
      job.child = null;
    }
    job.observers.clear();
  }
}
