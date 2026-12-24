import { Platform } from "react-native";

/**
 * Navigates back in browser/WebView history cleanly on web without pushing a duplicate
 * screen onto the history stack. Falls back to the provided callback on native or when
 * there is no prior history entry.
 */
export function navigateBackWeb(fallback: () => void): void {
  if (Platform.OS === "web") {
    const g = globalThis as unknown as {
      window?: { history?: { length: number; back(): void } };
    };
    if (g.window?.history && g.window.history.length > 1) {
      g.window.history.back();
      return;
    }
  }
  fallback();
}
