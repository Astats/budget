import { useTranslation } from 'react-i18next';

import { ThemeSelect } from './ThemeSelect';

export function App() {
  const { t } = useTranslation();

  return (
    <div className="flex min-h-svh flex-col">
      <header className="flex items-center justify-between border-b px-4 py-3">
        <span className="font-semibold">{t('app.name')}</span>
        <ThemeSelect />
      </header>
      <main className="flex flex-1 flex-col items-center justify-center gap-2 p-6 text-center">
        <h1 className="text-3xl font-semibold tracking-tight">{t('app.hello')}</h1>
        <p className="text-muted-foreground">{t('app.tagline')}</p>
      </main>
    </div>
  );
}
