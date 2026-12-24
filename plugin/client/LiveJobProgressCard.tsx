import { useTranslation } from "@getpaseo/plugin/client";
import { Icon, ScrollView } from "@getpaseo/plugin/client/ui";
import { useEffect, useRef, useState } from "react";
import { ActivityIndicator, type ScrollView as NativeScrollView, Text, View } from "react-native";
import type { JobKind, JobSummary } from "../shared/contracts";
import { isRtlLocale, taseoMessages } from "./locales";
import {
  ActionButton,
  localizedJobDetail,
  localizedJobEta,
  localizedJobPhase,
  localizedJobStep,
  localizedJobTarget,
  StatusPill,
  type TaseoTranslator,
  type Theme,
} from "./ui-helpers";

function jobActionTitle(
  kind: JobKind,
  targetLabel: string,
  running: boolean,
  t: TaseoTranslator,
): string {
  if (!running) {
    if (kind === "uninstall") return t("jobs.uninstallTitle", { target: targetLabel });
    if (kind === "reinstall") return t("jobs.reinstallTitle", { target: targetLabel });
    if (kind === "upgrade_paseo") return t("jobs.upgradeTitle", { target: targetLabel });
    return t("jobs.installTitle", { target: targetLabel });
  }
  if (kind === "uninstall") return t("jobs.uninstallingTitle", { target: targetLabel });
  if (kind === "reinstall") return t("jobs.reinstallingTitle", { target: targetLabel });
  if (kind === "upgrade_paseo") return t("jobs.upgradingTitle", { target: targetLabel });
  return t("jobs.installingTitle", { target: targetLabel });
}

export function formatElapsedClock(startedAt: string, finishedAt: string | null, nowMs: number): string {
  const startMs = Date.parse(startedAt);
  if (!Number.isFinite(startMs)) return "00:00";
  const endMs = finishedAt ? Date.parse(finishedAt) : nowMs;
  const secs = Math.max(0, Math.floor(((Number.isFinite(endMs) ? endMs : nowMs) - startMs) / 1000));
  const m = Math.floor(secs / 60);
  const s = secs % 60;
  return `${String(m).padStart(2, "0")}:${String(s).padStart(2, "0")}`;
}

export function isJobRunning(job: JobSummary | null | undefined): boolean {
  if (!job) return false;
  return job.status === "queued" || job.status === "running" || job.status === "verifying";
}

export function LiveJobProgressCard({
  theme,
  job,
  lines,
  compact = false,
  cancelling = false,
  onOpenLogs,
  onOpenDetail,
  onCancel,
}: {
  theme: Theme;
  job: JobSummary;
  lines: string[];
  compact?: boolean;
  cancelling?: boolean;
  onOpenLogs?: () => void;
  onOpenDetail?: () => void;
  onCancel?: () => void;
}) {
  const { t, locale } = useTranslation(taseoMessages);
  const rtl = isRtlLocale(locale);
  const running = isJobRunning(job);
  const [nowMs, setNowMs] = useState(() => Date.now());
  const logScrollRef = useRef<NativeScrollView | null>(null);

  useEffect(() => {
    if (!running) return;
    setNowMs(Date.now());
    const id = setInterval(() => {
      setNowMs(Date.now());
    }, 1000);
    return () => clearInterval(id);
  }, [running, job.id]);

  const displayLines = lines.length > 0 ? lines : job.recentLogs;

  useEffect(() => {
    if (!compact && logScrollRef.current && displayLines.length > 0) {
      logScrollRef.current.scrollToEnd({ animated: false });
    }
  }, [compact, displayLines.length]);

  const elapsed = formatElapsedClock(job.startedAt, job.finishedAt, nowMs);
  const pct = Math.max(0, Math.min(100, Math.round(job.progressPercent)));
  const activeStepIdx = job.steps.findIndex((s) => s.status === "active" || s.status === "error");
  const doneStepsCount = job.steps.filter((s) => s.status === "done").length;
  const currentStepNum =
    job.steps.length === 0
      ? 0
      : activeStepIdx >= 0
        ? activeStepIdx + 1
        : doneStepsCount === job.steps.length
          ? job.steps.length
          : Math.min(doneStepsCount + 1, job.steps.length);

  const fontSizeBase = theme.fontSize?.base ?? 14;
  const fontSizeSm = theme.fontSize?.sm ?? 12;
  const fontSizeCode = theme.fontSize?.code ?? 11;

  const borderColor =
    job.status === "succeeded"
      ? theme.colors.statusSuccess
      : job.status === "failed"
        ? theme.colors.statusDanger
        : job.status === "cancelled"
          ? theme.colors.statusWarning ?? theme.colors.border
          : theme.colors.accent;

  const barColor =
    job.status === "succeeded"
      ? theme.colors.statusSuccess
      : job.status === "failed"
        ? theme.colors.statusDanger
        : theme.colors.accent;

  const pillLabel =
    job.status === "succeeded"
      ? t("status.completed")
      : job.status === "failed"
        ? t("status.failed")
        : job.status === "cancelled"
          ? t("status.cancelled")
          : t("jobs.elapsed", { time: elapsed });

  const pillTone =
    job.status === "succeeded"
      ? "success"
      : job.status === "failed"
        ? "danger"
        : job.status === "cancelled"
          ? "warning"
          : "accent";

  return (
    <View
      style={{
        backgroundColor: theme.colors.surface1,
        borderColor,
        borderWidth: 1,
        borderRadius: 12,
        padding: compact ? 12 : 14,
        gap: compact ? 8 : 11,
      }}
    >
      {/* Title + Live Spinner + Elapsed Clock */}
      <View
        style={{
          flexDirection: "row",
          alignItems: "center",
          justifyContent: "space-between",
          gap: 8,
        }}
      >
        <View style={{ flexDirection: "row", alignItems: "center", gap: 8, flex: 1, minWidth: 0 }}>
          {running ? (
            <ActivityIndicator size="small" color={theme.colors.accent} />
          ) : job.status === "succeeded" ? (
            <Icon name="CheckCircle2" size={18} color={theme.colors.statusSuccess} />
          ) : job.status === "failed" ? (
            <Icon name="XCircle" size={18} color={theme.colors.statusDanger} />
          ) : (
            <Icon name="CircleSlash" size={18} color={theme.colors.foregroundMuted} />
          )}
          <Text
            numberOfLines={1}
            style={{
              color: theme.colors.foreground,
              fontSize: fontSizeBase,
              fontWeight: "600",
              flex: 1,
            }}
          >
            {jobActionTitle(job.kind, localizedJobTarget(job, t), running, t)}
          </Text>
        </View>
        <StatusPill theme={theme} label={pillLabel} tone={pillTone} />
      </View>

      {/* Progress Bar + Step Summary */}
      <View style={{ gap: 5 }}>
        <View
          style={{
            flexDirection: "row",
            justifyContent: "space-between",
            alignItems: "center",
            gap: 8,
          }}
        >
          <Text
            numberOfLines={1}
            style={{
              color: theme.colors.foreground,
              fontSize: fontSizeSm,
              fontWeight: "500",
              flex: 1,
            }}
          >
            {job.steps.length > 0 && running
              ? t("jobs.stepProgress", {
                  cur: currentStepNum,
                  total: job.steps.length,
                  phase: localizedJobPhase(job, t),
                })
              : localizedJobPhase(job, t)}
          </Text>
          <Text
            style={{
              color: theme.colors.foregroundMuted,
              fontSize: fontSizeSm,
              fontWeight: "600",
            }}
          >
            {pct}%
          </Text>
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
              width: `${pct}%`,
              borderRadius: 999,
              backgroundColor: barColor,
            }}
          />
        </View>

        {localizedJobDetail(job, t) || localizedJobEta(job, t) ? (
          <Text
            numberOfLines={2}
            style={{
              color: theme.colors.foregroundMuted,
              fontSize: fontSizeSm - 1,
              lineHeight: 16,
            }}
          >
            {[localizedJobDetail(job, t), running ? localizedJobEta(job, t) : null]
              .filter(Boolean)
              .join(" · ")}
          </Text>
        ) : null}
      </View>

      {/* Step Checklist (full mode) */}
      {!compact && job.steps.length > 0 ? (
        <View
          style={{
            backgroundColor: theme.colors.surface0,
            borderColor: theme.colors.border,
            borderWidth: 1,
            borderRadius: 9,
            paddingHorizontal: 10,
            paddingVertical: 8,
            gap: 6,
          }}
        >
          {job.steps.map((step, idx) => {
            const iconName =
              step.status === "done"
                ? "CheckCircle2"
                : step.status === "active"
                  ? "Loader"
                  : step.status === "error"
                    ? "XCircle"
                    : "Circle";
            const iconColor =
              step.status === "done"
                ? theme.colors.statusSuccess
                : step.status === "active"
                  ? theme.colors.accent
                  : step.status === "error"
                    ? theme.colors.statusDanger
                    : theme.colors.foregroundMuted;
            return (
              <View
                key={step.id}
                style={{ flexDirection: "row", alignItems: "center", gap: 8 }}
              >
                <Icon name={iconName} size={14} color={iconColor} />
                <Text
                  style={{
                    color:
                      step.status === "active"
                        ? theme.colors.foreground
                        : step.status === "error"
                          ? theme.colors.statusDanger
                          : theme.colors.foregroundMuted,
                    fontSize: fontSizeSm,
                    fontWeight: step.status === "active" ? "600" : "400",
                    flex: 1,
                  }}
                >
                  {idx + 1}. {localizedJobStep(job.kind, step.id, step.label, t)}
                </Text>
              </View>
            );
          })}
        </View>
      ) : null}

      {/* Inline Live Terminal Output Console */}
      {displayLines.length > 0 ? (
        <View
          style={{
            backgroundColor: theme.colors.surface0,
            borderColor: theme.colors.border,
            borderWidth: 1,
            borderRadius: 9,
            overflow: "hidden",
          }}
        >
          <View
            style={{
              flexDirection: "row",
              justifyContent: "space-between",
              alignItems: "center",
              paddingHorizontal: 10,
              paddingVertical: 6,
              borderBottomWidth: 1,
              borderBottomColor: theme.colors.border,
            }}
          >
            <View style={{ flexDirection: "row", alignItems: "center", gap: 5 }}>
              <Icon name="Terminal" size={12} color={theme.colors.foregroundMuted} />
              <Text style={{ color: theme.colors.foregroundMuted, fontSize: fontSizeSm - 1 }}>
                {t("jobs.liveOutput")}
              </Text>
            </View>
            <Text style={{ color: theme.colors.foregroundMuted, fontSize: fontSizeSm - 1 }}>
              {t("jobs.linesCount", { count: Math.max(job.logCount, displayLines.length) })}
            </Text>
          </View>
          {compact ? (
            <View style={{ padding: 9 }}>
              <Text
                numberOfLines={3}
                style={{
                  color: theme.colors.foregroundMuted,
                  fontSize: fontSizeCode,
                  fontFamily: "monospace",
                  lineHeight: fontSizeCode + 4,
                }}
              >
                {displayLines.slice(-3).join("\n")}
              </Text>
            </View>
          ) : (
            <ScrollView
              ref={logScrollRef}
              nestedScrollEnabled
              style={{ maxHeight: 190 }}
              contentContainerStyle={{ padding: 10 }}
            >
              <Text
                selectable
                style={{
                  color: theme.colors.foregroundMuted,
                  fontSize: fontSizeCode,
                  fontFamily: "monospace",
                  lineHeight: fontSizeCode + 5,
                }}
              >
                {displayLines.slice(-40).join("\n")}
              </Text>
            </ScrollView>
          )}
        </View>
      ) : running ? (
        <View
          style={{
            backgroundColor: theme.colors.surface0,
            borderColor: theme.colors.border,
            borderWidth: 1,
            borderRadius: 9,
            padding: 10,
          }}
        >
          <Text
            style={{
              color: theme.colors.foregroundMuted,
              fontSize: fontSizeCode,
              fontFamily: "monospace",
            }}
          >
            {t("jobs.connectingOutput")}
          </Text>
        </View>
      ) : null}

      {/* Result Banner */}
      {!running && job.message ? (
        <Text style={{ color: theme.colors.statusSuccess, fontSize: fontSizeSm, lineHeight: 18 }}>
          {job.message}
        </Text>
      ) : null}
      {!running && job.error ? (
        <Text style={{ color: theme.colors.statusDanger, fontSize: fontSizeSm, lineHeight: 18 }}>
          {job.error}
        </Text>
      ) : null}

      {running ? (
        <Text style={{ color: theme.colors.foregroundMuted, fontSize: fontSizeSm - 1 }}>
          {t("jobs.bgHint")}
        </Text>
      ) : null}

      {onOpenLogs || onOpenDetail || (running && onCancel) ? (
        <View style={{ flexDirection: "row", flexWrap: "wrap", gap: 8 }}>
          {onOpenDetail ? (
            <ActionButton
              theme={theme}
              icon={rtl ? "ArrowLeft" : "ArrowRight"}
              label={t("jobs.openDetail")}
              onPress={onOpenDetail}
            />
          ) : null}
          {onOpenLogs ? (
            <ActionButton
              theme={theme}
              icon="Terminal"
              label={compact ? t("jobs.liveLogs") : t("jobs.fullLogs")}
              onPress={onOpenLogs}
            />
          ) : null}
          {running && onCancel ? (
            <ActionButton
              theme={theme}
              variant="danger"
              icon="Square"
              label={cancelling ? t("common.cancelling") : t("jobs.cancelTask")}
              disabled={cancelling}
              onPress={onCancel}
            />
          ) : null}
        </View>
      ) : null}
    </View>
  );
}
