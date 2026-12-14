// Bridge provided by the macOS app's preload script (undefined in the browser).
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
export const isDesktop = !!desktop;
