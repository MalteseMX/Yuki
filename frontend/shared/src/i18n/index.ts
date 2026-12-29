import { createInstance } from 'i18next';
import de from './locales/de.json';
import en from './locales/en.json';
import fr from './locales/fr.json';
import ja from './locales/ja.json';
import ko from './locales/ko.json';
import ru from './locales/ru.json';
import zhCN from './locales/zh-CN.json';
import zhTW from './locales/zh-TW.json';

export const APP_LANGUAGES = {
  en: 'English',
  'zh-CN': '简体中文',
  'zh-TW': '繁體中文',
  ja: '日本語',
  ko: '한국어',
  fr: 'Français',
  de: 'Deutsch',
  ru: 'Русский',
} as const;

export type AppLanguage = keyof typeof APP_LANGUAGES;
export type LanguagePreference = 'system' | AppLanguage;

export function isAppLanguage(value: string | null | undefined): value is AppLanguage {
  return typeof value === 'string' && Object.hasOwn(APP_LANGUAGES, value);
}

export function resolveAppLanguage(locales: readonly string[]): AppLanguage {
  for (const tag of locales) {
    const parts = tag.replace(/_/g, '-').toLowerCase().split('-').filter(Boolean);
    const language = parts[0];
    if (
      language === 'en' ||
      language === 'ja' ||
      language === 'ko' ||
      language === 'fr' ||
      language === 'de' ||
      language === 'ru'
    ) {
      return language;
    }
    if (language === 'zh') {
      const subtags = parts.slice(1);
      if (subtags.includes('hant')) return 'zh-TW';
      if (subtags.includes('hans')) return 'zh-CN';
      if (subtags.some((part) => ['tw', 'hk', 'mo'].includes(part))) return 'zh-TW';
      return 'zh-CN';
    }
  }
  return 'en';
}

type CatalogKey = keyof typeof en;
type StripPlural<Key> = Key extends `${infer Base}_${'one' | 'other'}` ? Base : Key;
export type TranslationKey = StripPlural<CatalogKey>;

const catalogs: Record<AppLanguage, Record<CatalogKey, string>> = {
  en,
  'zh-CN': zhCN,
  'zh-TW': zhTW,
  ja,
  ko,
  fr,
  de,
  ru,
};

export function detectSystemLanguage(): AppLanguage {
  try {
    if (typeof navigator !== 'undefined') {
      const langs =
        Array.isArray(navigator.languages) && navigator.languages.length > 0
          ? navigator.languages
          : navigator.language
            ? [navigator.language]
            : [];
      if (langs.length > 0) return resolveAppLanguage(langs);
    }
  } catch {
    // ignore
  }
  return 'en';
}

export const appI18n = createInstance();

void appI18n.init({
  resources: {
    en: { translation: catalogs.en },
    'zh-CN': { translation: catalogs['zh-CN'] },
    'zh-TW': { translation: catalogs['zh-TW'] },
    ja: { translation: catalogs.ja },
    ko: { translation: catalogs.ko },
    fr: { translation: catalogs.fr },
    de: { translation: catalogs.de },
    ru: { translation: catalogs.ru },
  },
  lng: detectSystemLanguage(),
  fallbackLng: 'en',
  supportedLngs: Object.keys(APP_LANGUAGES),
  load: 'currentOnly',
  keySeparator: false,
  initAsync: false,
  interpolation: { escapeValue: false },
});

export function getAppLanguage(): AppLanguage {
  const language = appI18n.resolvedLanguage ?? null;
  return isAppLanguage(language) ? language : 'en';
}

export function translate(key: TranslationKey, values?: Record<string, string | number>): string {
  return appI18n.t(key, values ?? {});
}
