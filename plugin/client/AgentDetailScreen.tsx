import {
  type PluginScreenProps,
  useRpc,
  useSubscription,
  useTranslation,
} from "@getpaseo/plugin/client";
import {
  copyText,
  Icon,
  Loading,
  ProviderIcon,
  ScrollView,
  SettingsAction,
  SettingsCard,
  SettingsRow,
  SettingsSection,
  SettingsSwitch,
  useToast,
} from "@getpaseo/plugin/client/ui";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { Pressable, Text, View } from "react-native";
import {
  cancelJobRpc,
  getAgentDetailRpc,
  type JobSummary,
  listJobsRpc,
  refreshAgentRpc,
  restartEngineRpc,
  startJobRpc,
  streamJobSub,
  toggleAgentEnabledRpc,
} from "../shared/contracts";
import { isJobRunning, LiveJobProgressCard } from "./LiveJobProgressCard";
import { isRtlLocale, taseoMessages } from "./locales";
import {
  ActionButton,
  deriveOtherBadge,
  deriveSupportedBadge,
  FadeSlideView,
  InlineConfirmBox,
  InlineNotice,
  localizedAgentDesc,
  localizedAgentMethod,
  localizedAgentUpdate,
  localizedJobPhase,
  localizedJobResult,
  localizedJobTarget,
  StatusPill,
  translateServerMsg,
} from "./ui-helpers";

function ActiveJobObserver({
  jobId,
  onSnapshot,
  onUpdate,
  onDone,
}: {
  jobId: string;
  onSnapshot: (job: JobSummary, logs: string[]) => void;
  onUpdate: (job: JobSummary, extraLine?: string) => void;
  onDone: (job: JobSummary | undefined) => void;
}) {
  useSubscription(streamJobSub, { jobId }, (ev) => {
    if (ev.type === "snapshot" && ev.job) {
      onSnapshot(ev.job, ev.logs ?? ev.job.recentLogs);
    } else if (ev.type === "log" && ev.job) {
      onUpdate(ev.job, ev.line);
    } else if (ev.type === "status" && ev.job) {
      onUpdate(ev.job);
    } else if (ev.type === "done") {
      onDone(ev.job);
    }
  });
  return null;
}

export function AgentDetailScreen({ theme, layout, params, openScreen }: PluginScreenProps) {
  const { t, locale } = useTranslation(taseoMessages);
  const chevronIcon = isRtlLocale(locale) ? "ChevronLeft" : "ChevronRight";
  const agentId = params.agentId || "";
  const toast = useToast();
  const queryClient = useQueryClient();

  const fetchDetail = useRpc(getAgentDetailRpc);
  const fetchJobs = useRpc(listJobsRpc);
  const runToggle = useRpc(toggleAgentEnabledRpc);
  const runRefresh = useRpc(refreshAgentRpc);
  const runStartJob = useRpc(startJobRpc);
  const runCancelJob = useRpc(cancelJobRpc);
  const runRestart = useRpc(restartEngineRpc);

  const [includeDiagnostic, setIncludeDiagnostic] = useState(false);
  const [confirmKind, setConfirmKind] = useState<"reinstall" | "uninstall" | "restart" | null>(null);
  const [trackedJob, setTrackedJob] = useState<JobSummary | null>(null);
  const [liveLines, setLiveLines] = useState<string[]>([]);
  const [justInstalledOpenCode, setJustInstalledOpenCode] = useState(false);

  const detailQuery = useQuery({
    queryKey: ["taseo", "agents", "detail", agentId, includeDiagnostic],
    queryFn: () => fetchDetail({ agentId, includeDiagnostic }),
    enabled: Boolean(agentId),
  });

  const jobsQuery = useQuery({
    queryKey: ["taseo", "jobs", "list"],
    queryFn: () => fetchJobs({}),
    refetchInterval: (query) => (query.state.data?.activeJob ? 2500 : false),
  });

  const detail = detailQuery.data;
  const supported = detail?.supported ?? null;
  const other = detail?.other ?? null;
  const globalActiveJob = jobsQuery.data?.activeJob ?? null;
  const otherActiveJob =
    globalActiveJob && isJobRunning(globalActiveJob) && globalActiveJob.targetId !== agentId
      ? globalActiveJob
      : null;

  useEffect(() => {
    const serverJob = supported?.activeJob ?? null;
    if (serverJob) {
      setTrackedJob(serverJob);
      setLiveLines(serverJob.recentLogs);
    }
  }, [supported?.activeJob?.id]);

  const invalidateAll = () => {
    void queryClient.invalidateQueries({ queryKey: ["taseo", "agents", "detail", agentId] });
    void queryClient.invalidateQueries({ queryKey: ["taseo", "agents", "overview"] });
    void queryClient.invalidateQueries({ queryKey: ["taseo", "jobs", "list"] });
    void queryClient.invalidateQueries({ queryKey: ["taseo", "env", "status"] });
  };

  const toggleMutation = useMutation({
    mutationFn: (enabled: boolean) => runToggle({ agentId, enabled }),
    onSuccess(res) {
      const text = translateServerMsg(t, res.msgCode, res.msgParams, res.message);
      if (res.ok) toast.show(text, { variant: "success" });
      else toast.error(text);
      invalidateAll();
    },
    onError(err) {
      toast.error(err instanceof Error ? err.message : String(err));
    },
  });

  const refreshMutation = useMutation({
    mutationFn: () => runRefresh({ agentId }),
    onSuccess(res) {
      const text = translateServerMsg(t, res.msgCode, res.msgParams, res.message);
      if (res.ok) toast.show(text, { variant: "success" });
      else toast.error(text);
      invalidateAll();
    },
    onError(err) {
      toast.error(err instanceof Error ? err.message : String(err));
    },
  });

  const startJobMutation = useMutation({
    mutationFn: (kind: "install" | "reinstall" | "uninstall") =>
      runStartJob({ kind, targetId: agentId }),
    onSuccess(res, kind) {
      setConfirmKind(null);
      const text = translateServerMsg(t, res.msgCode, res.msgParams, res.message);
      if (res.ok && res.jobId) {
        toast.show(text, { variant: "info" });
        const nowIso = new Date().toISOString();
        setLiveLines([]);
        setTrackedJob({
          id: res.jobId,
          kind,
          targetId: agentId,
          targetLabel: supported?.name ?? agentId,
          status: "queued",
          phase: t("status.processing"),
          progressPercent: 8,
          steps: [],
          estimatedHint: null,
          activityDetail: t("jobs.connectingOutput"),
          lastActivityAt: nowIso,
          startedAt: nowIso,
          finishedAt: null,
          message: null,
          error: null,
          logCount: 0,
          recentLogs: [],
        });
        void queryClient.invalidateQueries({ queryKey: ["taseo", "jobs", "list"] });
      } else {
        toast.error(text);
      }
    },
    onError(err) {
      toast.error(err instanceof Error ? err.message : String(err));
    },
  });

  const cancelJobMutation = useMutation({
    mutationFn: (jobId: string) => runCancelJob({ jobId }),
    onSuccess(res) {
      const text = translateServerMsg(t, res.msgCode, res.msgParams, res.message);
      if (res.ok) toast.show(text, { variant: "warning" });
      else toast.error(text);
    },
  });

  const restartMutation = useMutation({
    mutationFn: () => runRestart({}),
    onSuccess(res) {
      setConfirmKind(null);
      const text = translateServerMsg(t, res.msgCode, res.msgParams, res.message);
      if (res.ok) toast.show(text, { variant: "info" });
      else toast.error(text);
    },
  });

  const pad = layout.compact ? 14 : 22;
  const fontSizeBase = theme.fontSize?.base ?? 14;
  const fontSizeSm = theme.fontSize?.sm ?? 12;
  const fontSizeLg = theme.fontSize?.lg ?? 18;
  const fontSizeCode = theme.fontSize?.code ?? 11;

  if (!agentId) {
    return (
      <View style={{ flex: 1, backgroundColor: theme.colors.surface0, padding: pad }}>
        <InlineNotice theme={theme} tone="danger" message={t("agents.missingAgentId")} />
      </View>
    );
  }

  if (detailQuery.isLoading && !detail) {
    return (
      <View style={{ flex: 1, backgroundColor: theme.colors.surface0, paddingTop: 48 }}>
        <Loading />
      </View>
    );
  }

  if (detailQuery.isError && !detail) {
    return (
      <View style={{ flex: 1, backgroundColor: theme.colors.surface0, padding: pad }}>
        <InlineNotice
          theme={theme}
          tone="danger"
          title={t("agents.detailLoadFailed")}
          message={detailQuery.error instanceof Error ? detailQuery.error.message : t("common.unknown")}
          actionLabel={t("common.retry")}
          onAction={() => void detailQuery.refetch()}
        />
      </View>
    );
  }

  if (!detail || (!supported && !other)) {
    return (
      <View style={{ flex: 1, backgroundColor: theme.colors.surface0, padding: pad }}>
        <InlineNotice
          theme={theme}
          tone="warning"
          title={t("agents.notFoundTitle")}
          message={t("agents.notFoundMsg", { id: agentId })}
          actionLabel={t("common.refresh")}
          onAction={() => invalidateAll()}
        />
      </View>
    );
  }

  const jobRunning = isJobRunning(trackedJob);
  const headerName = supported?.name ?? other?.label ?? agentId;
  const headerDesc = supported
    ? localizedAgentDesc(supported.id, supported.shortDescription, t)
    : (other?.description ?? t("agents.dynamicDiscovery"));
  const headerBadge = supported
    ? deriveSupportedBadge(
        jobRunning && trackedJob ? { ...supported, activeJob: trackedJob } : supported,
        t,
      )
    : deriveOtherBadge(other!.status, other!.enabled, t);
  const isEnabled = supported ? supported.paseoEnabled : Boolean(other?.enabled);
  const lowDisk =
    supported !== null &&
    detail.diskAvailableMb > 0 &&
    detail.diskAvailableMb < supported.minDiskMb;

  return (
    <FadeSlideView style={{ flex: 1, backgroundColor: theme.colors.surface0 }}>
      <ScrollView
        style={{ flex: 1, backgroundColor: theme.colors.surface0 }}
        contentContainerStyle={{ padding: pad, paddingBottom: 56, gap: 16, backgroundColor: theme.colors.surface0 }}
      >
        {trackedJob && jobRunning ? (
          <ActiveJobObserver
            jobId={trackedJob.id}
            onSnapshot={(job, logs) => {
              setTrackedJob(job);
              setLiveLines(logs.slice(-60));
            }}
            onUpdate={(job, extraLine) => {
              setTrackedJob(job);
              if (extraLine) {
                setLiveLines((prev) => [...prev.slice(-59), extraLine]);
              } else if (job.recentLogs.length > 0) {
                setLiveLines((prev) => (prev.length >= job.recentLogs.length ? prev : job.recentLogs));
              }
            }}
            onDone={(job) => {
              if (job) setTrackedJob(job);
              if (job?.status === "succeeded") {
                toast.show(localizedJobResult(job, t) || t("jobs.doneToast", { target: headerName }), {
                  variant: "success",
                });
                if (agentId === "opencode" && (job.kind === "install" || job.kind === "reinstall")) {
                  setJustInstalledOpenCode(true);
                }
              } else if (job?.status === "failed") {
                toast.error(localizedJobResult(job, t) || t("jobs.failedToast", { target: headerName }));
              }
              invalidateAll();
            }}
          />
        ) : null}

        {/* Identity Header */}
        <View style={{ flexDirection: "row", alignItems: "center", gap: 12, paddingVertical: 4 }}>
          <ProviderIcon provider={agentId} size={30} color={theme.colors.foreground} />
          <View style={{ flex: 1, gap: 4 }}>
            <View style={{ flexDirection: "row", alignItems: "center", gap: 8, flexWrap: "wrap" }}>
              <Text style={{ color: theme.colors.foreground, fontSize: fontSizeLg, fontWeight: "700" }}>
                {headerName}
              </Text>
              <StatusPill theme={theme} label={headerBadge.label} tone={headerBadge.tone} />
            </View>
            <Text style={{ color: theme.colors.foregroundMuted, fontSize: fontSizeSm, lineHeight: 18 }}>
              {headerDesc}
            </Text>
          </View>
        </View>

        {/* Enable Switch */}
        <SettingsCard>
          <SettingsSwitch
            label={t("agents.enableInPaseo")}
            hint={
              supported && !supported.binaryFound && !isEnabled
                ? t("agents.enableAfterInstall")
                : agentId === "omp"
                  ? t("agents.ompEnableHint")
                  : t("agents.enableControlHint")
            }
            value={isEnabled}
            disabled={toggleMutation.isPending || (supported !== null && !supported.binaryFound && !isEnabled)}
            onValueChange={(next) => toggleMutation.mutate(next)}
          />
        </SettingsCard>

        {justInstalledOpenCode ? (
          <InlineNotice
            theme={theme}
            tone="accent"
            title={t("agents.opencodeRestartTitle")}
            message={t("agents.opencodeRestartMsg")}
            actionLabel={t("agents.restartEngineBtn")}
            onAction={() => setConfirmKind("restart")}
          />
        ) : null}

        {confirmKind === "restart" ? (
          <InlineConfirmBox
            theme={theme}
            danger={false}
            title={t("env.restartConfirmTitle")}
            description={t("env.restartConfirmDesc")}
            confirmLabel={t("env.confirmRestart")}
            busy={restartMutation.isPending}
            onConfirm={() => restartMutation.mutate()}
            onCancel={() => setConfirmKind(null)}
          />
        ) : null}

        {/* Installation & Live Progress */}
        {supported ? (
          <SettingsSection title={t("agents.installSection")}>
            {otherActiveJob ? (
              <InlineNotice
                theme={theme}
                tone="accent"
                title={t("agents.otherJobTitle", {
                  label: localizedJobTarget(otherActiveJob, t),
                  phase: localizedJobPhase(otherActiveJob, t),
                  pct: Math.round(otherActiveJob.progressPercent),
                })}
                message={t("agents.otherJobMsg")}
                actionLabel={t("agents.viewLiveLogs")}
                onAction={() =>
                  openScreen({
                    screenId: "logs",
                    params: { source: "job", jobId: otherActiveJob.id },
                  })
                }
              />
            ) : null}

            {jobRunning && trackedJob ? (
              <LiveJobProgressCard
                theme={theme}
                job={trackedJob}
                lines={liveLines}
                cancelling={cancelJobMutation.isPending}
                onOpenLogs={() =>
                  openScreen({
                    screenId: "logs",
                    params: { source: "job", jobId: trackedJob.id },
                  })
                }
                onCancel={() => cancelJobMutation.mutate(trackedJob.id)}
              />
            ) : (
              <SettingsCard>
                {!supported.binaryFound ? (
                  <SettingsAction
                    label={t("agents.notInstalledRow")}
                    hint={t("agents.installHint", {
                      method: localizedAgentMethod(supported.id, supported.installMethodSummary, t),
                      minMb: supported.minDiskMb,
                      availMb: detail.diskAvailableMb,
                    })}
                    error={
                      lowDisk
                        ? t("agents.lowDiskInstallErr", { minMb: supported.minDiskMb })
                        : otherActiveJob
                          ? t("agents.waitOtherJob", { label: otherActiveJob.targetLabel })
                          : null
                    }
                    actionLabel={startJobMutation.isPending ? t("agents.startingBtn") : t("agents.oneTapInstall")}
                    disabled={startJobMutation.isPending || lowDisk || Boolean(otherActiveJob)}
                    onPress={() => startJobMutation.mutate("install")}
                  />
                ) : (
                  <>
                    <SettingsRow
                      label={t("agents.installedVersionLabel")}
                      hint={supported.binaryPath ?? t("agents.binaryDetected")}
                    >
                      <Text style={{ color: theme.colors.foreground, fontSize: fontSizeBase, fontWeight: "600" }}>
                        {supported.installedVersion ?? t("status.active")}
                      </Text>
                    </SettingsRow>
                    <SettingsRow
                      label={t("agents.updatesLabel")}
                      hint={localizedAgentUpdate(supported.id, supported.nativeUpdateHint, t)}
                    />
                    <SettingsAction
                      label={t("agents.reinstallLabel")}
                      hint={t("agents.reinstallHint")}
                      actionLabel={t("common.reinstall")}
                      disabled={startJobMutation.isPending || lowDisk || Boolean(otherActiveJob)}
                      onPress={() => setConfirmKind(confirmKind === "reinstall" ? null : "reinstall")}
                    />
                  </>
                )}
              </SettingsCard>
            )}

            {trackedJob && !jobRunning && (trackedJob.status === "succeeded" || trackedJob.status === "failed") ? (
              <LiveJobProgressCard
                theme={theme}
                job={trackedJob}
                lines={liveLines}
                compact={trackedJob.status === "succeeded"}
                onOpenLogs={() =>
                  openScreen({
                    screenId: "logs",
                    params: { source: "job", jobId: trackedJob.id },
                  })
                }
              />
            ) : null}

            {confirmKind === "reinstall" ? (
              <InlineConfirmBox
                theme={theme}
                danger={false}
                title={t("agents.reinstallConfirmTitle", { name: supported.name })}
                description={t("agents.reinstallConfirmDesc")}
                confirmLabel={t("agents.startReinstall")}
                busy={startJobMutation.isPending}
                onConfirm={() => startJobMutation.mutate("reinstall")}
                onCancel={() => setConfirmKind(null)}
              />
            ) : null}
          </SettingsSection>
        ) : null}

        {/* Live Paseo Env Keys & Discovered Models */}
        <SettingsSection title={t("agents.liveRuntimeSection")}>
          <SettingsCard>
            <SettingsRow
              label={t("agents.paseoEnvKeysLabel")}
              hint={
                detail.envVars.length > 0
                  ? detail.envVars.map((e) => `${e.envVar} (${e.keyMask})`).join("\n")
                  : t("agents.noSpecificEnvKey")
              }
            />
            <SettingsRow
              label={t("agents.availableModelsLabel")}
              hint={
                supported && !supported.binaryFound
                  ? t("agents.modelsAfterInstall")
                  : detail.modelsError
                    ? t("agents.modelsFetchError", { error: detail.modelsError })
                    : detail.models.length > 0
                      ? t("agents.modelsPreview", {
                          count: detail.models.length,
                          list:
                            detail.models
                              .slice(0, 5)
                              .map((m) => m.id)
                              .join(", ") + (detail.models.length > 5 ? "…" : ""),
                        })
                      : t("agents.noModelsYet")
              }
            />
            {supported ? (
              <SettingsAction
                label={t("agents.configureKeysRow")}
                hint={t("agents.configureKeysHint")}
                actionLabel={t("agents.goConfigure")}
                onPress={() => openScreen({ screenId: "control", params: { tab: "keys" } })}
              />
            ) : null}
          </SettingsCard>
        </SettingsSection>

        {/* Troubleshooting & Diagnostics */}
        <SettingsSection title={t("agents.diagSection")}>
          <SettingsCard>
            <SettingsAction
              label={t("agents.providerStatusLabel")}
              hint={t("agents.providerStatusHint", {
                status: supported ? supported.paseoStatus : (other?.status ?? "unknown"),
                err: supported?.paseoError
                  ? ` · ${supported.paseoError}`
                  : other?.error
                    ? ` · ${other.error}`
                    : "",
              })}
              actionLabel={refreshMutation.isPending ? t("common.refreshing") : t("common.refresh")}
              disabled={refreshMutation.isPending}
              onPress={() => refreshMutation.mutate()}
            />
            <SettingsAction
              label={t("agents.paseoDiagLabel")}
              hint={t("agents.paseoDiagHint")}
              actionLabel={includeDiagnostic && detailQuery.isFetching ? t("agents.reading") : t("agents.viewDiag")}
              onPress={() => {
                if (includeDiagnostic) void detailQuery.refetch();
                else setIncludeDiagnostic(true);
              }}
            />
            {detail.recentJob ? (
              <Pressable
                accessibilityRole="button"
                onPress={() =>
                  openScreen({
                    screenId: "logs",
                    params: { source: "job", jobId: detail.recentJob!.id },
                  })
                }
                style={{
                  flexDirection: "row",
                  alignItems: "center",
                  justifyContent: "space-between",
                  gap: 10,
                  paddingHorizontal: 14,
                  paddingVertical: 13,
                  minHeight: 50,
                }}
              >
                <View style={{ flex: 1, minWidth: 0, gap: 2 }}>
                  <Text style={{ color: theme.colors.foreground, fontSize: fontSizeBase, fontWeight: "500" }}>
                    {t("agents.recentJobLogs")}
                  </Text>
                  <Text numberOfLines={1} style={{ color: theme.colors.foregroundMuted, fontSize: fontSizeSm }}>
                    {t("agents.recentJobMeta", {
                      phase: localizedJobPhase(detail.recentJob, t),
                      count: detail.recentJob.logCount,
                    })}
                  </Text>
                </View>
                <Icon name={chevronIcon} size={18} color={theme.colors.foregroundMuted} />
              </Pressable>
            ) : null}
          </SettingsCard>

          {detail.diagnosticText ? (
            <View
              style={{
                backgroundColor: theme.colors.surface1,
                borderColor: theme.colors.border,
                borderWidth: 1,
                borderRadius: 12,
                padding: 12,
                gap: 8,
              }}
            >
              <View style={{ flexDirection: "row", justifyContent: "space-between", alignItems: "center" }}>
                <Text style={{ color: theme.colors.foreground, fontSize: fontSizeSm, fontWeight: "600" }}>
                  {t("agents.diagOutputTitle")}
                </Text>
                <ActionButton
                  theme={theme}
                  icon="Copy"
                  label={t("common.copy")}
                  onPress={() => {
                    void copyText(detail.diagnosticText || "")
                      .then(() => toast.show(t("agents.diagCopied"), { variant: "success" }))
                      .catch(() => toast.error(t("common.copyFailed")));
                  }}
                />
              </View>
              <Text
                selectable
                style={{
                  color: theme.colors.foregroundMuted,
                  fontSize: fontSizeCode,
                  fontFamily: "monospace",
                  lineHeight: fontSizeCode + 5,
                }}
              >
                {detail.diagnosticText}
              </Text>
            </View>
          ) : null}
        </SettingsSection>

        {/* Uninstall */}
        {supported && supported.binaryFound && !jobRunning ? (
          <SettingsSection title={t("agents.uninstallSection")}>
            <SettingsCard>
              <SettingsAction
                label={t("agents.uninstallRow", { name: supported.name })}
                hint={t("agents.uninstallHint")}
                actionLabel={t("common.uninstall")}
                disabled={startJobMutation.isPending || Boolean(otherActiveJob)}
                onPress={() => setConfirmKind(confirmKind === "uninstall" ? null : "uninstall")}
              />
            </SettingsCard>

            {confirmKind === "uninstall" ? (
              <InlineConfirmBox
                theme={theme}
                danger
                title={t("agents.uninstallConfirmTitle", { name: supported.name })}
                description={t("agents.uninstallConfirmDesc")}
                confirmLabel={t("agents.confirmUninstall")}
                busy={startJobMutation.isPending}
                onConfirm={() => startJobMutation.mutate("uninstall")}
                onCancel={() => setConfirmKind(null)}
              />
            ) : null}
          </SettingsSection>
        ) : null}
      </ScrollView>
    </FadeSlideView>
  );
}
