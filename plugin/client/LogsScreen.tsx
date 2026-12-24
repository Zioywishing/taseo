import {
  type PluginScreenProps,
  useRpc,
  useSubscription,
  useTranslation,
} from "@getpaseo/plugin/client";
import {
  copyText,
  Loading,
  ScrollView,
  useToast,
} from "@getpaseo/plugin/client/ui";
import { useMutation, useQuery } from "@tanstack/react-query";
import { useEffect, useMemo, useRef, useState } from "react";
import { type ScrollView as NativeScrollView, Text, View } from "react-native";
import {
  cancelJobRpc,
  getJobRpc,
  getRecentLogsRpc,
  type JobSummary,
  streamJobSub,
} from "../shared/contracts";
import { formatElapsedClock, isJobRunning } from "./LiveJobProgressCard";
import { taseoMessages } from "./locales";
import {
  ActionButton,
  FadeSlideView,
  InlineNotice,
  localizedJobDetail,
  localizedJobPhase,
  localizedJobResult,
  localizedJobTarget,
  SelectableChip,
  StatusPill,
  translateServerMsg,
} from "./ui-helpers";

function JobStreamListener({
  jobId,
  onSnapshot,
  onLog,
  onStatus,
}: {
  jobId: string;
  onSnapshot: (job: JobSummary | undefined, logs: string[]) => void;
  onLog: (job: JobSummary | undefined, line: string) => void;
  onStatus: (job: JobSummary | undefined) => void;
}) {
  useSubscription(streamJobSub, { jobId }, (ev) => {
    if (ev.type === "snapshot") {
      onSnapshot(ev.job, ev.logs ?? []);
    } else if (ev.type === "log" && ev.line) {
      onLog(ev.job, ev.line);
    } else if (ev.type === "status" || ev.type === "done") {
      onStatus(ev.job);
    }
  });
  return null;
}

export function LogsScreen({ theme, layout, params }: PluginScreenProps) {
  const { t } = useTranslation(taseoMessages);
  const source = params.source === "job" && params.jobId ? "job" : "env";
  const jobId = params.jobId || "";
  const toast = useToast();

  const fetchEnvLogs = useRpc(getRecentLogsRpc);
  const fetchJob = useRpc(getJobRpc);
  const runCancelJob = useRpc(cancelJobRpc);

  const [onlyErrors, setOnlyErrors] = useState(false);
  const [autoScroll, setAutoScroll] = useState(true);
  const [liveJob, setLiveJob] = useState<JobSummary | null>(null);
  const [liveLines, setLiveLines] = useState<string[]>([]);
  const [nowMs, setNowMs] = useState(() => Date.now());
  const scrollRef = useRef<NativeScrollView | null>(null);

  const envLogsQuery = useQuery({
    queryKey: ["taseo", "env", "logs"],
    queryFn: () => fetchEnvLogs({ lines: 180 }),
    enabled: source === "env",
  });

  const jobInitQuery = useQuery({
    queryKey: ["taseo", "jobs", "get", jobId],
    queryFn: () => fetchJob({ jobId }),
    enabled: source === "job" && Boolean(jobId),
  });

  useEffect(() => {
    if (jobInitQuery.data?.found) {
      if (jobInitQuery.data.job) setLiveJob(jobInitQuery.data.job);
      setLiveLines((prev) => (prev.length > 0 ? prev : jobInitQuery.data!.logs));
    }
  }, [jobInitQuery.data]);

  const cancelMutation = useMutation({
    mutationFn: () => runCancelJob({ jobId }),
    onSuccess(res) {
      const text = translateServerMsg(t, res.msgCode, res.msgParams, res.message);
      if (res.ok) toast.show(text, { variant: "warning" });
      else toast.error(text);
    },
    onError(err) {
      toast.error(err instanceof Error ? err.message : String(err));
    },
  });

  const allLines = useMemo(() => {
    if (source === "job") return liveLines;
    return (envLogsQuery.data?.logs || "").split("\n").filter(Boolean);
  }, [source, liveLines, envLogsQuery.data]);

  const visibleLines = useMemo(() => {
    if (!onlyErrors) return allLines;
    return allLines.filter((l) => /error|fail|err!|exception|denied|enoent|enospc|timeout|失败|错误/i.test(l));
  }, [allLines, onlyErrors]);

  useEffect(() => {
    if (autoScroll && scrollRef.current) {
      scrollRef.current.scrollToEnd({ animated: false });
    }
  }, [visibleLines.length, autoScroll]);

  const isRunning = isJobRunning(liveJob);

  useEffect(() => {
    if (!isRunning) return;
    setNowMs(Date.now());
    const id = setInterval(() => setNowMs(Date.now()), 1000);
    return () => clearInterval(id);
  }, [isRunning, liveJob?.id]);

  const pad = layout.compact ? 14 : 22;
  const fontSizeSm = theme.fontSize?.sm ?? 12;
  const fontSizeCode = theme.fontSize?.code ?? 11;

  const handleCopy = async () => {
    const text = visibleLines.join("\n");
    if (!text) {
      toast.show(t("logs.noLogsToCopy"), { variant: "info" });
      return;
    }
    try {
      await copyText(text);
      toast.show(t("logs.copiedLogs"), { variant: "success" });
    } catch {
      toast.error(t("common.copyFailed"));
    }
  };

  return (
    <FadeSlideView style={{ flex: 1, backgroundColor: theme.colors.surface0 }}>
      {source === "job" && jobId ? (
        <JobStreamListener
          jobId={jobId}
          onSnapshot={(job, logs) => {
            if (job) setLiveJob(job);
            setLiveLines(logs);
          }}
          onLog={(job, line) => {
            if (job) setLiveJob(job);
            setLiveLines((prev) => [...prev.slice(-249), line]);
          }}
          onStatus={(job) => {
            if (job) setLiveJob(job);
          }}
        />
      ) : null}

      {/* Pinned top toolbar so filter/copy/cancel stay reachable while scrolling */}
      <View
        style={{
          paddingHorizontal: pad,
          paddingTop: 10,
          paddingBottom: 10,
          gap: 8,
          borderBottomWidth: 1,
          borderBottomColor: theme.colors.border,
          backgroundColor: theme.colors.surface0,
        }}
      >
        <View style={{ flexDirection: "row", flexWrap: "wrap", gap: 8, alignItems: "center" }}>
          <SelectableChip
            theme={theme}
            label={t("logs.allTab", { count: allLines.length })}
            active={!onlyErrors}
            onPress={() => setOnlyErrors(false)}
          />
          <SelectableChip
            theme={theme}
            label={t("logs.errorsOnly")}
            active={onlyErrors}
            onPress={() => setOnlyErrors(true)}
          />
          <SelectableChip
            theme={theme}
            label={autoScroll ? t("logs.autoScrollOn") : t("logs.autoScrollOff")}
            active={autoScroll}
            onPress={() => setAutoScroll((v) => !v)}
          />
        </View>

        <View style={{ flexDirection: "row", flexWrap: "wrap", gap: 8 }}>
          <ActionButton theme={theme} icon="Copy" label={t("logs.copyLogs")} onPress={() => void handleCopy()} />
          {source === "env" ? (
            <ActionButton
              theme={theme}
              icon="RefreshCw"
              label={envLogsQuery.isFetching ? t("common.refreshing") : t("common.refresh")}
              disabled={envLogsQuery.isFetching}
              onPress={() => void envLogsQuery.refetch()}
            />
          ) : null}
          {source === "job" && isRunning ? (
            <ActionButton
              theme={theme}
              variant="danger"
              icon="Square"
              label={cancelMutation.isPending ? t("common.cancelling") : t("jobs.cancelTask")}
              disabled={cancelMutation.isPending}
              onPress={() => cancelMutation.mutate()}
            />
          ) : null}
        </View>
      </View>

      <ScrollView
        ref={scrollRef}
        style={{ flex: 1, backgroundColor: theme.colors.surface0 }}
        contentContainerStyle={{ padding: pad, paddingBottom: 48, gap: 12, backgroundColor: theme.colors.surface0 }}
      >
        {source === "job" && liveJob ? (
          <View
            style={{
              backgroundColor: theme.colors.surface1,
              borderColor:
                liveJob.status === "succeeded"
                  ? theme.colors.statusSuccess
                  : liveJob.status === "failed"
                    ? theme.colors.statusDanger
                    : theme.colors.accent,
              borderWidth: 1,
              borderRadius: 12,
              padding: 12,
              gap: 8,
            }}
          >
            <View style={{ flexDirection: "row", alignItems: "center", justifyContent: "space-between", gap: 8 }}>
              <Text style={{ color: theme.colors.foreground, fontSize: theme.fontSize?.base ?? 14, fontWeight: "600", flex: 1 }}>
                {localizedJobTarget(liveJob, t)} · {localizedJobPhase(liveJob, t)}
              </Text>
              <StatusPill
                theme={theme}
                label={
                  liveJob.status === "succeeded"
                    ? `${t("status.completed")} (${formatElapsedClock(liveJob.startedAt, liveJob.finishedAt, nowMs)})`
                    : liveJob.status === "failed"
                      ? t("status.failed")
                      : liveJob.status === "cancelled"
                        ? t("status.cancelled")
                        : `${t("status.running")} ${formatElapsedClock(liveJob.startedAt, liveJob.finishedAt, nowMs)}`
                }
                tone={
                  liveJob.status === "succeeded"
                    ? "success"
                    : liveJob.status === "failed"
                      ? "danger"
                      : liveJob.status === "cancelled"
                        ? "warning"
                        : "accent"
                }
              />
            </View>
            <View
              style={{
                height: 6,
                borderRadius: 999,
                backgroundColor: theme.colors.surface2,
                overflow: "hidden",
              }}
            >
              <View
                style={{
                  height: 6,
                  width: `${Math.max(0, Math.min(100, Math.round(liveJob.progressPercent)))}%`,
                  borderRadius: 999,
                  backgroundColor:
                    liveJob.status === "succeeded"
                      ? theme.colors.statusSuccess
                      : liveJob.status === "failed"
                        ? theme.colors.statusDanger
                        : theme.colors.accent,
                }}
              />
            </View>
            {localizedJobDetail(liveJob, t) ? (
              <Text style={{ color: theme.colors.foregroundMuted, fontSize: fontSizeSm }}>
                {localizedJobDetail(liveJob, t)} ({Math.round(liveJob.progressPercent)}%)
              </Text>
            ) : null}
            {liveJob.status === "succeeded" && localizedJobResult(liveJob, t) ? (
              <Text style={{ color: theme.colors.statusSuccess, fontSize: fontSizeSm }}>
                {localizedJobResult(liveJob, t)}
              </Text>
            ) : null}
            {liveJob.status !== "succeeded" && localizedJobResult(liveJob, t) ? (
              <Text style={{ color: theme.colors.statusDanger, fontSize: fontSizeSm }}>
                {localizedJobResult(liveJob, t)}
              </Text>
            ) : null}
          </View>
        ) : null}

        {source === "job" && jobInitQuery.data && !jobInitQuery.data.found ? (
          <InlineNotice
            theme={theme}
            tone="warning"
            title={t("logs.expiredTitle")}
            message={t("logs.expiredMsg")}
          />
        ) : null}

        {(source === "env" && envLogsQuery.isLoading) ||
        (source === "job" && jobInitQuery.isLoading && liveLines.length === 0) ? (
          <View style={{ paddingVertical: 32 }}>
            <Loading />
          </View>
        ) : visibleLines.length === 0 ? (
          <InlineNotice
            theme={theme}
            tone="muted"
            message={onlyErrors ? t("logs.noMatchingErrors") : t("logs.noLogsYet")}
          />
        ) : (
          <View
            style={{
              backgroundColor: theme.colors.surface1,
              borderColor: theme.colors.border,
              borderWidth: 1,
              borderRadius: 12,
              padding: 12,
            }}
          >
            <Text
              selectable
              style={{
                color: theme.colors.foregroundMuted,
                fontSize: fontSizeCode,
                lineHeight: fontSizeCode + 5,
                fontFamily: "monospace",
              }}
            >
              {visibleLines.join("\n")}
            </Text>
          </View>
        )}
      </ScrollView>
    </FadeSlideView>
  );
}
