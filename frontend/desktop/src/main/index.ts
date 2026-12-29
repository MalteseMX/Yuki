import {
  app,
  BrowserWindow,
  ipcMain,
  Menu,
  nativeImage,
  nativeTheme,
  session,
  shell,
  Tray,
  type MenuItemConstructorOptions
} from 'electron'
import { join } from 'node:path'
import { electronApp, is, optimizer } from '@electron-toolkit/utils'
import iconPath from '../../resources/icon.png?asset'
import { APP_ORIGIN, registerAppProtocol, registerAppSchemePrivileges } from './protocol'
import { secureDelete, secureGet, secureSet } from './secure-store'
import {
  loadWindowState,
  resolveTitleBarOverlayColors,
  resolveWindowBackground,
  saveWindowState,
  type ThemePref
} from './window-state'

const DEEP_LINK_SCHEME = 'yuki'
const DEFAULT_API_ORIGIN = 'https://yuki-api.maltese.app'

// Register `app://yuki` as a standard secure scheme before app is ready.
registerAppSchemePrivileges()

let mainWindow: BrowserWindow | null = null
let tray: Tray | null = null
let isQuitting = false
let currentThemeSource: ThemePref = 'system'
let pendingOAuthCode: string | null = null
const allowedApiOrigins = new Set<string>([DEFAULT_API_ORIGIN])

function normalizeOrigin(raw: string): string | null {
  try {
    const parsed = new URL(raw)
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') return null
    return parsed.origin
  } catch {
    return null
  }
}

function isSafeExternalUrl(raw: string): boolean {
  try {
    const parsed = new URL(raw)
    return (
      parsed.protocol === 'https:' || parsed.protocol === 'http:' || parsed.protocol === 'mailto:'
    )
  } catch {
    return false
  }
}

function extractOAuthCodeFromDeepLink(rawUrl: string): string | null {
  try {
    const parsed = new URL(rawUrl)
    if (parsed.protocol !== `${DEEP_LINK_SCHEME}:`) return null
    const combinedPath = `/${parsed.hostname}${parsed.pathname}`.replace(/\/+/g, '/')
    if (!combinedPath.includes('/auth/oauth-callback')) return null
    return parsed.searchParams.get('code')
  } catch {
    return null
  }
}

function dispatchOAuthCode(code: string): void {
  if (!mainWindow || mainWindow.isDestroyed()) {
    pendingOAuthCode = code
    return
  }
  if (mainWindow.isMinimized()) mainWindow.restore()
  mainWindow.show()
  mainWindow.focus()
  mainWindow.webContents.send('yuki:oauth-callback', code)
}

function handleDeepLink(rawUrl: string): void {
  const code = extractOAuthCodeFromDeepLink(rawUrl)
  if (code) {
    dispatchOAuthCode(code)
  }
}

function sendCommand(
  cmd: 'toggle-sidebar' | 'focus-search' | 'new-assistant' | 'open-settings'
): void {
  if (!mainWindow || mainWindow.isDestroyed()) return
  if (mainWindow.isMinimized()) mainWindow.restore()
  mainWindow.show()
  mainWindow.focus()
  mainWindow.webContents.send('yuki:command', cmd)
}

function syncWindowChromeTheme(win: BrowserWindow | null, pref: ThemePref): void {
  if (!win || win.isDestroyed()) return
  win.setBackgroundColor(resolveWindowBackground(pref))
  if (process.platform === 'win32') {
    win.setTitleBarOverlay(resolveTitleBarOverlayColors(pref))
  }
}

/**
 * Allows the packaged `app://yuki` renderer to communicate cleanly with
 * `https://yuki-api.maltese.app` or any user-configured self-hosted Yuki API
 * without requiring backend CORS changes.
 */
function installScopedCorsBridge(): void {
  const devOrigin = process.env['ELECTRON_RENDERER_URL']
    ? normalizeOrigin(process.env['ELECTRON_RENDERER_URL'])
    : null

  session.defaultSession.webRequest.onHeadersReceived((details, callback) => {
    const requestOrigin = normalizeOrigin(details.url)
    const initiator = details.referrer ? new URL(details.referrer).origin : ''
    const fromApp = initiator === APP_ORIGIN || (devOrigin !== null && initiator === devOrigin)

    if (!fromApp || !requestOrigin || !allowedApiOrigins.has(requestOrigin)) {
      callback({ responseHeaders: details.responseHeaders })
      return
    }

    const headers: Record<string, string[]> = { ...(details.responseHeaders ?? {}) }
    for (const key of Object.keys(headers)) {
      const lower = key.toLowerCase()
      if (
        lower === 'access-control-allow-origin' ||
        lower === 'access-control-allow-headers' ||
        lower === 'access-control-allow-methods' ||
        lower === 'access-control-allow-credentials'
      ) {
        delete headers[key]
      }
    }
    headers['Access-Control-Allow-Origin'] = [initiator]
    headers['Access-Control-Allow-Credentials'] = ['true']
    headers['Access-Control-Allow-Headers'] = [
      'Authorization, Content-Type, Accept, X-Requested-With'
    ]
    headers['Access-Control-Allow-Methods'] = ['GET, POST, PUT, PATCH, DELETE, OPTIONS']
    callback({ responseHeaders: headers })
  })
}

function createApplicationMenu(): void {
  const isMac = process.platform === 'darwin'
  const template: MenuItemConstructorOptions[] = [
    ...(isMac
      ? [
          {
            label: app.name,
            submenu: [
              { role: 'about' as const },
              { type: 'separator' as const },
              {
                label: 'Settings…',
                accelerator: 'Cmd+,',
                click: () => sendCommand('open-settings')
              },
              { type: 'separator' as const },
              { role: 'services' as const },
              { type: 'separator' as const },
              { role: 'hide' as const },
              { role: 'hideOthers' as const },
              { role: 'unhide' as const },
              { type: 'separator' as const },
              { role: 'quit' as const }
            ]
          }
        ]
      : []),
    {
      label: 'File',
      submenu: [
        {
          label: 'New Assistant',
          accelerator: 'CmdOrCtrl+N',
          click: () => sendCommand('new-assistant')
        },
        ...(!isMac
          ? [
              {
                label: 'Settings',
                accelerator: 'Ctrl+,',
                click: () => sendCommand('open-settings')
              }
            ]
          : []),
        { type: 'separator' },
        isMac ? { role: 'close' } : { role: 'quit' }
      ]
    },
    {
      label: 'Edit',
      submenu: [
        { role: 'undo' },
        { role: 'redo' },
        { type: 'separator' },
        { role: 'cut' },
        { role: 'copy' },
        { role: 'paste' },
        { role: 'selectAll' }
      ]
    },
    {
      label: 'View',
      submenu: [
        {
          label: 'Toggle Sidebar',
          accelerator: 'CmdOrCtrl+\\',
          click: () => sendCommand('toggle-sidebar')
        },
        {
          label: 'Search',
          accelerator: 'CmdOrCtrl+K',
          click: () => sendCommand('focus-search')
        },
        { type: 'separator' },
        { role: 'reload' },
        ...(is.dev ? [{ role: 'toggleDevTools' as const }] : []),
        { type: 'separator' },
        { role: 'resetZoom' },
        { role: 'zoomIn' },
        { role: 'zoomOut' },
        { type: 'separator' },
        { role: 'togglefullscreen' }
      ]
    },
    {
      label: 'Window',
      submenu: [{ role: 'minimize' }, { role: 'zoom' }, { role: 'close' }]
    }
  ]
  Menu.setApplicationMenu(Menu.buildFromTemplate(template))
}

function createTray(): void {
  if (tray) return
  try {
    const img = nativeImage.createFromPath(iconPath)
    const trayIcon =
      process.platform === 'darwin'
        ? img.resize({ width: 18, height: 18 })
        : img.resize({ width: 20, height: 20 })
    tray = new Tray(trayIcon)
    tray.setToolTip('Yuki')
    const menu = Menu.buildFromTemplate([
      {
        label: 'Show Yuki',
        click: () => {
          if (!mainWindow) {
            createWindow()
            return
          }
          if (mainWindow.isMinimized()) mainWindow.restore()
          mainWindow.show()
          mainWindow.focus()
        }
      },
      { type: 'separator' },
      {
        label: 'Quit Yuki',
        click: () => {
          isQuitting = true
          app.quit()
        }
      }
    ])
    tray.setContextMenu(menu)
    tray.on('click', () => {
      if (!mainWindow) {
        createWindow()
        return
      }
      if (mainWindow.isVisible() && mainWindow.isFocused()) {
        mainWindow.hide()
      } else {
        if (mainWindow.isMinimized()) mainWindow.restore()
        mainWindow.show()
        mainWindow.focus()
      }
    })
  } catch {
    // Headless Linux without a system tray daemon should degrade gracefully
    tray = null
  }
}

function createWindow(): void {
  const saved = loadWindowState()
  currentThemeSource = saved.themeSource ?? 'system'
  nativeTheme.themeSource = currentThemeSource

  const isWin = process.platform === 'win32'
  const isMac = process.platform === 'darwin'

  const win = new BrowserWindow({
    width: saved.width,
    height: saved.height,
    x: saved.x,
    y: saved.y,
    center: saved.x === undefined || saved.y === undefined,
    minWidth: 420,
    minHeight: 560,
    show: false,
    backgroundColor: resolveWindowBackground(currentThemeSource),
    icon: iconPath,
    autoHideMenuBar: !isMac,
    ...(isWin
      ? {
          titleBarStyle: 'hidden',
          titleBarOverlay: resolveTitleBarOverlayColors(currentThemeSource)
        }
      : isMac
        ? {
            titleBarStyle: 'hiddenInset',
            trafficLightPosition: { x: 14, y: 20 }
          }
        : {}),
    webPreferences: {
      preload: join(__dirname, '../preload/index.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true,
      spellcheck: true
    }
  })

  mainWindow = win

  if (saved.isMaximized) {
    win.maximize()
  }

  win.on('ready-to-show', () => {
    win.show()
    if (pendingOAuthCode) {
      const code = pendingOAuthCode
      pendingOAuthCode = null
      dispatchOAuthCode(code)
    }
  })

  win.on('close', (event) => {
    saveWindowState(win, currentThemeSource)
    if (!isQuitting && tray && (process.platform === 'darwin' || process.platform === 'win32')) {
      event.preventDefault()
      win.hide()
    }
  })

  win.on('closed', () => {
    mainWindow = null
  })

  win.webContents.setWindowOpenHandler((details) => {
    if (isSafeExternalUrl(details.url)) {
      void shell.openExternal(details.url)
    }
    return { action: 'deny' }
  })

  win.webContents.on('will-navigate', (event, targetUrl) => {
    const devUrl = process.env['ELECTRON_RENDERER_URL']
    const allowedPrefix = is.dev && devUrl ? devUrl : APP_ORIGIN
    if (!targetUrl.startsWith(allowedPrefix)) {
      event.preventDefault()
      if (isSafeExternalUrl(targetUrl)) {
        void shell.openExternal(targetUrl)
      }
    }
  })

  if (is.dev && process.env['ELECTRON_RENDERER_URL']) {
    void win.loadURL(process.env['ELECTRON_RENDERER_URL'])
  } else {
    void win.loadURL(`${APP_ORIGIN}/`)
  }
}

function registerIpcHandlers(): void {
  ipcMain.handle('yuki:secure-get', (_e, key: string) => secureGet(String(key ?? '')))
  ipcMain.handle('yuki:secure-set', (_e, key: string, value: string) => {
    secureSet(String(key ?? ''), String(value ?? ''))
  })
  ipcMain.handle('yuki:secure-delete', (_e, key: string) => {
    secureDelete(String(key ?? ''))
  })
  ipcMain.handle('yuki:set-api-origin', (_e, raw: string) => {
    const origin = normalizeOrigin(String(raw ?? ''))
    if (origin) allowedApiOrigins.add(origin)
  })
  ipcMain.handle('yuki:set-theme', (_e, pref: ThemePref) => {
    if (pref !== 'system' && pref !== 'light' && pref !== 'dark') return
    currentThemeSource = pref
    nativeTheme.themeSource = pref
    syncWindowChromeTheme(mainWindow, pref)
    if (mainWindow && !mainWindow.isDestroyed()) {
      saveWindowState(mainWindow, pref)
    }
  })
  ipcMain.handle('yuki:set-badge-count', (_e, count: number) => {
    const safe = Number.isFinite(count) ? Math.max(0, Math.floor(count)) : 0
    if (process.platform === 'darwin' || process.platform === 'linux') {
      app.setBadgeCount(safe)
    }
  })
  ipcMain.handle('yuki:open-external', async (_e, rawUrl: string) => {
    if (isSafeExternalUrl(String(rawUrl ?? ''))) {
      await shell.openExternal(String(rawUrl))
    }
  })
}

const gotSingleInstanceLock = app.requestSingleInstanceLock()
if (!gotSingleInstanceLock) {
  app.quit()
} else {
  app.on('second-instance', (_event, argv) => {
    const deepLink = argv.find((arg) => arg.startsWith(`${DEEP_LINK_SCHEME}://`))
    if (deepLink) handleDeepLink(deepLink)
    if (mainWindow) {
      if (mainWindow.isMinimized()) mainWindow.restore()
      mainWindow.show()
      mainWindow.focus()
    }
  })

  app.on('open-url', (event, url) => {
    event.preventDefault()
    handleDeepLink(url)
  })

  app.on('before-quit', () => {
    isQuitting = true
  })

  app.whenReady().then(() => {
    electronApp.setAppUserModelId('app.maltese.yuki.desktop')

    if (!app.isDefaultProtocolClient(DEEP_LINK_SCHEME)) {
      if (process.defaultApp && process.argv.length >= 2) {
        app.setAsDefaultProtocolClient(DEEP_LINK_SCHEME, process.execPath, [process.argv[1]])
      } else {
        app.setAsDefaultProtocolClient(DEEP_LINK_SCHEME)
      }
    }

    registerAppProtocol(join(__dirname, '../renderer'))
    installScopedCorsBridge()
    registerIpcHandlers()
    createApplicationMenu()
    createTray()

    nativeTheme.on('updated', () => {
      syncWindowChromeTheme(mainWindow, currentThemeSource)
    })

    app.on('browser-window-created', (_, window) => {
      optimizer.watchWindowShortcuts(window)
    })

    createWindow()

    const initialDeepLink = process.argv.find((arg) => arg.startsWith(`${DEEP_LINK_SCHEME}://`))
    if (initialDeepLink) handleDeepLink(initialDeepLink)

    app.on('activate', () => {
      if (BrowserWindow.getAllWindows().length === 0) {
        createWindow()
      } else {
        mainWindow?.show()
      }
    })
  })

  app.on('window-all-closed', () => {
    if (process.platform !== 'darwin' && !tray) {
      app.quit()
    }
  })
}
