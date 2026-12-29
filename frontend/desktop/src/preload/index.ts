import { contextBridge, ipcRenderer } from 'electron'

export type DesktopCommand = 'toggle-sidebar' | 'focus-search' | 'new-assistant' | 'open-settings'
export type DesktopThemePref = 'system' | 'light' | 'dark'

export interface YukiDesktopBridge {
  readonly isElectron: true
  readonly platform: NodeJS.Platform
  readonly appVersion: string
  secureStore: {
    get: (key: string) => Promise<string | null>
    set: (key: string, value: string) => Promise<void>
    delete: (key: string) => Promise<void>
  }
  setApiOrigin: (urlOrOrigin: string) => Promise<void>
  setTheme: (pref: DesktopThemePref) => Promise<void>
  setBadgeCount: (count: number) => Promise<void>
  openExternal: (url: string) => Promise<void>
  onOAuthCallback: (listener: (code: string) => void) => () => void
  onCommand: (listener: (cmd: DesktopCommand) => void) => () => void
}

const yukiDesktop: YukiDesktopBridge = {
  isElectron: true,
  platform: process.platform,
  appVersion: process.env.npm_package_version ?? '1.0.0',
  secureStore: {
    get: (key: string) => ipcRenderer.invoke('yuki:secure-get', key),
    set: (key: string, value: string) => ipcRenderer.invoke('yuki:secure-set', key, value),
    delete: (key: string) => ipcRenderer.invoke('yuki:secure-delete', key)
  },
  setApiOrigin: (urlOrOrigin: string) => ipcRenderer.invoke('yuki:set-api-origin', urlOrOrigin),
  setTheme: (pref: DesktopThemePref) => ipcRenderer.invoke('yuki:set-theme', pref),
  setBadgeCount: (count: number) => ipcRenderer.invoke('yuki:set-badge-count', count),
  openExternal: (url: string) => ipcRenderer.invoke('yuki:open-external', url),
  onOAuthCallback: (listener) => {
    const handler = (_event: Electron.IpcRendererEvent, code: string): void => {
      if (typeof code === 'string' && code.length > 0) listener(code)
    }
    ipcRenderer.on('yuki:oauth-callback', handler)
    return () => {
      ipcRenderer.removeListener('yuki:oauth-callback', handler)
    }
  },
  onCommand: (listener) => {
    const handler = (_event: Electron.IpcRendererEvent, cmd: DesktopCommand): void => {
      listener(cmd)
    }
    ipcRenderer.on('yuki:command', handler)
    return () => {
      ipcRenderer.removeListener('yuki:command', handler)
    }
  }
}

contextBridge.exposeInMainWorld('yukiDesktop', yukiDesktop)
