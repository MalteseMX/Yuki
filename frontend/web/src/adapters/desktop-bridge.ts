import type { DesktopCommand, DesktopThemePref, YukiDesktopBridge } from '@/types/desktop.d.ts';

interface TauriDesktopInfo {
  platform: string;
  appVersion: string;
  customWindowControls: boolean;
}

const DRAG_REGION_SELECTOR =
  '.yuki-window-drag, .yuki-topbar, .yuki-sidebar-topbar, .yuki-desktop-rail-head';
const INTERACTIVE_SELECTOR =
  'button, a, input, textarea, select, [role="button"], [contenteditable="true"], [data-no-drag]';

export function isTauriRuntime(): boolean {
  return typeof window !== 'undefined' && '__TAURI_INTERNALS__' in window;
}

/**
 * Bootstraps `window.yukiDesktop` when running inside the Tauri v2 WebView.
 * In a normal browser, this is an immediate zero-cost no-op (Tauri modules are never loaded).
 */
export async function initDesktopBridge(): Promise<void> {
  if (!isTauriRuntime() || window.yukiDesktop) return;

  const [{ invoke }, { listen }, { getCurrentWindow }, { fetch: tauriFetch }] = await Promise.all([
    import('@tauri-apps/api/core'),
    import('@tauri-apps/api/event'),
    import('@tauri-apps/api/window'),
    import('@tauri-apps/plugin-http'),
  ]);

  const info = await invoke<TauriDesktopInfo>('desktop_info');
  const win = getCurrentWindow();

  document.documentElement.setAttribute('data-desktop-platform', info.platform);
  if (info.customWindowControls) {
    document.documentElement.setAttribute('data-custom-window-controls', 'true');
  }

  const commandListeners = new Set<(cmd: DesktopCommand) => void>();
  const oauthListeners = new Set<(code: string) => void>();

  const emitCommand = (cmd: DesktopCommand) => {
    for (const cb of commandListeners) cb(cmd);
  };

  void listen<string>('yuki:oauth-callback', (event) => {
    if (typeof event.payload === 'string' && event.payload.length > 0) {
      for (const cb of oauthListeners) cb(event.payload);
    }
  });

  // Smooth window dragging & double-click maximize on all topbar / rail drag regions
  window.addEventListener('mousedown', (e) => {
    if (e.button !== 0 || e.detail > 1) return;
    const target = e.target instanceof Element ? e.target : null;
    if (!target) return;
    if (target.closest(INTERACTIVE_SELECTOR)) return;
    if (!target.closest(DRAG_REGION_SELECTOR)) return;
    void win.startDragging();
  });

  window.addEventListener('dblclick', (e) => {
    if (e.button !== 0) return;
    const target = e.target instanceof Element ? e.target : null;
    if (!target) return;
    if (target.closest(INTERACTIVE_SELECTOR)) return;
    if (!target.closest(DRAG_REGION_SELECTOR)) return;
    void win.toggleMaximize();
  });

  // Route target="_blank" links to the OS browser
  window.addEventListener('click', (e) => {
    const target = e.target instanceof Element ? e.target.closest('a[target="_blank"]') : null;
    if (!(target instanceof HTMLAnchorElement)) return;
    const href = target.href;
    if (href.startsWith('https://') || href.startsWith('http://') || href.startsWith('mailto:')) {
      e.preventDefault();
      void invoke('open_external', { url: href });
    }
  });

  // Desktop keyboard shortcuts
  window.addEventListener('keydown', (e) => {
    const mod = info.platform === 'darwin' ? e.metaKey : e.ctrlKey;
    if (!mod || e.altKey) return;
    const key = e.key.toLowerCase();
    if (key === '\\') {
      e.preventDefault();
      emitCommand('toggle-sidebar');
    } else if (key === 'k') {
      e.preventDefault();
      emitCommand('focus-search');
    } else if (key === 'n' && !e.shiftKey) {
      e.preventDefault();
      emitCommand('new-assistant');
    } else if (key === ',') {
      e.preventDefault();
      emitCommand('open-settings');
    }
  });

  const desktopFetch: typeof fetch = (input, init) => tauriFetch(input, init);

  const bridge: YukiDesktopBridge = {
    isDesktop: true,
    runtime: 'tauri',
    platform: info.platform,
    appVersion: info.appVersion,
    customWindowControls: info.customWindowControls,
    fetch: desktopFetch,
    windowControls: {
      startDragging: () => win.startDragging(),
      minimize: () => win.minimize(),
      toggleMaximize: () => win.toggleMaximize(),
      close: () => win.close(),
      isMaximized: () => win.isMaximized(),
    },
    secureStore: {
      get: (key: string) => invoke<string | null>('secure_get', { key }),
      set: (key: string, value: string) => invoke<void>('secure_set', { key, value }),
      delete: (key: string) => invoke<void>('secure_delete', { key }),
    },
    setApiOrigin: async () => undefined,
    setTheme: (pref: DesktopThemePref) => invoke<void>('set_theme', { pref }),
    setBadgeCount: (count: number) =>
      invoke<void>('set_badge_count', { count: Math.max(0, Math.floor(count || 0)) }),
    openExternal: (url: string) => invoke<void>('open_external', { url }),
    onOAuthCallback: (listener) => {
      oauthListeners.add(listener);
      void invoke<string | null>('take_pending_oauth_code').then((code) => {
        if (code) listener(code);
      });
      return () => {
        oauthListeners.delete(listener);
      };
    },
    onCommand: (listener) => {
      commandListeners.add(listener);
      return () => {
        commandListeners.delete(listener);
      };
    },
  };

  window.yukiDesktop = bridge;
}
