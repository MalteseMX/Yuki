import { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react'
import type { ReactNode } from 'react'

export type ColorSchemePreference = 'system' | 'light' | 'dark'
export type ResolvedColorScheme = 'light' | 'dark'

const STORAGE_KEY = 'color-scheme'

function readStoredPreference(): ColorSchemePreference {
  try {
    const val = window.localStorage.getItem(STORAGE_KEY)
    if (val === 'light' || val === 'dark') {
      return val
    }
  } catch {
    // Ignore storage access errors in restricted contexts.
  }
  return 'system'
}

function readSystemScheme(): ResolvedColorScheme {
  if (typeof window === 'undefined' || !window.matchMedia) {
    return 'light'
  }
  return window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light'
}

function syncDocumentMeta(preference: ColorSchemePreference, resolved: ResolvedColorScheme) {
  const colorSchemeMeta = document.querySelector('meta[name="color-scheme"]')
  const metaContent = preference === 'system' ? 'light dark' : preference
  if (colorSchemeMeta) {
    colorSchemeMeta.setAttribute('content', metaContent)
  }

  // Keep browser chrome theme-color aligned with explicit overrides as well.
  const themeColor = resolved === 'dark' ? '#000000' : '#f2f2f7'
  let dynamicThemeMeta = document.querySelector('meta[name="theme-color"][data-dynamic="true"]')
  if (preference === 'system') {
    dynamicThemeMeta?.remove()
  } else {
    if (!dynamicThemeMeta) {
      dynamicThemeMeta = document.createElement('meta')
      dynamicThemeMeta.setAttribute('name', 'theme-color')
      dynamicThemeMeta.setAttribute('data-dynamic', 'true')
      document.head.appendChild(dynamicThemeMeta)
    }
    dynamicThemeMeta.setAttribute('content', themeColor)
  }
}

interface ColorSchemeContextValue {
  preference: ColorSchemePreference
  systemScheme: ResolvedColorScheme
  resolvedScheme: ResolvedColorScheme
  setPreference: (next: ColorSchemePreference) => void
  /**
   * Smart two-state toggle (Modern Web Guidance dark-mode-toggle):
   * Switches to the opposite of the currently rendered scheme; if that matches the OS
   * preference, clears the stored override so the app resumes following the system.
   */
  toggleScheme: () => void
}

const ColorSchemeContext = createContext<ColorSchemeContextValue | null>(null)

export function ColorSchemeProvider({ children }: { children: ReactNode }) {
  const [preference, setPreferenceState] = useState<ColorSchemePreference>(readStoredPreference)
  const [systemScheme, setSystemScheme] = useState<ResolvedColorScheme>(readSystemScheme)

  const resolvedScheme: ResolvedColorScheme =
    preference === 'system' ? systemScheme : preference

  useEffect(() => {
    syncDocumentMeta(preference, resolvedScheme)
  }, [preference, resolvedScheme])

  useEffect(() => {
    if (!window.matchMedia) return
    const media = window.matchMedia('(prefers-color-scheme: dark)')
    const onChange = (e: MediaQueryListEvent) => {
      setSystemScheme(e.matches ? 'dark' : 'light')
    }
    media.addEventListener('change', onChange)
    return () => media.removeEventListener('change', onChange)
  }, [])

  useEffect(() => {
    const onStorage = (e: StorageEvent) => {
      if (e.key === STORAGE_KEY) {
        setPreferenceState(
          e.newValue === 'light' || e.newValue === 'dark' ? e.newValue : 'system',
        )
      }
    }
    window.addEventListener('storage', onStorage)
    return () => window.removeEventListener('storage', onStorage)
  }, [])

  const setPreference = useCallback((next: ColorSchemePreference) => {
    setPreferenceState(next)
    try {
      if (next === 'system') {
        window.localStorage.removeItem(STORAGE_KEY)
      } else {
        window.localStorage.setItem(STORAGE_KEY, next)
      }
    } catch {
      // Theme still applies to current session even if persistence fails.
    }
  }, [])

  const toggleScheme = useCallback(() => {
    const target: ResolvedColorScheme = resolvedScheme === 'dark' ? 'light' : 'dark'
    if (target === systemScheme) {
      setPreference('system')
    } else {
      setPreference(target)
    }
  }, [resolvedScheme, systemScheme, setPreference])

  const value = useMemo<ColorSchemeContextValue>(
    () => ({
      preference,
      systemScheme,
      resolvedScheme,
      setPreference,
      toggleScheme,
    }),
    [preference, systemScheme, resolvedScheme, setPreference, toggleScheme],
  )

  return <ColorSchemeContext.Provider value={value}>{children}</ColorSchemeContext.Provider>
}

export function useColorScheme(): ColorSchemeContextValue {
  const ctx = useContext(ColorSchemeContext)
  if (!ctx) {
    throw new Error('useColorScheme must be used inside ColorSchemeProvider')
  }
  return ctx
}
