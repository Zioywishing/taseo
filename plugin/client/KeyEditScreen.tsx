import { findSvgIconProblem } from "@getpaseo/plugin";
import { type PluginScreenProps, useRpc, useSettings, useTranslation } from "@getpaseo/plugin/client";
import {
  copyText,
  Icon,
  Loading,
  ScrollView,
  SettingsCard,
  SettingsInput,
  type SettingsInputHandle,
  SettingsRow,
  SettingsSection,
  SettingsSwitch,
  useToast,
} from "@getpaseo/plugin/client/ui";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useMemo, useRef, useState } from "react";
import { Pressable, Text, View } from "react-native";
import {
  type ApiKeyPresetTemplate,
  apiKeyProfilesSettings,
  deleteKeyRpc,
  fetchModelsRpc,
  type KeyPresetId,
  type KeyProfileMeta,
  listKeysRpc,
  type RemoteModelItem,
  saveKeyRpc,
  SUPPORTED_AGENT_IDS,
  type SupportedAgentId,
} from "../shared/contracts";
import {
  BADGE_COLOR_SWATCHES,
  type KeyLogoConfig,
  PRESET_LOGOS,
  type PresetLogoId,
  resolveLogoSvg,
} from "../shared/logos";
import { taseoMessages } from "./locales";
import {
  ActionButton,
  FadeSlideView,
  InlineConfirmBox,
  InlineNotice,
  localizedLogoLabel,
  ProviderLogoBadge,
  SelectableChip,
  translateServerMsg,
} from "./ui-helpers";

const AGENT_LABEL: Record<SupportedAgentId, string> = {
  pi: "Pi",
  codex: "Codex",
  opencode: "OpenCode",
  omp: "Oh My Pi",
};

const ENV_VAR_RE = /^[A-Z][A-Z0-9_]{1,63}$/;

type LogoMode = "preset" | "badge" | "svg";
type BadgeColorKey = "cobalt" | "emerald" | "amber" | "violet" | "coral" | "slate";

function parsePresetParam(raw: string | undefined): KeyPresetId | null {
  if (
    raw === "deepseek" ||
    raw === "openai" ||
    raw === "openrouter" ||
    raw === "opencode-go" ||
    raw === "custom"
  ) {
    return raw;
  }
  return null;
}

export function KeyEditScreen({ theme, layout, params, openScreen }: PluginScreenProps) {
  const { t } = useTranslation(taseoMessages);
  const isCreateMode = params.mode === "create" || !params.envVar;
  const editEnvVarParam = params.envVar || "";
  const presetParam = parsePresetParam(params.preset);

  const toast = useToast();
  const queryClient = useQueryClient();
  const profileSettings = useSettings(apiKeyProfilesSettings);

  const fetchKeys = useRpc(listKeysRpc);
  const runSave = useRpc(saveKeyRpc);
  const runDelete = useRpc(deleteKeyRpc);
  const runFetchModels = useRpc(fetchModelsRpc);

  const [preset, setPreset] = useState<KeyPresetId>(presetParam ?? (isCreateMode ? "deepseek" : "custom"));
  const [name, setName] = useState("");
  const [baseUrl, setBaseUrl] = useState("");
  const [apiKey, setApiKey] = useState("");
  const [envVar, setEnvVar] = useState("DEEPSEEK_API_KEY");
  const [baseUrlEnvVar, setBaseUrlEnvVar] = useState<string>("OPENAI_BASE_URL");
  const [writeBaseUrl, setWriteBaseUrl] = useState(false);
  const [showAdvancedEnv, setShowAdvancedEnv] = useState(false);
  const [selectedProviders, setSelectedProviders] = useState<SupportedAgentId[]>([
    "pi",
    "opencode",
    "omp",
  ]);

  // Logo selection state (17 preset icons / custom text badge / custom SVG)
  const [logoMode, setLogoMode] = useState<LogoMode>("preset");
  const [presetLogo, setPresetLogo] = useState<PresetLogoId>("deepseek");
  const [badgeText, setBadgeText] = useState("AI");
  const [badgeColor, setBadgeColor] = useState<string>(BADGE_COLOR_SWATCHES[0].hex);
  const [customSvg, setCustomSvg] = useState("");

  // Dynamic remote models state
  const [modelsResult, setModelsResult] = useState<{
    ok: boolean;
    message: string;
    resolvedUrl: string | null;
    totalCount: number;
    models: RemoteModelItem[];
  } | null>(null);
  const [modelFilter, setModelFilter] = useState("");
  const [showAllModels, setShowAllModels] = useState(false);
  const [confirmDelete, setConfirmDelete] = useState(false);

  const nameInputRef = useRef<SettingsInputHandle | null>(null);
  const urlInputRef = useRef<SettingsInputHandle | null>(null);
  const keyInputRef = useRef<SettingsInputHandle | null>(null);
  const envInputRef = useRef<SettingsInputHandle | null>(null);
  const urlEnvInputRef = useRef<SettingsInputHandle | null>(null);
  const initializedKeyRef = useRef<string>("");

  const keysQuery = useQuery({
    queryKey: ["taseo", "keys", "list"],
    queryFn: () => fetchKeys({}),
  });

  const presets = keysQuery.data?.presets ?? [];
  const existingEntry = useMemo(
    () =>
      !isCreateMode && editEnvVarParam
        ? (keysQuery.data?.entries.find((e) => e.envVar === editEnvVarParam) ?? null)
        : null,
    [isCreateMode, editEnvVarParam, keysQuery.data?.entries],
  );

  const applyPresetTemplate = (spec: ApiKeyPresetTemplate) => {
    setPreset(spec.preset);
    setName(spec.defaultName);
    nameInputRef.current?.replaceText(spec.defaultName);
    setBaseUrl(spec.defaultBaseUrl);
    urlInputRef.current?.replaceText(spec.defaultBaseUrl);
    setEnvVar(spec.defaultEnvVar);
    envInputRef.current?.replaceText(spec.defaultEnvVar);
    const nextUrlEnv = spec.defaultBaseUrlEnvVar ?? "OPENAI_BASE_URL";
    setBaseUrlEnvVar(nextUrlEnv);
    urlEnvInputRef.current?.replaceText(nextUrlEnv);
    setWriteBaseUrl(spec.preset === "custom");
    setSelectedProviders([...spec.recommendedProviders]);
    if (spec.defaultLogo.kind === "preset") {
      setLogoMode("preset");
      setPresetLogo(spec.defaultLogo.presetLogo);
    }
    setModelsResult(null);
  };

  useEffect(() => {
    if (!keysQuery.data) return;
    const initToken = `${isCreateMode ? "create" : "edit"}:${editEnvVarParam}:${presetParam ?? ""}`;
    if (initializedKeyRef.current === initToken) return;
    initializedKeyRef.current = initToken;

    if (!isCreateMode && existingEntry) {
      setPreset(existingEntry.preset);
      setName(existingEntry.name);
      nameInputRef.current?.replaceText(existingEntry.name);
      setBaseUrl(existingEntry.baseUrl);
      urlInputRef.current?.replaceText(existingEntry.baseUrl);
      setEnvVar(existingEntry.envVar);
      envInputRef.current?.replaceText(existingEntry.envVar);
      const urlEnv = existingEntry.baseUrlEnvVar ?? "OPENAI_BASE_URL";
      setBaseUrlEnvVar(urlEnv);
      urlEnvInputRef.current?.replaceText(urlEnv);
      setWriteBaseUrl(Boolean(existingEntry.liveBaseUrl));
      const validProviders = existingEntry.appliedProviders.filter((id): id is SupportedAgentId =>
        (SUPPORTED_AGENT_IDS as readonly string[]).includes(id),
      );
      setSelectedProviders(
        validProviders.length > 0 ? validProviders : existingEntry.recommendedProviders,
      );
      if (existingEntry.logo.kind === "preset") {
        setLogoMode("preset");
        setPresetLogo(existingEntry.logo.presetLogo);
      } else if (existingEntry.logo.kind === "badge") {
        setLogoMode("badge");
        setBadgeText(existingEntry.logo.text);
        setBadgeColor(existingEntry.logo.color);
      } else {
        setLogoMode("svg");
        setCustomSvg(existingEntry.logo.svg);
      }
      setApiKey("");
      keyInputRef.current?.replaceText("");
      return;
    }

    const targetPresetId = presetParam ?? "deepseek";
    const found = presets.find((p) => p.preset === targetPresetId) ?? presets[0];
    if (found) {
      applyPresetTemplate(found);
    }
  }, [keysQuery.data, isCreateMode, editEnvVarParam, presetParam, existingEntry, presets]);

  const customSvgProblem = useMemo(() => {
    if (logoMode !== "svg") return null;
    const trimmed = customSvg.trim();
    if (!trimmed) return t("keys.customSvgEmpty");
    return findSvgIconProblem(trimmed);
  }, [logoMode, customSvg, t]);

  const currentLogo: KeyLogoConfig = useMemo(() => {
    if (logoMode === "badge") {
      return {
        kind: "badge",
        text: badgeText.trim().slice(0, 3) || name.trim().slice(0, 2) || "AI",
        color: badgeColor,
      };
    }
    if (logoMode === "svg" && !customSvgProblem && customSvg.trim()) {
      return {
        kind: "svg",
        svg: customSvg.trim(),
      };
    }
    return {
      kind: "preset",
      presetLogo,
    };
  }, [logoMode, badgeText, badgeColor, name, customSvg, customSvgProblem, presetLogo]);

  const toggleProvider = (id: SupportedAgentId) => {
    setSelectedProviders((prev) =>
      prev.includes(id) ? prev.filter((x) => x !== id) : [...prev, id],
    );
  };

  const invalidate = () => {
    void queryClient.invalidateQueries({ queryKey: ["taseo", "keys", "list"] });
    void queryClient.invalidateQueries({ queryKey: ["taseo", "agents", "overview"] });
  };

  const modelsMutation = useMutation({
    mutationFn: () =>
      runFetchModels({
        baseUrl: baseUrl.trim(),
        apiKey: apiKey.trim() || undefined,
        envVar: !isCreateMode && ENV_VAR_RE.test(envVar.trim()) ? envVar.trim() : undefined,
      }),
    onSuccess(res) {
      const text = translateServerMsg(t, res.msgCode, res.msgParams, res.message);
      setModelsResult({
        ok: res.ok,
        message: text,
        resolvedUrl: res.resolvedUrl,
        totalCount: res.totalCount,
        models: res.models,
      });
      setShowAllModels(false);
      if (res.ok) toast.show(text, { variant: "success" });
      else toast.error(text);
    },
    onError(err) {
      const msg = err instanceof Error ? err.message : String(err);
      setModelsResult({
        ok: false,
        message: msg,
        resolvedUrl: null,
        totalCount: 0,
        models: [],
      });
      toast.error(msg);
    },
  });

  const saveMutation = useMutation({
    mutationFn: async () => {
      const cleanEnvVar = envVar.trim().toUpperCase();
      const cleanName = name.trim() || cleanEnvVar;
      const cleanUrl = baseUrl.trim();
      const cleanUrlEnvVar =
        writeBaseUrl && ENV_VAR_RE.test(baseUrlEnvVar.trim().toUpperCase())
          ? baseUrlEnvVar.trim().toUpperCase()
          : null;

      const res = await runSave({
        envVar: cleanEnvVar,
        apiKey: apiKey.trim() || undefined,
        baseUrl: cleanUrl || undefined,
        baseUrlEnvVar: cleanUrlEnvVar,
        writeBaseUrl,
        providers: selectedProviders,
      });
      if (!res.ok) return res;

      if (profileSettings.status === "ready") {
        const nextMeta: KeyProfileMeta = {
          id: existingEntry?.source === "profile" ? existingEntry.id : `key_${cleanEnvVar.toLowerCase()}`,
          name: cleanName,
          preset,
          baseUrl: cleanUrl,
          envVar: cleanEnvVar,
          baseUrlEnvVar: cleanUrlEnvVar,
          logo: currentLogo,
        };
        const rest = (profileSettings.values.profiles ?? []).filter(
          (p) => p.envVar !== cleanEnvVar && p.id !== nextMeta.id,
        );
        await profileSettings.save({ profiles: [nextMeta, ...rest] }, profileSettings.revision);
      }
      return res;
    },
    onSuccess(res) {
      const text = translateServerMsg(t, res.msgCode, res.msgParams, res.message);
      if (res.ok) {
        toast.show(text, { variant: "success" });
        setApiKey("");
        keyInputRef.current?.replaceText("");
        invalidate();
        openScreen({ screenId: "control", params: { tab: "keys" } });
      } else {
        toast.error(text);
      }
    },
    onError(err) {
      toast.error(err instanceof Error ? err.message : String(err));
    },
  });

  const deleteMutation = useMutation({
    mutationFn: async () => {
      const cleanEnvVar = envVar.trim().toUpperCase();
      const res = await runDelete({
        envVar: cleanEnvVar,
        baseUrlEnvVar: existingEntry?.liveBaseUrl ? existingEntry.baseUrlEnvVar : null,
      });
      if (!res.ok) return res;

      if (profileSettings.status === "ready") {
        const nextProfiles = (profileSettings.values.profiles ?? []).filter(
          (p) => p.envVar !== cleanEnvVar,
        );
        await profileSettings.save({ profiles: nextProfiles }, profileSettings.revision);
      }
      return res;
    },
    onSuccess(res) {
      setConfirmDelete(false);
      const text = translateServerMsg(t, res.msgCode, res.msgParams, res.message);
      if (res.ok) {
        toast.show(text, { variant: "success" });
        invalidate();
        openScreen({ screenId: "control", params: { tab: "keys" } });
      } else {
        toast.error(text);
      }
    },
    onError(err) {
      toast.error(err instanceof Error ? err.message : String(err));
    },
  });

  const filteredModels = useMemo(() => {
    const all = modelsResult?.models ?? [];
    const q = modelFilter.trim().toLowerCase();
    if (!q) return all;
    return all.filter(
      (m) => m.id.toLowerCase().includes(q) || (m.ownedBy?.toLowerCase().includes(q) ?? false),
    );
  }, [modelsResult?.models, modelFilter]);

  const displayedModels = showAllModels ? filteredModels : filteredModels.slice(0, 14);

  const pad = layout.compact ? 14 : 22;
  const fontSizeBase = theme.fontSize?.base ?? 14;
  const fontSizeSm = theme.fontSize?.sm ?? 12;
  const fontSizeCode = theme.fontSize?.code ?? 11;

  const cleanEnvValid = ENV_VAR_RE.test(envVar.trim().toUpperCase());
  const canSave =
    !saveMutation.isPending &&
    cleanEnvValid &&
    name.trim().length > 0 &&
    selectedProviders.length > 0 &&
    (logoMode !== "svg" || !customSvgProblem) &&
    (!isCreateMode || apiKey.trim().length >= 4);

  const currentPresetSpec = presets.find((p) => p.preset === preset) ?? null;

  const localizedPresetLabel = (spec: ApiKeyPresetTemplate): string =>
    spec.preset === "custom" ? t("catalog.presetCustom") : spec.label;

  const localizedPresetNote = (spec: ApiKeyPresetTemplate): string => {
    if (spec.preset === "deepseek") return t("catalog.presetNoteDeepseek");
    if (spec.preset === "openai") return t("catalog.presetNoteOpenai");
    if (spec.preset === "openrouter") return t("catalog.presetNoteOpenrouter");
    if (spec.preset === "opencode-go") return t("catalog.presetNoteOpencodeGo");
    return t("catalog.presetNoteCustom");
  };

  const badgeColorLabel = (id: string, fallback: string): string => {
    const key = id as BadgeColorKey;
    if (key === "cobalt" || key === "emerald" || key === "amber" || key === "violet" || key === "coral" || key === "slate") {
      return t(`keys.badgeColors.${key}`);
    }
    return fallback;
  };

  if (keysQuery.isLoading && !keysQuery.data) {
    return (
      <View style={{ flex: 1, backgroundColor: theme.colors.surface0, paddingTop: 48 }}>
        <Loading />
      </View>
    );
  }

  return (
    <FadeSlideView style={{ flex: 1, backgroundColor: theme.colors.surface0 }}>
      <ScrollView
        style={{ flex: 1, backgroundColor: theme.colors.surface0 }}
        contentContainerStyle={{ padding: pad, paddingBottom: 64, gap: 16, backgroundColor: theme.colors.surface0 }}
      >
        {/* Live Card Preview */}
        <View
          style={{
            flexDirection: "row",
            alignItems: "center",
            gap: 12,
            backgroundColor: theme.colors.surface1,
            borderColor: theme.colors.border,
            borderWidth: 1,
            borderRadius: 12,
            padding: 12,
          }}
        >
          <ProviderLogoBadge logo={currentLogo} size={44} theme={theme} />
          <View style={{ flex: 1, minWidth: 0, gap: 2 }}>
            <Text
              numberOfLines={1}
              style={{ color: theme.colors.foreground, fontSize: fontSizeBase, fontWeight: "700" }}
            >
              {name.trim() || t("keys.unnamedProvider")}
            </Text>
            <Text
              numberOfLines={1}
              style={{ color: theme.colors.foregroundMuted, fontSize: fontSizeSm }}
            >
              {baseUrl.trim() || t("keys.enterApiUrlHint")}
            </Text>
            <Text
              numberOfLines={1}
              style={{ color: theme.colors.foregroundMuted, fontSize: fontSizeSm - 1 }}
            >
              {envVar.trim().toUpperCase() || t("keys.noEnvVar")}
              {existingEntry ? ` · ${t("keys.currentMask", { mask: existingEntry.keyMask })}` : ""}
            </Text>
          </View>
        </View>

        {/* 1. Preset Quick-Fill */}
        <SettingsSection
          title={t("keys.presetsSection")}
          info={t("keys.presetsInfo")}
        >
          <View style={{ flexDirection: "row", flexWrap: "wrap", gap: 8 }}>
            {presets.map((spec) => (
              <SelectableChip
                key={spec.preset}
                theme={theme}
                label={localizedPresetLabel(spec)}
                active={preset === spec.preset}
                svgIcon={resolveLogoSvg(spec.defaultLogo)}
                onPress={() => applyPresetTemplate(spec)}
              />
            ))}
          </View>
          {currentPresetSpec ? (
            <Text style={{ color: theme.colors.foregroundMuted, fontSize: fontSizeSm, lineHeight: 18 }}>
              {localizedPresetNote(currentPresetSpec)}
            </Text>
          ) : null}
        </SettingsSection>

        {/* 2. Provider Details Form */}
        <SettingsSection title={t("keys.formSection")}>
          <SettingsCard>
            <SettingsInput
              ref={nameInputRef}
              label={t("keys.nameLabel")}
              hint={t("keys.nameHint")}
              initialValue={name}
              placeholder={t("keys.namePlaceholder")}
              onChangeText={setName}
            />
            <SettingsInput
              ref={urlInputRef}
              label={t("keys.urlLabel")}
              hint={t("keys.urlHint")}
              initialValue={baseUrl}
              placeholder={t("keys.urlPlaceholder")}
              onChangeText={setBaseUrl}
            />
            <SettingsInput
              ref={keyInputRef}
              label={t("keys.keyLabel")}
              hint={
                existingEntry
                  ? t("keys.keyHintExisting", { mask: existingEntry.keyMask })
                  : t("keys.keyHintNew")
              }
              initialValue={apiKey}
              placeholder="sk-..."
              secureTextEntry
              onChangeText={setApiKey}
            />
            <SettingsSwitch
              label={t("keys.writeBaseUrlLabel")}
              hint={
                writeBaseUrl
                  ? t("keys.writeBaseUrlHintOn", {
                      envVar: baseUrlEnvVar.trim().toUpperCase() || "OPENAI_BASE_URL",
                    })
                  : t("keys.writeBaseUrlHintOff")
              }
              value={writeBaseUrl}
              onValueChange={setWriteBaseUrl}
            />
            <Pressable
              accessibilityRole="button"
              onPress={() => setShowAdvancedEnv((v) => !v)}
              style={{
                flexDirection: "row",
                alignItems: "center",
                justifyContent: "space-between",
                gap: 10,
                paddingHorizontal: 14,
                paddingVertical: 11,
                borderTopWidth: 1,
                borderTopColor: theme.colors.border,
              }}
            >
              <View style={{ flex: 1, minWidth: 0, gap: 2 }}>
                <Text style={{ color: theme.colors.foreground, fontSize: fontSizeSm + 1, fontWeight: "500" }}>
                  {t("keys.advancedEnvLabel")}
                </Text>
                <Text numberOfLines={1} style={{ color: theme.colors.foregroundMuted, fontSize: fontSizeSm }}>
                  {t("keys.advancedEnvSummary", {
                    vars: `${envVar.trim().toUpperCase()}${writeBaseUrl ? ` + ${baseUrlEnvVar.trim().toUpperCase()}` : ""}`,
                  })}
                </Text>
              </View>
              <Icon
                name={showAdvancedEnv ? "ChevronUp" : "ChevronDown"}
                size={16}
                color={theme.colors.foregroundMuted}
              />
            </Pressable>
            {showAdvancedEnv ? (
              <>
                <SettingsInput
                  ref={envInputRef}
                  label={t("keys.envVarLabel")}
                  hint={t("keys.envVarHint")}
                  error={!cleanEnvValid ? t("keys.envVarInvalid") : null}
                  initialValue={envVar}
                  placeholder="OPENAI_API_KEY"
                  onChangeText={(val) => setEnvVar(val.toUpperCase())}
                />
                {writeBaseUrl ? (
                  <SettingsInput
                    ref={urlEnvInputRef}
                    label={t("keys.urlEnvVarLabel")}
                    hint={t("keys.urlEnvVarHint")}
                    initialValue={baseUrlEnvVar}
                    placeholder="OPENAI_BASE_URL"
                    onChangeText={(val) => setBaseUrlEnvVar(val.toUpperCase())}
                  />
                ) : null}
              </>
            ) : null}
          </SettingsCard>
        </SettingsSection>

        {/* 3. Logo Picker (17 Redesigned Mathematical SVG Presets + Custom Badge + Custom SVG) */}
        <SettingsSection title={t("keys.logoSection")}>
          <View style={{ flexDirection: "row", flexWrap: "wrap", gap: 8 }}>
            <SelectableChip
              theme={theme}
              label={t("keys.logoModePreset")}
              active={logoMode === "preset"}
              onPress={() => setLogoMode("preset")}
            />
            <SelectableChip
              theme={theme}
              label={t("keys.logoModeBadge")}
              active={logoMode === "badge"}
              onPress={() => setLogoMode("badge")}
            />
            <SelectableChip
              theme={theme}
              label={t("keys.logoModeSvg")}
              active={logoMode === "svg"}
              onPress={() => setLogoMode("svg")}
            />
          </View>

          {logoMode === "preset" ? (
            <View
              style={{
                flexDirection: "row",
                flexWrap: "wrap",
                gap: 10,
                backgroundColor: theme.colors.surface1,
                borderColor: theme.colors.border,
                borderWidth: 1,
                borderRadius: 12,
                padding: 12,
              }}
            >
              {PRESET_LOGOS.map((item) => {
                const selected = presetLogo === item.id;
                return (
                  <Pressable
                    key={item.id}
                    accessibilityRole="button"
                    onPress={() => setPresetLogo(item.id)}
                    style={{
                      alignItems: "center",
                      gap: 5,
                      width: 68,
                      paddingVertical: 6,
                      borderRadius: 10,
                      backgroundColor: selected ? theme.colors.surface2 : "transparent",
                      borderWidth: 1,
                      borderColor: selected ? theme.colors.accent : "transparent",
                    }}
                  >
                    <ProviderLogoBadge
                      logo={{ kind: "preset", presetLogo: item.id }}
                      size={36}
                      theme={theme}
                      highlighted={selected}
                    />
                    <Text
                      numberOfLines={1}
                      style={{
                        color: selected ? theme.colors.foreground : theme.colors.foregroundMuted,
                        fontSize: fontSizeSm - 1,
                        fontWeight: selected ? "600" : "400",
                      }}
                    >
                      {localizedLogoLabel(item.id, item.label, t)}
                    </Text>
                  </Pressable>
                );
              })}
            </View>
          ) : logoMode === "badge" ? (
            <SettingsCard>
              <SettingsInput
                label={t("keys.badgeTextLabel")}
                hint={t("keys.badgeTextHint")}
                initialValue={badgeText}
                placeholder="AI"
                onChangeText={(val) => setBadgeText(val.slice(0, 3))}
              />
              <View style={{ paddingHorizontal: 14, paddingVertical: 12, gap: 8 }}>
                <Text style={{ color: theme.colors.foreground, fontSize: fontSizeSm + 1, fontWeight: "500" }}>
                  {t("keys.badgeColorLabel")}
                </Text>
                <View style={{ flexDirection: "row", flexWrap: "wrap", gap: 8 }}>
                  {BADGE_COLOR_SWATCHES.map((sw) => {
                    const active = badgeColor.toLowerCase() === sw.hex.toLowerCase();
                    return (
                      <Pressable
                        key={sw.hex}
                        accessibilityRole="button"
                        onPress={() => setBadgeColor(sw.hex)}
                        style={{
                          flexDirection: "row",
                          alignItems: "center",
                          gap: 6,
                          paddingHorizontal: 10,
                          paddingVertical: 6,
                          borderRadius: 999,
                          backgroundColor: theme.colors.surface2,
                          borderWidth: active ? 2 : 1,
                          borderColor: active ? theme.colors.accent : theme.colors.border,
                        }}
                      >
                        <View
                          style={{
                            width: 14,
                            height: 14,
                            borderRadius: 999,
                            backgroundColor: sw.hex,
                          }}
                        />
                        <Text style={{ color: theme.colors.foreground, fontSize: fontSizeSm }}>
                          {badgeColorLabel(sw.id, sw.label)}
                        </Text>
                      </Pressable>
                    );
                  })}
                </View>
              </View>
            </SettingsCard>
          ) : (
            <SettingsCard>
              <SettingsInput
                label={t("keys.customSvgLabel")}
                hint={t("keys.customSvgHint")}
                error={customSvgProblem}
                initialValue={customSvg}
                placeholder={t("keys.customSvgPlaceholder")}
                onChangeText={setCustomSvg}
              />
            </SettingsCard>
          )}
        </SettingsSection>

        {/* 4. Dynamic Model List Discovery */}
        <SettingsSection
          title={t("keys.modelsSection")}
          info={t("keys.modelsInfo")}
        >
          <View style={{ flexDirection: "row", flexWrap: "wrap", gap: 10 }}>
            <ActionButton
              theme={theme}
              icon="RefreshCw"
              label={modelsMutation.isPending ? t("keys.fetchingModelsBtn") : t("keys.fetchModelsBtn")}
              disabled={
                modelsMutation.isPending ||
                baseUrl.trim().length < 4 ||
                (!apiKey.trim() && isCreateMode)
              }
              onPress={() => modelsMutation.mutate()}
            />
          </View>

          {modelsResult ? (
            <View style={{ gap: 10 }}>
              <InlineNotice
                theme={theme}
                tone={modelsResult.ok ? "success" : "danger"}
                title={
                  modelsResult.ok
                    ? t("keys.modelsFetchedTitle", { count: modelsResult.totalCount })
                    : t("keys.modelsFailedTitle")
                }
                message={
                  modelsResult.resolvedUrl
                    ? `${modelsResult.message}\n${t("keys.endpointPrefix", { url: modelsResult.resolvedUrl })}`
                    : modelsResult.message
                }
              />

              {modelsResult.ok && modelsResult.models.length > 0 ? (
                <SettingsCard>
                  <SettingsInput
                    label={t("keys.filterModelsLabel")}
                    hint={t("keys.filterModelsHint")}
                    initialValue={modelFilter}
                    placeholder={t("keys.filterModelsPlaceholder")}
                    onChangeText={setModelFilter}
                  />
                  {displayedModels.map((m) => (
                    <Pressable
                      key={m.id}
                      accessibilityRole="button"
                      onPress={() => {
                        void copyText(m.id)
                          .then(() => toast.show(t("keys.copiedModel", { id: m.id }), { variant: "success" }))
                          .catch(() => toast.error(t("common.copyFailed")));
                      }}
                      style={{
                        flexDirection: "row",
                        alignItems: "center",
                        justifyContent: "space-between",
                        gap: 10,
                        paddingHorizontal: 14,
                        paddingVertical: 10,
                        borderTopWidth: 1,
                        borderTopColor: theme.colors.border,
                      }}
                    >
                      <View style={{ flex: 1, minWidth: 0, gap: 2 }}>
                        <Text
                          numberOfLines={1}
                          style={{
                            color: theme.colors.foreground,
                            fontSize: fontSizeCode + 1,
                            fontFamily: "monospace",
                            fontWeight: "500",
                          }}
                        >
                          {m.id}
                        </Text>
                        {m.ownedBy ? (
                          <Text
                            numberOfLines={1}
                            style={{ color: theme.colors.foregroundMuted, fontSize: fontSizeSm - 1 }}
                          >
                            {m.ownedBy}
                          </Text>
                        ) : null}
                      </View>
                      <Icon name="Copy" size={14} color={theme.colors.foregroundMuted} />
                    </Pressable>
                  ))}
                  {filteredModels.length > 14 ? (
                    <Pressable
                      accessibilityRole="button"
                      onPress={() => setShowAllModels((v) => !v)}
                      style={{
                        paddingVertical: 11,
                        alignItems: "center",
                        borderTopWidth: 1,
                        borderTopColor: theme.colors.border,
                      }}
                    >
                      <Text style={{ color: theme.colors.accent, fontSize: fontSizeSm, fontWeight: "600" }}>
                        {showAllModels
                          ? t("keys.collapseModels")
                          : t("keys.expandModels", { count: filteredModels.length })}
                      </Text>
                    </Pressable>
                  ) : null}
                  {filteredModels.length === 0 ? (
                    <SettingsRow label={t("keys.noMatchingModels")} hint={t("keys.clearFilterHint")} />
                  ) : null}
                </SettingsCard>
              ) : null}
            </View>
          ) : null}
        </SettingsSection>

        {/* 5. Target Agents */}
        <SettingsSection title={t("keys.targetAgentsSection")}>
          <View style={{ flexDirection: "row", flexWrap: "wrap", gap: 8 }}>
            {SUPPORTED_AGENT_IDS.map((id) => (
              <SelectableChip
                key={id}
                theme={theme}
                label={AGENT_LABEL[id]}
                active={selectedProviders.includes(id)}
                onPress={() => toggleProvider(id)}
              />
            ))}
          </View>
        </SettingsSection>

        {/* Actions */}
        <View style={{ flexDirection: "row", flexWrap: "wrap", gap: 10 }}>
          <ActionButton
            theme={theme}
            variant="primary"
            icon="Save"
            label={saveMutation.isPending ? t("common.saving") : t("keys.saveAndWrite")}
            disabled={!canSave}
            onPress={() => saveMutation.mutate()}
          />
          {!isCreateMode ? (
            <ActionButton
              theme={theme}
              variant="danger"
              icon="Trash2"
              label={t("keys.deleteKeyBtn")}
              disabled={deleteMutation.isPending}
              onPress={() => setConfirmDelete((v) => !v)}
            />
          ) : null}
        </View>

        {confirmDelete ? (
          <InlineConfirmBox
            theme={theme}
            danger
            title={t("keys.deleteConfirmTitle", { name: name.trim() || envVar })}
            description={t("keys.deleteConfirmDesc", { envVar: envVar.trim().toUpperCase() })}
            confirmLabel={t("keys.confirmDeleteBtn")}
            busy={deleteMutation.isPending}
            onConfirm={() => deleteMutation.mutate()}
            onCancel={() => setConfirmDelete(false)}
          />
        ) : null}
      </ScrollView>
    </FadeSlideView>
  );
}
