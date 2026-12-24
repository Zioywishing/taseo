import type {
  PluginClientContext,
  PluginSidebarItemProps,
} from "@getpaseo/plugin/client";
import { SidebarRow } from "@getpaseo/plugin/client/ui";
import { AgentDetailScreen } from "./client/AgentDetailScreen";
import { ControlScreen } from "./client/ControlScreen";
import { KeyEditScreen } from "./client/KeyEditScreen";
import { LogsScreen } from "./client/LogsScreen";
import { taseoMessages } from "./client/locales";
import { TASEO_LOGO_SVG } from "./shared/logos";

const AGENT_LABELS: Record<string, string> = {
  pi: "Pi",
  codex: "Codex",
  opencode: "OpenCode",
  omp: "Oh My Pi",
};

const TASEO_SCREEN_IDS = new Set(["control", "agent-detail", "key-edit", "logs"]);

function TaseoSidebarItem({ currentScreen, openScreen }: PluginSidebarItemProps) {
  return (
    <SidebarRow
      icon={{ svg: TASEO_LOGO_SVG }}
      label="Taseo"
      active={Boolean(currentScreen?.screenId && TASEO_SCREEN_IDS.has(currentScreen.screenId))}
      onPress={() => openScreen({ screenId: "control" })}
    />
  );
}

export default function contribute(client: PluginClientContext) {
  const stopControl = client.addScreen({
    id: "control",
    title: taseoMessages.message("nav.controlTitle"),
    Component: ControlScreen,
  });
  const stopAgentDetail = client.addScreen({
    id: "agent-detail",
    title: (params) => {
      const id = params.agentId || "";
      return AGENT_LABELS[id] ?? (id || taseoMessages.message("nav.agentDetailDefault"));
    },
    Component: AgentDetailScreen,
  });
  const stopKeyEdit = client.addScreen({
    id: "key-edit",
    title: (params) => {
      if (params.mode === "create") return taseoMessages.message("nav.keyCreateTitle");
      if (params.name) return params.name;
      return taseoMessages.message("nav.keyEditTitle");
    },
    Component: KeyEditScreen,
  });
  const stopLogs = client.addScreen({
    id: "logs",
    title: (params) =>
      params.source === "job"
        ? taseoMessages.message("nav.jobLogsTitle")
        : taseoMessages.message("nav.envLogsTitle"),
    Component: LogsScreen,
  });

  const stopSidebar = client.addSidebarHeaderItem({
    id: "control",
    title: "Taseo",
    Component: TaseoSidebarItem,
  });

  const stopCmd = client.addCommandCenterItem({
    id: "open-taseo-control",
    title: taseoMessages.message("nav.openCommandTitle"),
    icon: { svg: TASEO_LOGO_SVG },
    context: "global",
    onSelect({ openScreen }) {
      openScreen({ screenId: "control" });
    },
  });

  return () => {
    stopCmd();
    stopSidebar();
    stopLogs();
    stopKeyEdit();
    stopAgentDetail();
    stopControl();
  };
}
