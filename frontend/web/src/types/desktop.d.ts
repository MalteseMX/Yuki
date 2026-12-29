export type DesktopCommand = 'toggle-sidebar' | 'focus-search' | 'new-assistant' | 'open-settings';
export type DesktopThemePref = 'system' | 'light' | 'dark';

export interface DesktopWindowControls {
  startDragging: () => Promise<void>;
  minimize: () => Promise<void>;
  toggleMaximize: () => Promise<void>;
  close: () => Promise<void>;
  isMaximized: () => Promise<boolean>;
}

export interface YukiDesktopBridge {
  readonly isDesktop: true;
  readonly runtime: 'tauri';
  readonly platform: 'win32' | 'darwin' | 'linux' | string;
  readonly appVersion: string;
  readonly customWindowControls: boolean;
  fetch?: typeof fetch;
  windowControls: DesktopWindowControls;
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
    __TAURI_INTERNALS__?: unknown;
  }
}
