export type DesktopCommand = 'toggle-sidebar' | 'focus-search' | 'new-assistant' | 'open-settings';
export type DesktopThemePref = 'system' | 'light' | 'dark';

export interface YukiDesktopBridge {
  readonly isElectron: true;
  readonly platform: 'win32' | 'darwin' | 'linux' | string;
  readonly appVersion: string;
  secureStore: {
    get: (key: string) => Promise<string | null>;
    set: (key: string, value: string) => Promise<void>;
    delete: (key: string) => Promise<void>;
  };
  setApiOrigin: (urlOrOrigin: string) => Promise<void>;
  setTheme: (pref: DesktopThemePref) => Promise<void>;
  setBadgeCount: (count: number) => Promise<void>;
  openExternal: (url: string) => Promise<void>;
  onOAuthCallback: (listener: (code: string) => void) => () => void;
  onCommand: (listener: (cmd: DesktopCommand) => void) => () => void;
}

declare global {
  interface Window {
    yukiDesktop?: YukiDesktopBridge;
  }
}
