import {
  type PluginScreenProps,
  usePaseo,
  useRpc,
  useSubscription,
  useTranslation,
} from "@getpaseo/plugin/client";
import {
  Icon,
  Loading,
  ProviderIcon,
  ScrollView,
  SettingsAction,
  SettingsCard,
  SettingsRow,
  SettingsSection,
  useToast,
} from "@getpaseo/plugin/client/ui";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useRef, useState } from "react";
import { Pressable, Text, View } from "react-native";
import {
  cancelJobRpc,
  cleanCacheRpc,
  getAgentsOverviewRpc,
  getEnvStatusRpc,
  type JobSummary,
  listJobsRpc,
  listKeysRpc,
  openHostUiRpc,
  refreshAgentRpc,
  restartEngineRpc,
  startJobRpc,
  streamJobSub,
} from "../shared/contracts";
import { resolveLogoSvg } from "../shared/logos";
import { isJobRunning, LiveJobProgressCard } from "./LiveJobProgressCard";
import { isRtlLocale, taseoMessages } from "./locales";
import {
  ActionButton,
  deriveOtherBadge,
  deriveSupportedBadge,
  FadeSlideView,
  InlineConfirmBox,
  InlineNotice,
  localizedJobResult,
  localizedJobTarget,
  ProviderLogoBadge,
  SelectableChip,
  StatusPill,
  translateServerMsg,
} from "./ui-helpers";

type MainTab = "agents" | "keys" | "env";

function parseInitialTab(tabParam: string | undefined): MainTab {
  if (tabParam === "keys" || tabParam === "env") return tabParam;
  return "agents";
}

function formatStorageMb(mb: number): string {
  if (mb >= 1024) return `${(mb / 1024).toFixed(2)} GB (${mb} MB)`;
  return `${mb} MB`;
}

function formatStorageShort(mb: number): string {
  if (mb >= 1024) return `${(mb / 1024).toFixed(1)} GB`;
  return `${mb} MB`;
}

function GlobalJobStreamWatcher({
  jobId,
  onSnapshot,
  onLog,
  onStatus,
  onDone,
}: {
  jobId: string;
  onSnapshot: (job: JobSummary, logs: string[]) => void;
  onLog: (job: JobSummary, line?: string) => void;
  onStatus: (job: JobSummary) => void;
  onDone: (job: JobSummary | undefined) => void;
}) {
  useSubscription(streamJobSub, { jobId }, (ev) => {
    if (ev.type === "snapshot" && ev.job) {
      onSnapshot(ev.job, ev.logs ?? ev.job.recentLogs);
    } else if (ev.type === "log" && ev.job) {
      onLog(ev.job, ev.line);
    } else if (ev.type === "status" && ev.job) {
      onStatus(ev.job);
    } else if (ev.type === "done") {
      onDone(ev.job);
    }
  });
  return null;
}

function GlobalActiveJobBanner({
  theme,
  openScreen,
}: {
  theme: PluginScreenProps["theme"];
  openScreen: PluginScreenProps["openScreen"];
}) {
  const { t } = useTranslation(taseoMessages);
  const toast = useToast();
  const queryClient = useQueryClient();
  const fetchJobs = useRpc(listJobsRpc);
  const runCancel = useRpc(cancelJobRpc);

  const [streamJob, setStreamJob] = useState<JobSummary | null>(null);
  const [streamLines, setStreamLines] = useState<string[]>([]);

  const jobsQuery = useQuery({
    queryKey: ["taseo", "jobs", "list"],
    queryFn: () => fetchJobs({}),
    // Zero idle polling: only poll while an active job is running; mutations invalidate on start
    refetchInterval: (query) => (query.state.data?.activeJob ? 2500 : false),
  });

  const serverActive = jobsQuery.data?.activeJob ?? null;
  const activeJob =
    streamJob && serverActive && streamJob.id === serverActive.id
      ? streamJob
      : serverActive;

  useEffect(() => {
    if (!serverActive) {
      setStreamJob(null);
      setStreamLines([]);
    }
  }, [serverActive?.id]);

  const cancelMutation = useMutation({
    mutationFn: (jobId: string) => runCancel({ jobId }),
    onSuccess(res) {
      const text = translateServerMsg(t, res.msgCode, res.msgParams, res.message);
      if (res.ok) toast.show(text, { variant: "warning" });
      else toast.error(text);
      void queryClient.invalidateQueries({ queryKey: ["taseo", "jobs", "list"] });
    },
  });

  if (!activeJob || !isJobRunning(activeJob)) return null;

  const isAgentTarget = activeJob.targetId !== "paseo";

  return (
    <View>
      <GlobalJobStreamWatcher
        jobId={activeJob.id}
        onSnapshot={(job, logs) => {
          setStreamJob(job);
          setStreamLines(logs.slice(-20));
        }}
        onLog={(job, line) => {
          setStreamJob(job);
          if (line) setStreamLines((prev) => [...prev.slice(-19), line]);
        }}
        onStatus={(job) => setStreamJob(job)}
        onDone={(job) => {
          setStreamJob(null);
          setStreamLines([]);
          if (job?.status === "succeeded") {
            toast.show(
              localizedJobResult(job, t) || t("jobs.doneToast", { target: localizedJobTarget(job, t) }),
              { variant: "success" },
            );
          } else if (job?.status === "failed") {
            toast.error(
              localizedJobResult(job, t) || t("jobs.failedToast", { target: localizedJobTarget(job, t) }),
            );
          }
          void queryClient.invalidateQueries({ queryKey: ["taseo", "jobs", "list"] });
          void queryClient.invalidateQueries({ queryKey: ["taseo", "agents", "overview"] });
          void queryClient.invalidateQueries({ queryKey: ["taseo", "env", "status"] });
        }}
      />
      <LiveJobProgressCard
        theme={theme}
        job={activeJob}
        lines={streamLines}
        compact
        cancelling={cancelMutation.isPending}
        onOpenDetail={
          isAgentTarget
            ? () =>
                openScreen({
                  screenId: "agent-detail",
                  params: { agentId: activeJob.targetId },
                })
            : undefined
        }
        onOpenLogs={() =>
          openScreen({
            screenId: "logs",
            params: { source: "job", jobId: activeJob.id },
          })
        }
        onCancel={() => cancelMutation.mutate(activeJob.id)}
      />
    </View>
  );
}

export function ControlScreen({ theme, layout, params, openScreen }: PluginScreenProps) {
  const { t } = useTranslation(taseoMessages);
  const [tab, setTab] = useState<MainTab>(() => parseInitialTab(params.tab));
  const paseo = usePaseo();
  const queryClient = useQueryClient();

  useEffect(() => {
    if (params.tab === "agents" || params.tab === "keys" || params.tab === "env") {
      setTab(params.tab);
    }
  }, [params.tab]);

  useEffect(() => {
    if (!paseo?.providers?.subscribe) return;
    const unsub = paseo.providers.subscribe(() => {
      void queryClient.invalidateQueries({ queryKey: ["taseo", "agents", "overview"] });
      void queryClient.invalidateQueries({ queryKey: ["taseo", "keys", "list"] });
    });
    return () => {
      try {
        unsub();
      } catch {
        // ignore
      }
    };
  }, [paseo, queryClient]);

  const pad = layout.compact ? 14 : 22;
  const fontSizeBase = theme.fontSize?.base ?? 14;

  const tabs: Array<{ id: MainTab; label: string; icon: string }> = [
    { id: "agents", label: t("tabs.agents"), icon: "Bot" },
    { id: "keys", label: t("tabs.keys"), icon: "KeyRound" },
    { id: "env", label: t("tabs.env"), icon: "HardDrive" },
  ];

  return (
    <ScrollView
      style={{ flex: 1, backgroundColor: theme.colors.surface0 }}
      contentContainerStyle={{ padding: pad, paddingBottom: 48, gap: 16, backgroundColor: theme.colors.surface0 }}
    >
      {/* Top 3-Segment Switcher */}
      <View
        style={{
          flexDirection: "row",
          backgroundColor: theme.colors.surface1,
          borderColor: theme.colors.border,
          borderWidth: 1,
          borderRadius: 12,
          padding: 4,
          gap: 4,
        }}
      >
        {tabs.map((item) => {
          const active = tab === item.id;
          return (
            <Pressable
              key={item.id}
              accessibilityRole="tab"
              accessibilityState={{ selected: active }}
              onPress={() => setTab(item.id)}
              style={{
                flex: 1,
                minHeight: 38,
                flexDirection: "row",
                alignItems: "center",
                justifyContent: "center",
                gap: 6,
                borderRadius: 9,
                backgroundColor: active ? theme.colors.surface2 : "transparent",
                borderColor: active ? theme.colors.border : "transparent",
                borderWidth: active ? 1 : 0,
              }}
            >
              <Icon
                name={item.icon}
                size={15}
                color={active ? theme.colors.foreground : theme.colors.foregroundMuted}
              />
              <Text
                numberOfLines={1}
                style={{
                  color: active ? theme.colors.foreground : theme.colors.foregroundMuted,
                  fontSize: fontSizeBase,
                  fontWeight: active ? "600" : "500",
                }}
              >
                {item.label}
              </Text>
            </Pressable>
          );
        })}
      </View>

      {/* Persistent live progress banner across ALL tabs */}
      <GlobalActiveJobBanner theme={theme} openScreen={openScreen} />

      <FadeSlideView key={tab} offsetY={0} durationMs={160}>
        {tab === "agents" ? (
          <AgentsTab theme={theme} openScreen={openScreen} onGoTab={(next) => setTab(next)} />
        ) : tab === "keys" ? (
          <KeysTab theme={theme} openScreen={openScreen} />
        ) : (
          <EnvironmentTab theme={theme} openScreen={openScreen} />
        )}
      </FadeSlideView>
    </ScrollView>
  );
}

function AgentsTab({
  theme,
  openScreen,
  onGoTab,
}: {
  theme: PluginScreenProps["theme"];
  openScreen: PluginScreenProps["openScreen"];
  onGoTab: (tab: MainTab) => void;
}) {
  const { t, locale } = useTranslation(taseoMessages);
  const chevronIcon = isRtlLocale(locale) ? "ChevronLeft" : "ChevronRight";
  const toast = useToast();
  const queryClient = useQueryClient();
  const fetchOverview = useRpc(getAgentsOverviewRpc);
  const fetchKeys = useRpc(listKeysRpc);
  const runRefresh = useRpc(refreshAgentRpc);

  const overviewQuery = useQuery({
    queryKey: ["taseo", "agents", "overview"],
    queryFn: () => fetchOverview({}),
    refetchInterval: (query) => (query.state.data?.activeJob ? 2500 : false),
  });

  const keysQuery = useQuery({
    queryKey: ["taseo", "keys", "list"],
    queryFn: () => fetchKeys({}),
  });

  const refreshMutation = useMutation({
    mutationFn: () => runRefresh({}),
    onSuccess(res) {
      const text = translateServerMsg(t, res.msgCode, res.msgParams, res.message);
      if (res.ok) toast.show(text, { variant: "success" });
      else toast.error(text);
      void queryClient.invalidateQueries({ queryKey: ["taseo", "agents", "overview"] });
    },
    onError(err) {
      toast.error(err instanceof Error ? err.message : String(err));
    },
  });

  const fontSizeBase = theme.fontSize?.base ?? 14;
  const fontSizeSm = theme.fontSize?.sm ?? 12;

  if (overviewQuery.isLoading && !overviewQuery.data) {
    return (
      <View style={{ paddingVertical: 40 }}>
        <Loading />
      </View>
    );
  }

  if (overviewQuery.isError && !overviewQuery.data) {
    return (
      <InlineNotice
        theme={theme}
        tone="danger"
        title={t("agents.loadFailed")}
        message={
          overviewQuery.error instanceof Error
            ? overviewQuery.error.message
            : t("agents.connectFailed")
        }
        actionLabel={t("common.retry")}
        onAction={() => void overviewQuery.refetch()}
      />
    );
  }

  const data = overviewQuery.data;
  if (!data) return null;

  const readyCount = data.supported.filter(
    (a) => a.binaryFound && a.paseoEnabled && a.paseoStatus === "ready",
  ).length;
  const installedCount = data.supported.filter((a) => a.binaryFound).length;
  const configuredKeyCount = keysQuery.data?.entries.length ?? 0;

  return (
    <View style={{ gap: 16 }}>
      {/* Summary Header — flex:1 + minWidth:0 on left ensures Refresh button never overflows */}
      <View
        style={{
          flexDirection: "row",
          alignItems: "center",
          justifyContent: "space-between",
          gap: 10,
          backgroundColor: theme.colors.surface1,
          borderColor: theme.colors.border,
          borderWidth: 1,
          borderRadius: 12,
          paddingHorizontal: 14,
          paddingVertical: 10,
        }}
      >
        <View style={{ flex: 1, minWidth: 0, gap: 2 }}>
          <Text
            numberOfLines={1}
            style={{ color: theme.colors.foreground, fontSize: fontSizeBase, fontWeight: "600" }}
          >
            {t("agents.summaryLine", {
              ready: readyCount,
              total: data.supported.length,
              installed: installedCount,
            })}
          </Text>
          <Text
            numberOfLines={1}
            style={{ color: theme.colors.foregroundMuted, fontSize: fontSizeSm }}
          >
            {t("agents.summarySub", { free: formatStorageShort(data.diskAvailableMb) })}
          </Text>
        </View>
        <ActionButton
          theme={theme}
          compact
          icon="RefreshCw"
          label={refreshMutation.isPending ? t("common.refreshing") : t("common.refresh")}
          disabled={refreshMutation.isPending}
          onPress={() => refreshMutation.mutate()}
        />
      </View>

      {!data.paseoConnected && data.paseoError ? (
        <InlineNotice
          theme={theme}
          tone="warning"
          title={t("agents.syncWarnTitle")}
          message={data.paseoError}
          actionLabel={t("agents.resync")}
          onAction={() => refreshMutation.mutate()}
        />
      ) : null}

      {data.diskAvailableMb > 0 && data.diskAvailableMb < 600 ? (
        <InlineNotice
          theme={theme}
          tone="warning"
          title={t("agents.lowDiskTitle", { mb: data.diskAvailableMb })}
          message={t("agents.lowDiskMsg")}
          actionLabel={t("agents.goClean")}
          onAction={() => onGoTab("env")}
        />
      ) : null}

      {readyCount === 0 && configuredKeyCount === 0 ? (
        <InlineNotice
          theme={theme}
          tone="accent"
          title={t("agents.quickStartTitle")}
          message={t("agents.quickStartMsg")}
          actionLabel={t("agents.goKeys")}
          onAction={() => onGoTab("keys")}
        />
      ) : null}

      {/* Curated 4 Supported Agents */}
      <SettingsSection title={t("agents.builtinSection")}>
        <SettingsCard>
          {data.supported.map((agent, idx) => {
            const badge = deriveSupportedBadge(agent, t);
            return (
              <Pressable
                key={agent.id}
                accessibilityRole="button"
                onPress={() =>
                  openScreen({
                    screenId: "agent-detail",
                    params: { agentId: agent.id },
                  })
                }
                style={{
                  flexDirection: "row",
                  alignItems: "center",
                  paddingHorizontal: 14,
                  paddingVertical: 13,
                  gap: 12,
                  minHeight: 62,
                  borderTopWidth: idx === 0 ? 0 : 1,
                  borderTopColor: theme.colors.border,
                }}
              >
                <ProviderIcon provider={agent.id} size={24} color={theme.colors.foreground} />
                <View style={{ flex: 1, gap: 3, minWidth: 0 }}>
                  <View style={{ flexDirection: "row", alignItems: "center", gap: 8, flexWrap: "wrap" }}>
                    <Text
                      style={{
                        color: theme.colors.foreground,
                        fontSize: fontSizeBase,
                        fontWeight: "600",
                      }}
                    >
                      {agent.name}
                    </Text>
                    <StatusPill theme={theme} label={badge.label} tone={badge.tone} />
                  </View>
                  <Text
                    numberOfLines={1}
                    style={{
                      color: theme.colors.foregroundMuted,
                      fontSize: fontSizeSm,
                    }}
                  >
                    {badge.subtitle}
                  </Text>
                </View>
                <Icon name={chevronIcon} size={18} color={theme.colors.foregroundMuted} />
              </Pressable>
            );
          })}
        </SettingsCard>
      </SettingsSection>

      {/* Dynamically Discovered Other Providers */}
      {data.others.length > 0 ? (
        <SettingsSection
          title={t("agents.othersSection")}
          info={t("agents.othersInfo")}
        >
          <SettingsCard>
            {data.others.map((other, idx) => {
              const badge = deriveOtherBadge(other.status, other.enabled, t);
              return (
                <Pressable
                  key={other.id}
                  accessibilityRole="button"
                  onPress={() =>
                    openScreen({
                      screenId: "agent-detail",
                      params: { agentId: other.id },
                    })
                  }
                  style={{
                    flexDirection: "row",
                    alignItems: "center",
                    paddingHorizontal: 14,
                    paddingVertical: 13,
                    gap: 12,
                    minHeight: 58,
                    borderTopWidth: idx === 0 ? 0 : 1,
                    borderTopColor: theme.colors.border,
                  }}
                >
                  <ProviderIcon provider={other.id} size={22} color={theme.colors.foreground} />
                  <View style={{ flex: 1, gap: 3, minWidth: 0 }}>
                    <View style={{ flexDirection: "row", alignItems: "center", gap: 8, flexWrap: "wrap" }}>
                      <Text
                        style={{
                          color: theme.colors.foreground,
                          fontSize: fontSizeBase,
                          fontWeight: "600",
                        }}
                      >
                        {other.label}
                      </Text>
                      <StatusPill theme={theme} label={badge.label} tone={badge.tone} />
                    </View>
                    <Text
                      numberOfLines={1}
                      style={{ color: theme.colors.foregroundMuted, fontSize: fontSizeSm }}
                    >
                      {other.error
                        ? other.error
                        : `${other.installedVersion ? `${other.installedVersion} · ` : ""}${
                            other.modelCount > 0
                              ? t("agents.modelsCount", { count: other.modelCount })
                              : other.source === "custom"
                                ? t("agents.customAcp")
                                : t("agents.dynamicDiscovery")
                          }`}
                    </Text>
                  </View>
                  <Icon name={chevronIcon} size={18} color={theme.colors.foregroundMuted} />
                </Pressable>
              );
            })}
          </SettingsCard>
        </SettingsSection>
      ) : (
        <Text
          style={{
            color: theme.colors.foregroundMuted,
            fontSize: fontSizeSm,
            lineHeight: 18,
            paddingHorizontal: 4,
          }}
        >
          {t("agents.othersHint")}
        </Text>
      )}
    </View>
  );
}

function KeysTab({
  theme,
  openScreen,
}: {
  theme: PluginScreenProps["theme"];
  openScreen: PluginScreenProps["openScreen"];
}) {
  const { t, locale } = useTranslation(taseoMessages);
  const chevronIcon = isRtlLocale(locale) ? "ChevronLeft" : "ChevronRight";
  const fetchKeys = useRpc(listKeysRpc);
  const keysQuery = useQuery({
    queryKey: ["taseo", "keys", "list"],
    queryFn: () => fetchKeys({}),
  });

  const fontSizeBase = theme.fontSize?.base ?? 14;
  const fontSizeSm = theme.fontSize?.sm ?? 12;

  if (keysQuery.isLoading && !keysQuery.data) {
    return (
      <View style={{ paddingVertical: 40 }}>
        <Loading />
      </View>
    );
  }

  const entries = keysQuery.data?.entries ?? [];
  const presets = (keysQuery.data?.presets ?? []).filter((p) => p.preset !== "custom");

  return (
    <View style={{ gap: 16 }}>
      {/* Header + Primary Create New API Key Entry */}
      <View
        style={{
          flexDirection: "row",
          alignItems: "center",
          justifyContent: "space-between",
          gap: 10,
          backgroundColor: theme.colors.surface1,
          borderColor: theme.colors.border,
          borderWidth: 1,
          borderRadius: 12,
          paddingHorizontal: 14,
          paddingVertical: 10,
        }}
      >
        <View style={{ flex: 1, minWidth: 0, gap: 2 }}>
          <Text
            numberOfLines={1}
            style={{ color: theme.colors.foreground, fontSize: fontSizeBase, fontWeight: "600" }}
          >
            {t("keys.summaryTitle", { count: entries.length })}
          </Text>
          <Text
            numberOfLines={1}
            style={{ color: theme.colors.foregroundMuted, fontSize: fontSizeSm }}
          >
            {t("keys.summarySub")}
          </Text>
        </View>
        <ActionButton
          theme={theme}
          compact
          variant="primary"
          icon="Plus"
          label={t("keys.addBtn")}
          onPress={() =>
            openScreen({
              screenId: "key-edit",
              params: { mode: "create" },
            })
          }
        />
      </View>

      {/* Created / Dynamically Discovered API Keys */}
      {entries.length > 0 ? (
        <SettingsSection title={t("keys.configuredSection")}>
          <SettingsCard>
            {entries.map((item, idx) => (
              <Pressable
                key={item.id}
                accessibilityRole="button"
                onPress={() =>
                  openScreen({
                    screenId: "key-edit",
                    params: {
                      mode: "edit",
                      envVar: item.envVar,
                      name: item.name,
                    },
                  })
                }
                style={{
                  flexDirection: "row",
                  alignItems: "center",
                  paddingHorizontal: 14,
                  paddingVertical: 13,
                  gap: 12,
                  minHeight: 68,
                  borderTopWidth: idx === 0 ? 0 : 1,
                  borderTopColor: theme.colors.border,
                }}
              >
                <ProviderLogoBadge logo={item.logo} size={38} theme={theme} />
                <View style={{ flex: 1, gap: 3, minWidth: 0 }}>
                  <View style={{ flexDirection: "row", alignItems: "center", gap: 8, flexWrap: "wrap" }}>
                    <Text
                      numberOfLines={1}
                      style={{
                        color: theme.colors.foreground,
                        fontSize: fontSizeBase,
                        fontWeight: "600",
                      }}
                    >
                      {item.name}
                    </Text>
                    <StatusPill
                      theme={theme}
                      label={item.source === "discovered" ? t("status.discovered") : t("status.active")}
                      tone="success"
                    />
                  </View>
                  {item.baseUrl ? (
                    <Text
                      numberOfLines={1}
                      style={{ color: theme.colors.foregroundMuted, fontSize: fontSizeSm }}
                    >
                      {item.baseUrl}
                    </Text>
                  ) : null}
                  <Text
                    numberOfLines={1}
                    style={{ color: theme.colors.foregroundMuted, fontSize: fontSizeSm }}
                  >
                    {item.envVar} · {item.keyMask} · {t("keys.appliedTo", { providers: item.appliedProviders.join(", ") })}
                  </Text>
                </View>
                <Icon name={chevronIcon} size={18} color={theme.colors.foregroundMuted} />
              </Pressable>
            ))}
          </SettingsCard>
        </SettingsSection>
      ) : (
        <View
          style={{
            backgroundColor: theme.colors.surface1,
            borderColor: theme.colors.border,
            borderWidth: 1,
            borderRadius: 12,
            padding: 18,
            gap: 12,
          }}
        >
          <Text style={{ color: theme.colors.foreground, fontSize: fontSizeBase, fontWeight: "600" }}>
            {t("keys.emptyTitle")}
          </Text>
          <Text style={{ color: theme.colors.foregroundMuted, fontSize: fontSizeSm, lineHeight: 19 }}>
            {t("keys.emptyDesc")}
          </Text>
          <View style={{ alignSelf: "flex-start" }}>
            <ActionButton
              theme={theme}
              variant="primary"
              icon="Plus"
              label={t("keys.addNewFull")}
              onPress={() =>
                openScreen({
                  screenId: "key-edit",
                  params: { mode: "create" },
                })
              }
            />
          </View>
        </View>
      )}

      {/* Quick-Create Preset Shortcuts */}
      {presets.length > 0 ? (
        <SettingsSection
          title={t("keys.quickPresetsSection")}
          info={t("keys.quickPresetsInfo")}
        >
          <View style={{ flexDirection: "row", flexWrap: "wrap", gap: 8 }}>
            {presets.map((p) => (
              <SelectableChip
                key={p.preset}
                theme={theme}
                label={`+ ${p.label}`}
                active={false}
                svgIcon={resolveLogoSvg(p.defaultLogo)}
                onPress={() =>
                  openScreen({
                    screenId: "key-edit",
                    params: { mode: "create", preset: p.preset },
                  })
                }
              />
            ))}
          </View>
        </SettingsSection>
      ) : null}
    </View>
  );
}

function EnvironmentTab({
  theme,
  openScreen,
}: {
  theme: PluginScreenProps["theme"];
  openScreen: PluginScreenProps["openScreen"];
}) {
  const { t, locale } = useTranslation(taseoMessages);
  const chevronIcon = isRtlLocale(locale) ? "ChevronLeft" : "ChevronRight";
  const toast = useToast();
  const queryClient = useQueryClient();
  const fetchEnv = useRpc(getEnvStatusRpc);
  const runCleanCache = useRpc(cleanCacheRpc);
  const runRefresh = useRpc(refreshAgentRpc);
  const runStartJob = useRpc(startJobRpc);
  const runRestart = useRpc(restartEngineRpc);
  const runOpenHostUi = useRpc(openHostUiRpc);

  const [confirmAction, setConfirmAction] = useState<"restart" | "upgrade-paseo" | null>(null);
  const zeroSizePollsRef = useRef(0);

  const envQuery = useQuery({
    queryKey: ["taseo", "env", "status"],
    queryFn: () => fetchEnv({}),
    // Bounded retry (max 3 polls) when initial storage size is still measuring; never loop forever
    refetchInterval: (query) => {
      if (query.state.data && query.state.data.rootfsSizeMb === 0 && zeroSizePollsRef.current < 3) {
        zeroSizePollsRef.current += 1;
        return 3000;
      }
      if (query.state.data && query.state.data.rootfsSizeMb > 0) {
        zeroSizePollsRef.current = 0;
      }
      return false;
    },
  });

  const cleanMutation = useMutation({
    mutationFn: () => runCleanCache({}),
    onSuccess(res) {
      const text = translateServerMsg(t, res.msgCode, res.msgParams, res.message);
      if (res.ok) toast.show(text, { variant: "success" });
      else toast.error(text);
      void queryClient.invalidateQueries({ queryKey: ["taseo", "env", "status"] });
      void queryClient.invalidateQueries({ queryKey: ["taseo", "agents", "overview"] });
    },
    onError(err) {
      toast.error(err instanceof Error ? err.message : String(err));
    },
  });

  const refreshMutation = useMutation({
    mutationFn: () => runRefresh({}),
    onSuccess(res) {
      const text = translateServerMsg(t, res.msgCode, res.msgParams, res.message);
      if (res.ok) toast.show(text, { variant: "success" });
      else toast.error(text);
    },
  });

  const upgradePaseoMutation = useMutation({
    mutationFn: () => runStartJob({ kind: "upgrade_paseo", targetId: "paseo" }),
    onSuccess(res) {
      setConfirmAction(null);
      const text = translateServerMsg(t, res.msgCode, res.msgParams, res.message);
      if (res.ok && res.jobId) {
        toast.show(text, { variant: "info" });
        void queryClient.invalidateQueries({ queryKey: ["taseo", "jobs", "list"] });
        openScreen({ screenId: "logs", params: { source: "job", jobId: res.jobId } });
      } else {
        toast.error(text);
      }
    },
    onError(err) {
      toast.error(err instanceof Error ? err.message : String(err));
    },
  });

  const restartMutation = useMutation({
    mutationFn: () => runRestart({}),
    onSuccess(res) {
      setConfirmAction(null);
      const text = translateServerMsg(t, res.msgCode, res.msgParams, res.message);
      if (res.ok) toast.show(text, { variant: "info" });
      else toast.error(text);
    },
    onError(err) {
      toast.error(err instanceof Error ? err.message : String(err));
    },
  });

  const hostUiMutation = useMutation({
    mutationFn: (target: "env_manager" | "storage_settings") => runOpenHostUi({ target }),
    onSuccess(res) {
      const text = translateServerMsg(t, res.msgCode, res.msgParams, res.message);
      if (res.ok) toast.show(text || t("env.openingHostUi"), { variant: "info" });
      else toast.error(text);
    },
    onError(err) {
      toast.error(err instanceof Error ? err.message : String(err));
    },
  });

  const fontSizeBase = theme.fontSize?.base ?? 14;
  const fontSizeSm = theme.fontSize?.sm ?? 12;

  if (envQuery.isLoading && !envQuery.data) {
    return (
      <View style={{ paddingVertical: 40 }}>
        <Loading />
      </View>
    );
  }

  const env = envQuery.data;

  return (
    <View style={{ gap: 16 }}>
      {/* Current Environment Summary Card + Android Multi-Env Manager Entry */}
      <View
        style={{
          backgroundColor: theme.colors.surface1,
          borderColor: theme.colors.border,
          borderWidth: 1,
          borderRadius: 12,
          padding: 14,
          gap: 10,
        }}
      >
        <View style={{ flexDirection: "row", alignItems: "center", justifyContent: "space-between", gap: 8 }}>
          <View style={{ flex: 1, minWidth: 0, gap: 2 }}>
            <Text
              numberOfLines={1}
              style={{ color: theme.colors.foreground, fontSize: fontSizeBase + 1, fontWeight: "700" }}
            >
              {env?.envName ?? "Taseo"}
            </Text>
            <Text
              numberOfLines={1}
              style={{ color: theme.colors.foregroundMuted, fontSize: fontSizeSm }}
            >
              {env ? `${env.debianVersion} · id: ${env.envId}` : t("common.loading")}
            </Text>
          </View>
          <StatusPill
            theme={theme}
            label={env?.hostStorageMode === "off" && !env?.rescueTargetEnvId ? t("env.isolatedBadge") : t("status.active")}
            tone={env?.hostStorageMode === "full" ? "danger" : env?.hostStorageMode === "scoped" ? "warning" : "success"}
          />
        </View>

        {env && (env.hostStorageMode !== "off" || env.rescueTargetEnvId) ? (
          <View style={{ flexDirection: "row", flexWrap: "wrap", gap: 6 }}>
            {env.hostStorageMode === "scoped" ? (
              <StatusPill theme={theme} label={t("env.storageScopedBadge")} tone="warning" />
            ) : null}
            {env.hostStorageMode === "full" ? (
              <StatusPill theme={theme} label={t("env.storageFullBadge")} tone="danger" />
            ) : null}
            {env.rescueTargetEnvId ? (
              <StatusPill
                theme={theme}
                label={t("env.mountedEnvBadge", { id: env.rescueTargetEnvId })}
                tone="accent"
              />
            ) : null}
          </View>
        ) : null}

        <View style={{ flexDirection: "row", flexWrap: "wrap", gap: 8 }}>
          <ActionButton
            theme={theme}
            variant="primary"
            compact
            icon="Layers"
            label={t("env.manageMultiEnvBtn")}
            disabled={hostUiMutation.isPending}
            onPress={() => hostUiMutation.mutate("env_manager")}
          />
          <ActionButton
            theme={theme}
            compact
            icon="FolderOpen"
            label={t("env.mountSettingsBtn")}
            disabled={hostUiMutation.isPending}
            onPress={() => hostUiMutation.mutate("storage_settings")}
          />
        </View>
      </View>

      <SettingsSection title={t("env.storageSection")}>
        <SettingsCard>
          <SettingsRow
            label={t("env.rootfsSizeLabel")}
            hint={
              env
                ? env.rootfsSizeMb > 0
                  ? formatStorageMb(env.rootfsSizeMb)
                  : t("env.measuringHint")
                : t("common.loading")
            }
          />
          <SettingsRow
            label={t("env.freeDiskLabel")}
            hint={env ? formatStorageMb(env.diskAvailableMb) : t("common.loading")}
          />
          <SettingsRow label={t("env.osLabel")} hint={env?.debianVersion ?? t("common.loading")} />
          <SettingsRow
            label={t("env.nodeLabel")}
            hint={env ? `${env.nodeVersion} / npm ${env.npmVersion}` : t("common.loading")}
          />
          <SettingsRow
            label={t("env.daemonLabel")}
            hint={env ? t("env.daemonHint", { paseo: env.paseoVersion, plugin: env.pluginVersion }) : t("common.loading")}
          />
          <SettingsRow
            label={t("env.procsLabel")}
            hint={env ? t("env.procsHint", { count: env.processCount, dir: env.workspaceDir }) : t("common.loading")}
          />
        </SettingsCard>
      </SettingsSection>

      <SettingsSection title={t("env.maintenanceSection")}>
        <SettingsCard>
          <SettingsAction
            label={t("env.cleanCacheLabel")}
            hint={t("env.cleanCacheHint")}
            actionLabel={cleanMutation.isPending ? t("common.cleaning") : t("common.clean")}
            disabled={cleanMutation.isPending}
            onPress={() => cleanMutation.mutate()}
          />
          <SettingsAction
            label={t("env.refreshAllLabel")}
            hint={t("env.refreshAllHint")}
            actionLabel={refreshMutation.isPending ? t("common.refreshing") : t("common.refresh")}
            disabled={refreshMutation.isPending}
            onPress={() => refreshMutation.mutate()}
          />
          <Pressable
            accessibilityRole="button"
            onPress={() => openScreen({ screenId: "logs", params: { source: "env" } })}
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
                {t("env.viewLogsLabel")}
              </Text>
              <Text
                numberOfLines={1}
                style={{ color: theme.colors.foregroundMuted, fontSize: fontSizeSm }}
              >
                {t("env.viewLogsHint")}
              </Text>
            </View>
            <Icon name={chevronIcon} size={18} color={theme.colors.foregroundMuted} />
          </Pressable>
          <SettingsAction
            label={t("env.upgradePaseoLabel")}
            hint={t("env.upgradePaseoHint")}
            actionLabel={t("common.upgrade")}
            disabled={Boolean(env?.activeJob)}
            onPress={() => setConfirmAction(confirmAction === "upgrade-paseo" ? null : "upgrade-paseo")}
          />
          <SettingsAction
            label={t("env.restartEngineLabel")}
            hint={t("env.restartEngineHint")}
            actionLabel={t("common.restart")}
            disabled={Boolean(env?.activeJob)}
            onPress={() => setConfirmAction(confirmAction === "restart" ? null : "restart")}
          />
        </SettingsCard>
      </SettingsSection>

      {confirmAction === "upgrade-paseo" ? (
        <InlineConfirmBox
          theme={theme}
          danger={false}
          title={t("env.upgradeConfirmTitle")}
          description={t("env.upgradeConfirmDesc")}
          confirmLabel={t("env.startUpgrade")}
          busy={upgradePaseoMutation.isPending}
          onConfirm={() => upgradePaseoMutation.mutate()}
          onCancel={() => setConfirmAction(null)}
        />
      ) : null}

      {confirmAction === "restart" ? (
        <InlineConfirmBox
          theme={theme}
          danger={false}
          title={t("env.restartConfirmTitle")}
          description={t("env.restartConfirmDesc")}
          confirmLabel={t("env.confirmRestart")}
          busy={restartMutation.isPending}
          onConfirm={() => restartMutation.mutate()}
          onCancel={() => setConfirmAction(null)}
        />
      ) : null}
    </View>
  );
}
