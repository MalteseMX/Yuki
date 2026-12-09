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
import { useColorScheme } from 'react-native';
import { PALETTES, type AppPalette, type ColorMode, type ThemePreference } from '@/theme/tokens';

const THEME_STORAGE_KEY = 'yuki_app_theme_pref';

interface AppThemeContextValue {
  preference: ThemePreference;
  mode: ColorMode;
  palette: AppPalette;
  setPreference: (next: ThemePreference) => void;
}

const AppThemeContext = createContext<AppThemeContextValue>({
  preference: 'system',
  mode: 'light',
  palette: PALETTES.light,
  setPreference: () => undefined,
});

export function AppThemeProvider({ children }: { children: ReactNode }) {
  const systemScheme = useColorScheme();
  const [preference, setPreferenceState] = useState<ThemePreference>('system');

  useEffect(() => {
    AsyncStorage.getItem(THEME_STORAGE_KEY)
      .then((val) => {
        if (val === 'light' || val === 'dark' || val === 'system') {
          setPreferenceState(val);
        }
      })
      .catch(() => undefined);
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
      palette: PALETTES[mode],
      setPreference,
    }),
    [mode, preference, setPreference],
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
