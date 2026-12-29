import {
  resolvePalette,
  type AppPalette,
  type ColorMode,
  type ThemePreference,
} from '@yuki/core';
import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from 'react';

const STORAGE_KEY = 'yuki_theme_preference';

interface ThemeContextValue {
  preference: ThemePreference;
  mode: ColorMode;
  highContrast: boolean;
  palette: AppPalette;
  setPreference: (pref: ThemePreference) => void;
}

const ThemeContext = createContext<ThemeContextValue | null>(null);

function readInitialPreference(): ThemePreference {
  try {
    const saved = window.localStorage.getItem(STORAGE_KEY);
    if (saved === 'light' || saved === 'dark' || saved === 'system') return saved;
  } catch {
    // ignore
  }
  return 'system';
}

function getSystemDark(): boolean {
  if (typeof window === 'undefined' || !window.matchMedia) return false;
  return window.matchMedia('(prefers-color-scheme: dark)').matches;
}

function getSystemHighContrast(): boolean {
  if (typeof window === 'undefined' || !window.matchMedia) return false;
  return window.matchMedia('(prefers-contrast: more)').matches;
}

function syncColorSchemeMeta(pref: ThemePreference): void {
  if (typeof document === 'undefined') return;
  let meta = document.querySelector('meta[name="color-scheme"]');
  if (!meta) {
    meta = document.createElement('meta');
    meta.setAttribute('name', 'color-scheme');
    document.head.appendChild(meta);
  }
  meta.setAttribute('content', pref === 'system' ? 'light dark' : pref);
}

export function AppThemeProvider({ children }: { children: ReactNode }) {
  const [preference, setPreferenceState] = useState<ThemePreference>(readInitialPreference);
  const [systemDark, setSystemDark] = useState<boolean>(getSystemDark);
  const [highContrast, setHighContrast] = useState<boolean>(getSystemHighContrast);

  useEffect(() => {
    if (typeof window === 'undefined' || !window.matchMedia) return;
    const darkMq = window.matchMedia('(prefers-color-scheme: dark)');
    const contrastMq = window.matchMedia('(prefers-contrast: more)');
    const onDarkChange = (e: MediaQueryListEvent) => setSystemDark(e.matches);
    const onContrastChange = (e: MediaQueryListEvent) => setHighContrast(e.matches);
    darkMq.addEventListener('change', onDarkChange);
    contrastMq.addEventListener('change', onContrastChange);
    return () => {
      darkMq.removeEventListener('change', onDarkChange);
      contrastMq.removeEventListener('change', onContrastChange);
    };
  }, []);

  useEffect(() => {
    syncColorSchemeMeta(preference);
    void window.yukiDesktop?.setTheme(preference);
  }, [preference]);

  const setPreference = useCallback((next: ThemePreference) => {
    setPreferenceState(next);
    try {
      window.localStorage.setItem(STORAGE_KEY, next);
    } catch {
      // ignore
    }
    syncColorSchemeMeta(next);
  }, []);

  const mode: ColorMode = preference === 'system' ? (systemDark ? 'dark' : 'light') : preference;
  const palette = resolvePalette(mode, highContrast);

  const value = useMemo(
    () => ({ preference, mode, highContrast, palette, setPreference }),
    [preference, mode, highContrast, palette, setPreference],
  );

  return <ThemeContext.Provider value={value}>{children}</ThemeContext.Provider>;
}

// oxlint-disable-next-line react/only-export-components
export function useAppTheme(): ThemeContextValue {
  const ctx = useContext(ThemeContext);
  if (!ctx) throw new Error('useAppTheme must be used inside AppThemeProvider');
  return ctx;
}
