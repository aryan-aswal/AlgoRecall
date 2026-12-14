// Bridge provided by the Mac app's preload script (undefined if the UI is opened in a plain browser).
export interface DesktopBridge {
  getSession: () => Promise<{ token: string; isNew: boolean }>;
  markWelcomed: () => Promise<void>;
  setTheme: (source: "system" | "light" | "dark") => Promise<void>;
  getAccentColor: () => Promise<string>;
  onAccentChange: (cb: (color: string) => void) => () => void;
  onNavigate: (cb: (route: string) => void) => () => void;
  testNotification?: () => Promise<boolean>;
}

declare global {
  interface Window {
    algorecallDesktop?: DesktopBridge;
  }
}

export const desktop: DesktopBridge | undefined = window.algorecallDesktop;
