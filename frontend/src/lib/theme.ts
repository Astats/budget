export const THEMES = ['light', 'dark', 'system'] as const;
export type Theme = (typeof THEMES)[number];

export function isTheme(value: unknown): value is Theme {
  return typeof value === 'string' && (THEMES as readonly string[]).includes(value);
}

const DARK_QUERY = '(prefers-color-scheme: dark)';
let mediaListener: (() => void) | null = null;

/**
 * Applies light/dark/system by toggling the `dark` class on <html>. Classes, not inline styles, so
 * the strict CSP (style-src 'self') holds. `system` follows the OS setting live.
 */
export function applyTheme(theme: Theme): void {
  const media = window.matchMedia(DARK_QUERY);
  const update = () => {
    const dark = theme === 'dark' || (theme === 'system' && media.matches);
    document.documentElement.classList.toggle('dark', dark);
    document.documentElement.dataset.theme = dark ? 'dark' : 'light';
  };
  if (mediaListener) media.removeEventListener('change', mediaListener);
  mediaListener = theme === 'system' ? update : null;
  if (mediaListener) media.addEventListener('change', mediaListener);
  update();
}
