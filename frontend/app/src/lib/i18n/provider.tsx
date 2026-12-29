import AsyncStorage from '@react-native-async-storage/async-storage';
import { getLocales, useLocales } from 'expo-localization';
import { createContext, useCallback, useContext, useEffect, useState, type ReactNode } from 'react';
import { AppState } from 'react-native';
import { I18nextProvider, useTranslation } from 'react-i18next';
import {
  appI18n,
  getAppLanguage,
  isAppLanguage,
  resolveAppLanguage,
  type AppLanguage,
  type translate,
} from './index';

const LANGUAGE_STORAGE_KEY = 'yuki_app_language';

export type LanguagePreference = AppLanguage | 'system';

interface LanguageSettings {
  preference: LanguagePreference;
  setPreference: (preference: LanguagePreference) => Promise<void>;
}

const LanguageSettingsContext = createContext<LanguageSettings | null>(null);

function applyLanguage(preference: LanguagePreference) {
  const language =
    preference === 'system'
      ? resolveAppLanguage(getLocales().map(({ languageTag }) => languageTag))
      : preference;
  if (appI18n.language !== language) {
    void appI18n.changeLanguage(language);
  }
}

export function AppLanguageProvider({ children }: { children: ReactNode }) {
  const [preference, setPreference] = useState<LanguagePreference>('system');
  const locales = useLocales();

  useEffect(() => {
    let active = true;
    const restorePreference = async () => {
      const stored = await AsyncStorage.getItem(LANGUAGE_STORAGE_KEY).catch(() => null);
      if (!active) return;
      const normalized =
        stored === 'zh-Hans'
          ? 'zh-CN'
          : stored === 'zh-Hant'
            ? 'zh-TW'
            : stored;
      const initial: LanguagePreference = isAppLanguage(normalized) ? normalized : 'system';
      applyLanguage(initial);
      setPreference(initial);
    };
    void restorePreference();
    return () => {
      active = false;
    };
  }, []);

  useEffect(() => {
    applyLanguage(preference);
    const subscription = AppState.addEventListener('change', (state) => {
      if (state === 'active') applyLanguage(preference);
    });
    return () => subscription.remove();
  }, [locales, preference]);

  const updatePreference = useCallback(
    async (next: LanguagePreference) => {
      if (next === preference) return;
      if (next === 'system') {
        await AsyncStorage.removeItem(LANGUAGE_STORAGE_KEY);
      } else {
        await AsyncStorage.setItem(LANGUAGE_STORAGE_KEY, next);
      }
      applyLanguage(next);
      setPreference(next);
    },
    [preference],
  );

  return (
    <I18nextProvider i18n={appI18n as unknown as Parameters<typeof I18nextProvider>[0]['i18n']}>
      <LanguageSettingsContext.Provider value={{ preference, setPreference: updatePreference }}>
        {children}
      </LanguageSettingsContext.Provider>
    </I18nextProvider>
  );
}

export function useLanguageSettings(): LanguageSettings {
  const settings = useContext(LanguageSettingsContext);
  if (!settings) throw new Error('AppLanguageProvider is missing');
  return settings;
}

export function useAppTranslation() {
  const { t } = useTranslation();
  const translateForRender = useCallback<typeof translate>(
    (key, values) => t(key, values ?? {}),
    [t],
  );
  return { t: translateForRender, locale: getAppLanguage() };
}
