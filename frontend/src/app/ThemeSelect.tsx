import { useId } from 'react';
import { useTranslation } from 'react-i18next';

import { isTheme, THEMES } from '@/lib/theme';

import { useTheme } from './ThemeProvider';

/** Native <select>: accessible by default and injects no styles (CSP, BUILD_PLAN §6.3). */
export function ThemeSelect() {
  const { t } = useTranslation();
  const { theme, setTheme } = useTheme();
  const id = useId();

  return (
    <div className="flex items-center gap-2 text-sm">
      <label htmlFor={id}>{t('theme.label')}</label>
      <select
        id={id}
        className="h-8 rounded-lg border border-input bg-background px-2"
        value={theme}
        onChange={(event) => {
          if (isTheme(event.target.value)) setTheme(event.target.value);
        }}
      >
        {THEMES.map((option) => (
          <option key={option} value={option}>
            {t(`theme.${option}`)}
          </option>
        ))}
      </select>
    </div>
  );
}
