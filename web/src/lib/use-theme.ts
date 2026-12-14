import { useSyncExternalStore } from "react";
import { desktop } from "./desktop";

export type ThemeMode = "system" | "light" | "dark";

const KEY = "algorecall-theme";
const media = window.matchMedia("(prefers-color-scheme: dark)");
const listeners = new Set<() => void>();

function readMode(): ThemeMode {
  try {
    const stored = localStorage.getItem(KEY);
    if (stored === "light" || stored === "dark" || stored === "system") return stored;
  } catch { /* storage unavailable */ }
  return "system";
}

let mode: ThemeMode = readMode();

function apply() {
  const dark = mode === "dark" || (mode === "system" && media.matches);
  document.documentElement.classList.toggle("dark", dark);
}

function setMode(next: ThemeMode) {
  mode = next;
  try { localStorage.setItem(KEY, next); } catch { /* storage unavailable */ }
  // Keep the native window chrome (sidebar vibrancy, scrollbars) in sync.
  desktop?.setTheme(next);
  apply();
  listeners.forEach((l) => l());
}

media.addEventListener("change", () => {
  apply();
  listeners.forEach((l) => l());
});

/** Applies the saved appearance and the macOS accent color. Call once at startup. */
export function initAppearance() {
  desktop?.setTheme(mode);
  apply();
  if (desktop) {
    const setAccent = (rgba: string) => {
      if (/^[0-9a-f]{6,8}$/i.test(rgba)) {
        document.documentElement.style.setProperty("--system-accent", `#${rgba.slice(0, 6)}`);
      }
    };
    desktop.getAccentColor().then(setAccent).catch(() => {});
    desktop.onAccentChange(setAccent);
  }
}

export function useTheme() {
  const current = useSyncExternalStore(
    (cb) => { listeners.add(cb); return () => listeners.delete(cb); },
    () => mode,
  );
  return { mode: current, setMode };
}
