import {
  appI18n,
  detectSystemLanguage,
  getAppLanguage,
  isAppLanguage,
  translate,
  type AppLanguage,
  type LanguagePreference,
  type TranslationKey,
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

const STORAGE_KEY = 'yuki_language_preference';

interface I18nContextValue {
  preference: LanguagePreference;
  locale: AppLanguage;
  setPreference: (next: LanguagePreference) => Promise<void>;
  t: (key: TranslationKey, values?: Record<string, string | number>) => string;
}

const I18nContext = createContext<I18nContextValue | null>(null);

function readSavedPreference(): LanguagePreference {
  try {
    const raw = window.localStorage.getItem(STORAGE_KEY);
    if (raw === 'system' || isAppLanguage(raw)) return raw;
  } catch {
    // ignore
  }
  return 'system';
}

export function I18nProvider({ children }: { children: ReactNode }) {
  const [preference, setPreferenceState] = useState<LanguagePreference>(readSavedPreference);
  const [locale, setLocale] = useState<AppLanguage>(() => {
    const pref = readSavedPreference();
    const resolved = pref === 'system' ? detectSystemLanguage() : pref;
    if (getAppLanguage() !== resolved) {
      void appI18n.changeLanguage(resolved);
    }
    return resolved;
  });

  useEffect(() => {
    if (typeof document !== 'undefined') {
      document.documentElement.lang = locale;
    }
  }, [locale]);

  const setPreference = useCallback(async (next: LanguagePreference) => {
    const resolved = next === 'system' ? detectSystemLanguage() : next;
    await appI18n.changeLanguage(resolved);
    try {
      window.localStorage.setItem(STORAGE_KEY, next);
    } catch {
      // ignore
    }
    setPreferenceState(next);
    setLocale(resolved);
  }, []);

  const t = useCallback(
    (key: TranslationKey, values?: Record<string, string | number>) => {
      void locale;
      return translate(key, values);
    },
    [locale],
  );

  const value = useMemo(
    () => ({ preference, locale, setPreference, t }),
    [preference, locale, setPreference, t],
  );

  return <I18nContext.Provider value={value}>{children}</I18nContext.Provider>;
}

// oxlint-disable-next-line react/only-export-components
export function useAppTranslation() {
  const ctx = useContext(I18nContext);
  if (!ctx) throw new Error('useAppTranslation must be used inside I18nProvider');
  return { t: ctx.t, locale: ctx.locale };
}

// oxlint-disable-next-line react/only-export-components
export function useLanguageSettings() {
  const ctx = useContext(I18nContext);
  if (!ctx) throw new Error('useLanguageSettings must be used inside I18nProvider');
  return { preference: ctx.preference, locale: ctx.locale, setPreference: ctx.setPreference };
}
