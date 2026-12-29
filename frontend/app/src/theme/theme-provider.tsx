import AsyncStorage from '@react-native-async-storage/async-storage';
import { StatusBar } from 'expo-status-bar';
import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from 'react';
import { AccessibilityInfo, useColorScheme } from 'react-native';
import {
  PALETTES,
  resolvePalette,
  type AppPalette,
  type ColorMode,
  type ThemePreference,
} from '@/theme/tokens';

const THEME_STORAGE_KEY = 'yuki_app_theme_pref';

interface AppThemeContextValue {
  preference: ThemePreference;
  mode: ColorMode;
  reduceTransparency: boolean;
  palette: AppPalette;
  setPreference: (next: ThemePreference) => void;
}

const AppThemeContext = createContext<AppThemeContextValue>({
  preference: 'system',
  mode: 'light',
  reduceTransparency: false,
  palette: PALETTES.light,
  setPreference: () => undefined,
});

export function AppThemeProvider({ children }: { children: ReactNode }) {
  const systemScheme = useColorScheme();
  const [preference, setPreferenceState] = useState<ThemePreference>('system');
  const [reduceTransparency, setReduceTransparency] = useState(false);

  useEffect(() => {
    AsyncStorage.getItem(THEME_STORAGE_KEY)
      .then((val) => {
        if (val === 'light' || val === 'dark' || val === 'system') {
          setPreferenceState(val);
        }
      })
      .catch(() => undefined);
  }, []);

  useEffect(() => {
    let active = true;
    AccessibilityInfo.isReduceTransparencyEnabled()
      .then((enabled) => {
        if (active) setReduceTransparency(Boolean(enabled));
      })
      .catch(() => undefined);

    const sub = AccessibilityInfo.addEventListener(
      'reduceTransparencyChanged',
      (enabled) => {
        setReduceTransparency(Boolean(enabled));
      },
    );
    return () => {
      active = false;
      sub.remove();
    };
  }, []);

  const setPreference = useCallback((next: ThemePreference) => {
    setPreferenceState(next);
    AsyncStorage.setItem(THEME_STORAGE_KEY, next).catch(() => undefined);
  }, []);

  const mode: ColorMode =
    preference === 'system' ? (systemScheme === 'dark' ? 'dark' : 'light') : preference;

  const value = useMemo<AppThemeContextValue>(
    () => ({
      preference,
      mode,
      reduceTransparency,
      palette: resolvePalette(mode, reduceTransparency),
      setPreference,
    }),
    [mode, preference, reduceTransparency, setPreference],
  );

  return (
    <AppThemeContext.Provider value={value}>
      <StatusBar style={mode === 'dark' ? 'light' : 'dark'} />
      {children}
    </AppThemeContext.Provider>
  );
}

export function useAppTheme() {
  return useContext(AppThemeContext);
}
