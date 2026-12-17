import { isTheme, type Theme } from './theme';

/*
 * The ONLY module allowed to use Web Storage (lint-enforced, BUILD_PLAN §6.3). It keeps the theme
 * and language so the signed-out screens render correctly before the server settings load. Never
 * store anything else here: no user data, no tokens.
 */

const KEY = 'budget.ui-prefs';

export interface UiPrefs {
  theme: Theme;
  locale: string;
}

/** True for a well-formed BCP 47 locale tag. */
export function isLocale(value: unknown): value is string {
  if (typeof value !== 'string' || value.length === 0 || value.length > 35) return false;
  try {
    return Intl.getCanonicalLocales(value).length === 1;
  } catch {
    return false;
  }
}

export function defaultLocale(): string {
  return isLocale(navigator.language) ? navigator.language : 'en-US';
}

export function readUiPrefs(): UiPrefs {
  const fallback: UiPrefs = { theme: 'system', locale: defaultLocale() };
  try {
    const raw = localStorage.getItem(KEY);
    if (!raw) return fallback;
    const parsed = JSON.parse(raw) as Partial<Record<keyof UiPrefs, unknown>> | null;
    return {
      theme: isTheme(parsed?.theme) ? parsed.theme : fallback.theme,
      locale: isLocale(parsed?.locale) ? parsed.locale : fallback.locale,
    };
  } catch {
    return fallback;
  }
}

export function writeUiPrefs(prefs: Partial<UiPrefs>): void {
  try {
    const next = { ...readUiPrefs(), ...prefs };
    localStorage.setItem(KEY, JSON.stringify({ theme: next.theme, locale: next.locale }));
  } catch {
    // Storage may be unavailable (private mode, quota); preferences then reset on reload.
  }
}
