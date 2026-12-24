import { type PluginHostProps, useTranslation } from "@getpaseo/plugin/client";
import { Icon } from "@getpaseo/plugin/client/ui";
import { useEffect, useRef, useState } from "react";
import { Animated, Easing, Pressable, type StyleProp, Text, View, type ViewStyle } from "react-native";
import type { JobKind, JobSummary, MsgParams, PaseoProviderStatus, SupportedAgentOverview } from "../shared/contracts";
import { type KeyLogoConfig, resolveLogoSvg } from "../shared/logos";
import { taseoMessages } from "./locales";

export type Theme = PluginHostProps["theme"];
export type Tone = "success" | "warning" | "danger" | "accent" | "muted";
export type TaseoTranslator = ReturnType<typeof useTranslation<typeof taseoMessages.resources.en>>["t"];

export function toneColor(theme: Theme, tone: Tone): string {
  switch (tone) {
    case "success":
      return theme.colors.statusSuccess;
    case "warning":
      return theme.colors.statusWarning ?? theme.colors.accent;
    case "danger":
      return theme.colors.statusDanger;
    case "accent":
      return theme.colors.accent;
    default:
      return theme.colors.foregroundMuted;
  }
}

/**
 * Lightweight pure-RN entrance animation for screen mounts and tab switches.
 * Releases the animated compositing layer once settled so tall ScrollViews inside Android
 * Chromium WebView never hit GPU texture-height tile smearing during scrolling.
 */
export function FadeSlideView({
  children,
  style,
  offsetY = 6,
  durationMs = 160,
}: {
  children: React.ReactNode;
  style?: StyleProp<ViewStyle>;
  offsetY?: number;
  durationMs?: number;
}) {
  const opacity = useRef(new Animated.Value(0.05)).current;
  const translateY = useRef(new Animated.Value(offsetY)).current;
  const [settled, setSettled] = useState(false);

  useEffect(() => {
    setSettled(false);
    opacity.setValue(0.05);
    translateY.setValue(offsetY);
    const anim = Animated.parallel([
      Animated.timing(opacity, {
        toValue: 1,
        duration: durationMs,
        easing: Easing.out(Easing.cubic),
        useNativeDriver: false,
      }),
      Animated.timing(translateY, {
        toValue: 0,
        duration: durationMs,
        easing: Easing.out(Easing.cubic),
        useNativeDriver: false,
      }),
    ]);
    anim.start(({ finished }) => {
      if (finished) setSettled(true);
    });
    const fallbackTimer = setTimeout(() => setSettled(true), durationMs + 120);
    return () => {
      clearTimeout(fallbackTimer);
      anim.stop();
    };
  }, [opacity, translateY, offsetY, durationMs]);

  return (
    <Animated.View
      style={
        offsetY === 0 || settled
          ? [style, { opacity }]
          : [
              style,
              {
                opacity,
                transform: [{ translateY }],
              },
            ]
      }
    >
      {children}
    </Animated.View>
  );
}

export function ProviderLogoBadge({
  logo,
  size = 36,
  theme,
  highlighted = false,
}: {
  logo: KeyLogoConfig;
  size?: number;
  theme: Theme;
  highlighted?: boolean;
}) {
  const svg = resolveLogoSvg(logo);
  const radius = Math.round(size * 0.26);
  return (
    <View
      style={{
        width: size,
        height: size,
        borderRadius: radius,
        alignItems: "center",
        justifyContent: "center",
        backgroundColor: theme.colors.surface2,
        borderWidth: highlighted ? 2 : 1,
        borderColor: highlighted ? theme.colors.accent : theme.colors.border,
        flexShrink: 0,
      }}
    >
      <Icon icon={{ svg }} size={size - 4} />
    </View>
  );
}

export function localizedAgentDesc(id: string, fallback: string, t: TaseoTranslator): string {
  if (id === "pi") return t("catalog.piDesc");
  if (id === "codex") return t("catalog.codexDesc");
  if (id === "opencode") return t("catalog.opencodeDesc");
  if (id === "omp") return t("catalog.ompDesc");
  return fallback;
}

export function localizedAgentMethod(id: string, fallback: string, t: TaseoTranslator): string {
  if (id === "pi") return t("catalog.piMethod");
  if (id === "codex") return t("catalog.codexMethod");
  if (id === "opencode") return t("catalog.opencodeMethod");
  if (id === "omp") return t("catalog.ompMethod");
  return fallback;
}

export function localizedAgentUpdate(id: string, fallback: string, t: TaseoTranslator): string {
  if (id === "pi") return t("catalog.piUpdate");
  if (id === "codex") return t("catalog.codexUpdate");
  if (id === "opencode") return t("catalog.opencodeUpdate");
  if (id === "omp") return t("catalog.ompUpdate");
  return fallback;
}

export function localizedLogoLabel(id: string, fallback: string, t: TaseoTranslator): string {
  if (id === "gateway") return t("catalog.logoGateway");
  if (id === "qwen") return t("catalog.logoQwen");
  if (id === "zhipu") return t("catalog.logoZhipu");
  if (id === "volcengine") return t("catalog.logoVolcengine");
  if (id === "siliconflow") return t("catalog.logoSiliconflow");
  return fallback;
}

/**
 * Translates structured server messages (`msgCode` + `msgParams`) into all 9 locales,
 * falling back cleanly to the server's English message if an unrecognized code appears.
 */
export function translateServerMsg(
  t: TaseoTranslator,
  msgCode?: string | null,
  msgParams?: MsgParams | null,
  fallback?: string | null,
): string {
  if (msgCode && msgCode.startsWith("server.")) {
    try {
      const translated = (t as unknown as (key: string, params?: Record<string, string | number>) => string)(
        msgCode,
        msgParams ?? undefined,
      );
      if (translated && translated !== msgCode) return translated;
    } catch {
      // fall back to raw message
    }
  }
  return fallback ?? "";
}

export function localizedJobTarget(job: Pick<JobSummary, "targetId" | "targetLabel">, t: TaseoTranslator): string {
  if (job.targetId === "paseo") return t("server.paseoEngine");
  return job.targetLabel;
}

export function localizedJobStep(kind: JobKind, stepId: string, fallback: string, t: TaseoTranslator): string {
  if (kind === "uninstall") {
    if (stepId === "stop") return t("server.stepStopUninstall");
    if (stepId === "sync") return t("server.stepSyncPaseo");
  } else if (kind === "upgrade_paseo") {
    if (stepId === "preflight") return t("server.stepPreflightNet");
    if (stepId === "download") return t("server.stepUpgradePaseo");
    if (stepId === "verify") return t("server.stepVerifyUpgrade");
  } else {
    if (stepId === "preflight") return t("server.stepPreflightEnv");
    if (stepId === "download") return t("server.stepDownloadInstall");
    if (stepId === "verify") return t("server.stepVerifyBinary");
    if (stepId === "sync") return t("server.stepSyncEngine");
  }
  return fallback;
}

export function localizedJobPhase(job: JobSummary, t: TaseoTranslator): string {
  if (job.status === "succeeded") return t("status.completed");
  if (job.status === "failed") return t("status.failed");
  if (job.status === "cancelled") return t("status.cancelled");
  const activeStep = job.steps.find((s) => s.status === "active");
  if (activeStep) return localizedJobStep(job.kind, activeStep.id, activeStep.label, t);
  if (job.kind === "uninstall") return t("server.stepStopUninstall");
  if (job.kind === "upgrade_paseo") return t("server.stepPreflightNet");
  return t("server.stepPreflightEnv");
}

export function localizedJobEta(job: Pick<JobSummary, "kind" | "targetId" | "estimatedHint">, t: TaseoTranslator): string | null {
  if (job.kind === "uninstall") return t("server.etaUninstall");
  if (job.kind === "upgrade_paseo") return t("server.etaUpgrade");
  if (job.targetId === "pi") return t("server.etaPi");
  if (job.targetId === "codex") return t("server.etaCodex");
  if (job.targetId === "opencode") return t("server.etaOpencode");
  if (job.targetId === "omp") return t("server.etaOmp");
  return job.estimatedHint ? t("server.etaDefault") : null;
}

export function localizedJobDetail(job: JobSummary, t: TaseoTranslator): string | null {
  if (job.detailCode) {
    return translateServerMsg(t, job.detailCode, job.detailParams, job.activityDetail);
  }
  return job.activityDetail;
}

export function localizedJobResult(job: JobSummary, t: TaseoTranslator): string | null {
  const raw = job.status === "succeeded" ? job.message : job.error;
  if (job.resultCode) {
    return translateServerMsg(t, job.resultCode, job.resultParams, raw);
  }
  return raw;
}

export function deriveSupportedBadge(
  agent: SupportedAgentOverview,
  t: TaseoTranslator,
): {
  label: string;
  tone: Tone;
  subtitle: string;
} {
  if (
    agent.activeJob &&
    (agent.activeJob.status === "queued" ||
      agent.activeJob.status === "running" ||
      agent.activeJob.status === "verifying")
  ) {
    const pct = Math.round(agent.activeJob.progressPercent ?? 0);
    const phaseText = localizedJobPhase(agent.activeJob, t);
    const detailText = localizedJobDetail(agent.activeJob, t);
    return {
      label: `${phaseText || t("status.processing")} ${pct}%`,
      tone: "accent",
      subtitle:
        detailText ||
        agent.activeJob.recentLogs[agent.activeJob.recentLogs.length - 1] ||
        phaseText,
    };
  }
  if (!agent.binaryFound) {
    return {
      label: t("status.notInstalled"),
      tone: "muted",
      subtitle: localizedAgentDesc(agent.id, agent.shortDescription, t),
    };
  }
  const versionText = agent.installedVersion ?? t("status.active");
  if (!agent.paseoEnabled) {
    return {
      label: t("status.installedDisabled"),
      tone: "muted",
      subtitle: t("agents.tapToEnable", { version: versionText }),
    };
  }
  if (agent.paseoStatus === "loading") {
    return {
      label: t("status.checking"),
      tone: "accent",
      subtitle: t("agents.paseoChecking", { version: versionText }),
    };
  }
  if (agent.paseoStatus === "ready") {
    const detailPart =
      agent.modelCount > 0
        ? t("agents.modelsCount", { count: agent.modelCount })
        : agent.configuredEnvKeys.length > 0
          ? t("agents.configuredKeys", { keys: agent.configuredEnvKeys.join(", ") })
          : t("agents.runningNormally");
    return {
      label: t("status.ready"),
      tone: "success",
      subtitle: `${agent.installedVersion ? `${agent.installedVersion} · ` : ""}${detailPart}`,
    };
  }
  if (agent.paseoStatus === "error") {
    return {
      label: t("status.error"),
      tone: "danger",
      subtitle: agent.paseoError ?? t("agents.paseoProbeError"),
    };
  }
  if (agent.configuredEnvKeys.length === 0) {
    return {
      label: t("status.needsKey"),
      tone: "warning",
      subtitle: t("agents.noEnvKey", { version: versionText }),
    };
  }
  return {
    label: t("status.needsRefresh"),
    tone: "warning",
    subtitle: agent.paseoError ?? t("agents.envConfiguredRefresh"),
  };
}

export function deriveOtherBadge(
  status: PaseoProviderStatus,
  enabled: boolean,
  t: TaseoTranslator,
): {
  label: string;
  tone: Tone;
} {
  if (!enabled) return { label: t("status.disabled"), tone: "muted" };
  if (status === "ready") return { label: t("status.ready"), tone: "success" };
  if (status === "loading") return { label: t("status.checking"), tone: "accent" };
  if (status === "error") return { label: t("status.error"), tone: "danger" };
  return { label: t("status.unavailable"), tone: "muted" };
}

export function StatusPill({
  theme,
  label,
  tone,
}: {
  theme: Theme;
  label: string;
  tone: Tone;
}) {
  const color = toneColor(theme, tone);
  const fontSizeSm = theme.fontSize?.sm ?? 12;
  return (
    <View
      style={{
        flexDirection: "row",
        alignItems: "center",
        gap: 5,
        backgroundColor: theme.colors.surface2,
        borderColor: tone === "muted" ? theme.colors.border : color,
        borderWidth: 1,
        paddingHorizontal: 8,
        paddingVertical: 3,
        borderRadius: 999,
      }}
    >
      <View
        style={{
          width: 6,
          height: 6,
          borderRadius: 999,
          backgroundColor: color,
        }}
      />
      <Text
        numberOfLines={1}
        style={{
          color: tone === "muted" ? theme.colors.foregroundMuted : theme.colors.foreground,
          fontSize: fontSizeSm - 1,
          fontWeight: "500",
        }}
      >
        {label}
      </Text>
    </View>
  );
}

export function ActionButton({
  theme,
  label,
  onPress,
  disabled,
  variant = "secondary",
  icon,
  compact = false,
}: {
  theme: Theme;
  label: string;
  onPress: () => void;
  disabled?: boolean;
  variant?: "primary" | "secondary" | "danger";
  icon?: string;
  compact?: boolean;
}) {
  const fontSizeBase = theme.fontSize?.base ?? 14;
  const fontSizeSm = theme.fontSize?.sm ?? 12;
  const bg = variant === "primary" ? theme.colors.accent : theme.colors.surface2;
  const borderColor =
    variant === "danger"
      ? theme.colors.statusDanger
      : variant === "primary"
        ? theme.colors.accent
        : theme.colors.border;
  const textColor =
    variant === "danger"
      ? theme.colors.statusDanger
      : variant === "primary"
        ? theme.colors.accentForeground
        : theme.colors.foreground;

  return (
    <Pressable
      accessibilityRole="button"
      disabled={disabled}
      onPress={onPress}
      style={{
        flexDirection: "row",
        alignItems: "center",
        justifyContent: "center",
        flexShrink: 0,
        gap: 5,
        minHeight: compact ? 36 : 40,
        paddingHorizontal: compact ? 11 : 14,
        paddingVertical: compact ? 6 : 8,
        borderRadius: 10,
        backgroundColor: bg,
        borderColor,
        borderWidth: 1,
        opacity: disabled ? 0.48 : 1,
      }}
    >
      {icon ? <Icon name={icon} size={compact ? 14 : 15} color={textColor} /> : null}
      <Text
        numberOfLines={1}
        style={{
          color: textColor,
          fontSize: compact ? fontSizeSm + 1 : fontSizeBase,
          fontWeight: variant === "primary" ? "600" : "500",
        }}
      >
        {label}
      </Text>
    </Pressable>
  );
}

export function InlineNotice({
  theme,
  tone,
  title,
  message,
  actionLabel,
  onAction,
}: {
  theme: Theme;
  tone: Tone;
  title?: string;
  message: string;
  actionLabel?: string;
  onAction?: () => void;
}) {
  const border = toneColor(theme, tone);
  const fontSizeSm = theme.fontSize?.sm ?? 12;
  const fontSizeBase = theme.fontSize?.base ?? 14;

  return (
    <View
      style={{
        backgroundColor: theme.colors.surface1,
        borderColor: border,
        borderWidth: 1,
        borderRadius: 12,
        padding: 12,
        gap: 6,
      }}
    >
      {title ? (
        <Text style={{ color: theme.colors.foreground, fontSize: fontSizeBase, fontWeight: "600" }}>
          {title}
        </Text>
      ) : null}
      <Text style={{ color: theme.colors.foregroundMuted, fontSize: fontSizeSm, lineHeight: 18 }}>
        {message}
      </Text>
      {actionLabel && onAction ? (
        <View style={{ marginTop: 4, alignSelf: "flex-start" }}>
          <ActionButton theme={theme} label={actionLabel} onPress={onAction} variant="secondary" />
        </View>
      ) : null}
    </View>
  );
}

export function InlineConfirmBox({
  theme,
  title,
  description,
  confirmLabel,
  cancelLabel,
  danger = true,
  busy = false,
  onConfirm,
  onCancel,
  extra,
}: {
  theme: Theme;
  title: string;
  description: string;
  confirmLabel: string;
  cancelLabel?: string;
  danger?: boolean;
  busy?: boolean;
  onConfirm: () => void;
  onCancel: () => void;
  extra?: React.ReactNode;
}) {
  const { t } = useTranslation(taseoMessages);
  const fontSizeSm = theme.fontSize?.sm ?? 12;
  const fontSizeBase = theme.fontSize?.base ?? 14;
  return (
    <View
      style={{
        backgroundColor: theme.colors.surface0,
        borderColor: danger ? theme.colors.statusDanger : theme.colors.accent,
        borderWidth: 1,
        borderRadius: 12,
        padding: 14,
        gap: 10,
      }}
    >
      <Text style={{ color: theme.colors.foreground, fontSize: fontSizeBase, fontWeight: "600" }}>
        {title}
      </Text>
      <Text style={{ color: theme.colors.foregroundMuted, fontSize: fontSizeSm, lineHeight: 18 }}>
        {description}
      </Text>
      {extra}
      <View style={{ flexDirection: "row", flexWrap: "wrap", gap: 8 }}>
        <Pressable
          accessibilityRole="button"
          disabled={busy}
          onPress={onConfirm}
          style={{
            minHeight: 40,
            paddingHorizontal: 14,
            paddingVertical: 8,
            borderRadius: 10,
            justifyContent: "center",
            backgroundColor: danger ? theme.colors.statusDanger : theme.colors.accent,
            opacity: busy ? 0.5 : 1,
          }}
        >
          <Text
            style={{
              color: danger ? "#FFFFFF" : theme.colors.accentForeground,
              fontSize: fontSizeBase,
              fontWeight: "600",
            }}
          >
            {busy ? t("common.working") : confirmLabel}
          </Text>
        </Pressable>
        <ActionButton
          theme={theme}
          label={cancelLabel ?? t("common.cancel")}
          onPress={onCancel}
          disabled={busy}
        />
      </View>
    </View>
  );
}

export function SelectableChip({
  theme,
  label,
  active,
  onPress,
  svgIcon,
}: {
  theme: Theme;
  label: string;
  active: boolean;
  onPress: () => void;
  svgIcon?: string;
}) {
  const fontSizeSm = theme.fontSize?.sm ?? 12;
  return (
    <Pressable
      accessibilityRole="button"
      onPress={onPress}
      style={{
        flexDirection: "row",
        alignItems: "center",
        gap: 6,
        minHeight: 34,
        paddingHorizontal: 11,
        paddingVertical: 6,
        borderRadius: 999,
        justifyContent: "center",
        backgroundColor: active ? theme.colors.accent : theme.colors.surface2,
        borderColor: active ? theme.colors.accent : theme.colors.border,
        borderWidth: 1,
      }}
    >
      {svgIcon ? <Icon icon={{ svg: svgIcon }} size={16} /> : null}
      <Text
        numberOfLines={1}
        style={{
          color: active ? theme.colors.accentForeground : theme.colors.foreground,
          fontSize: fontSizeSm,
          fontWeight: active ? "600" : "400",
        }}
      >
        {label}
      </Text>
    </Pressable>
  );
}
