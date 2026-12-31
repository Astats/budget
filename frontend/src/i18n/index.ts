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

/** Locales offered in the settings. They decide number and date formats; texts use the closest translation. */
export const LOCALE_OPTIONS: readonly string[] = [
  'en-US',
  'en-GB',
  'de-DE',
  'fr-FR',
  'es-ES',
  'it-IT',
  'lv-LV',
  'ja-JP',
];

/** Screen readers pronounce by this, so it names the language of the texts, not the locale. */
function updateDocumentLanguage(): void {
  document.documentElement.lang = i18n.resolvedLanguage ?? 'en';
}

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
  updateDocumentLanguage();
  return i18n;
}

export async function changeLocale(locale: string): Promise<void> {
  if (i18n.language === locale) return;
  await i18n.changeLanguage(locale);
  updateDocumentLanguage();
}

export { i18n };
