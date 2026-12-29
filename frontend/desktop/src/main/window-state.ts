import { app, nativeTheme, screen, type BrowserWindow } from 'electron'
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'

export type ThemePref = 'system' | 'light' | 'dark'

export interface PersistedWindowState {
  width: number
  height: number
  x?: number
  y?: number
  isMaximized?: boolean
  themeSource?: ThemePref
}

const DEFAULT_WIDTH = 860
const DEFAULT_HEIGHT = 620
const MIN_WIDTH = 380
const MIN_HEIGHT = 520

function statePath(): string {
  return join(app.getPath('userData'), 'window-state.json')
}

function clampToPrimaryWorkArea(width: number, height: number): { width: number; height: number } {
  try {
    const { width: waW, height: waH } = screen.getPrimaryDisplay().workAreaSize
    const maxW = Math.max(MIN_WIDTH, Math.floor(waW * 0.85))
    const maxH = Math.max(MIN_HEIGHT, Math.floor(waH * 0.85))
    return {
      width: Math.max(MIN_WIDTH, Math.min(width, maxW)),
      height: Math.max(MIN_HEIGHT, Math.min(height, maxH))
    }
  } catch {
    return { width, height }
  }
}

export function loadWindowState(): PersistedWindowState {
  const defaultDims = clampToPrimaryWorkArea(DEFAULT_WIDTH, DEFAULT_HEIGHT)
  const fallback: PersistedWindowState = {
    width: defaultDims.width,
    height: defaultDims.height,
    themeSource: 'system'
  }
  const file = statePath()
  if (!existsSync(file)) return fallback
  try {
    const raw = JSON.parse(readFileSync(file, 'utf8')) as Partial<PersistedWindowState>
    const rawWidth =
      typeof raw.width === 'number' && raw.width >= MIN_WIDTH
        ? Math.round(raw.width)
        : defaultDims.width
    const rawHeight =
      typeof raw.height === 'number' && raw.height >= MIN_HEIGHT
        ? Math.round(raw.height)
        : defaultDims.height
    const clamped = clampToPrimaryWorkArea(rawWidth, rawHeight)
    const themeSource: ThemePref =
      raw.themeSource === 'light' || raw.themeSource === 'dark' || raw.themeSource === 'system'
        ? raw.themeSource
        : 'system'

    const state: PersistedWindowState = {
      width: clamped.width,
      height: clamped.height,
      isMaximized: Boolean(raw.isMaximized),
      themeSource
    }

    if (typeof raw.x === 'number' && typeof raw.y === 'number') {
      const visible = screen.getAllDisplays().some((d) => {
        const b = d.workArea
        return (
          raw.x! + 120 > b.x &&
          raw.x! < b.x + b.width - 80 &&
          raw.y! + 80 > b.y &&
          raw.y! < b.y + b.height - 80
        )
      })
      if (visible) {
        state.x = Math.round(raw.x)
        state.y = Math.round(raw.y)
      }
    }
    return state
  } catch {
    return fallback
  }
}

export function saveWindowState(win: BrowserWindow, themeSource: ThemePref): void {
  try {
    const isMaximized = win.isMaximized()
    const bounds = isMaximized ? win.getNormalBounds() : win.getBounds()
    const next: PersistedWindowState = {
      width: Math.max(MIN_WIDTH, bounds.width),
      height: Math.max(MIN_HEIGHT, bounds.height),
      x: bounds.x,
      y: bounds.y,
      isMaximized,
      themeSource
    }
    const file = statePath()
    mkdirSync(dirname(file), { recursive: true })
    writeFileSync(file, JSON.stringify(next, null, 2), 'utf8')
  } catch {
    // ignore fs errors on shutdown
  }
}

export function resolveWindowBackground(themeSource: ThemePref): string {
  const isDark =
    themeSource === 'dark' || (themeSource === 'system' && nativeTheme.shouldUseDarkColors)
  return isDark ? '#000000' : '#F2F2F7'
}

export function resolveTitleBarOverlayColors(themeSource: ThemePref): {
  color: string
  symbolColor: string
  height: number
} {
  const isDark =
    themeSource === 'dark' || (themeSource === 'system' && nativeTheme.shouldUseDarkColors)
  return {
    color: '#00000000',
    symbolColor: isDark ? '#FFFFFF' : '#1C1C1E',
    height: 47
  }
}
