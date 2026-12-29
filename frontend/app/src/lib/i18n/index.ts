import { getLocales } from 'expo-localization';
import {
  APP_LANGUAGES,
  appI18n,
  getAppLanguage,
  isAppLanguage,
  resolveAppLanguage,
  translate,
  type AppLanguage,
  type LanguagePreference,
  type TranslationKey,
} from '@yuki/core/i18n';

try {
  const detected = resolveAppLanguage(getLocales().map(({ languageTag }) => languageTag));
  if (appI18n.language !== detected) {
    void appI18n.changeLanguage(detected);
  }
} catch {
  // ignore in non-device environments
}

export {
  APP_LANGUAGES,
  appI18n,
  getAppLanguage,
  isAppLanguage,
  resolveAppLanguage,
  translate,
  type AppLanguage,
  type LanguagePreference,
  type TranslationKey,
};
