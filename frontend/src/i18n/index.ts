import i18n, { type Resource, type ResourceLanguage } from 'i18next';
import { initReactI18next } from 'react-i18next';

/**
 * Translation files are discovered automatically: adding `locales/<lang>.json` adds a language
 * without code changes. English is the fallback for missing keys.
 */
const files = import.meta.glob<{ default: ResourceLanguage }>('./locales/*.json', { eager: true });

export const resources: Resource = Object.fromEntries(
  Object.entries(files).map(([path, mod]) => [
    path.replace(/^.*\/([\w-]+)\.json$/, '$1'),
    { translation: mod.default },
  ]),
);

export function initI18n(locale: string) {
  void i18n.use(initReactI18next).init({
    resources,
    lng: locale,
    fallbackLng: 'en',
    load: 'languageOnly',
    // React escapes rendered text; i18next must not escape it a second time.
    interpolation: { escapeValue: false },
    returnNull: false,
    initAsync: false,
  });
  document.documentElement.lang = locale;
  return i18n;
}

export { i18n };
