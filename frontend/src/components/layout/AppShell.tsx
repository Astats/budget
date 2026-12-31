import {
  ArrowLeftRight,
  FileSpreadsheet,
  LayoutDashboard,
  LogOut,
  Settings as SettingsIcon,
  Tags,
  type LucideIcon,
} from 'lucide-react';
import { useEffect } from 'react';
import { useTranslation } from 'react-i18next';
import { NavLink, Outlet } from 'react-router';

import { useMe, useSettings, useSignOut } from '@/api/account';
import { errorMessage } from '@/api/error-messages';
import { ToastProvider } from '@/components/Toast';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { SessionExpiry } from '@/features/session/SessionExpiry';
import { useMediaQuery } from '@/hooks/useMediaQuery';
import { changeLocale } from '@/i18n';
import { applyTheme } from '@/lib/theme';
import { writeUiPrefs } from '@/lib/ui-prefs';
import { cn } from '@/lib/utils';

interface NavItem {
  to: string;
  labelKey: string;
  icon: LucideIcon;
}

const NAV_ITEMS: readonly NavItem[] = [
  { to: '/', labelKey: 'nav.dashboard', icon: LayoutDashboard },
  { to: '/transactions', labelKey: 'nav.transactions', icon: ArrowLeftRight },
  { to: '/categories', labelKey: 'nav.categories', icon: Tags },
  { to: '/import-export', labelKey: 'nav.importExport', icon: FileSpreadsheet },
  { to: '/settings', labelKey: 'nav.settings', icon: SettingsIcon },
];

/** Applies theme and language from the server and remembers them for the signed-out screens. */
function useSettingsSync() {
  const { data } = useSettings();
  const theme = data?.settings.theme;
  const locale = data?.settings.locale;
  useEffect(() => {
    if (!theme || !locale) return;
    applyTheme(theme);
    void changeLocale(locale);
    writeUiPrefs({ theme, locale });
  }, [theme, locale]);
}

export function AppShell() {
  const { t } = useTranslation();
  const { data: me } = useMe();
  const signOut = useSignOut();
  useSettingsSync();
  // One navigation in the DOM at a time: sidebar on large screens, bottom bar on small ones.
  const desktop = useMediaQuery('(min-width: 64rem)');

  const signOutButton = (className?: string) => (
    <Button
      type="button"
      variant="outline"
      className={cn(className)}
      disabled={signOut.isPending}
      onClick={() => {
        signOut.mutate();
      }}
    >
      <LogOut aria-hidden /> {t('session.signOut')}
    </Button>
  );

  return (
    <div className="min-h-dvh lg:grid lg:grid-cols-[15rem_1fr]">
      <a
        href="#main"
        className="sr-only z-50 rounded bg-background p-2 focus:not-sr-only focus:absolute focus:top-2 focus:left-2"
      >
        {t('app.skipToContent')}
      </a>
      {desktop && (
        <aside className="sticky top-0 flex h-dvh flex-col border-r bg-sidebar">
          <div className="p-4 text-lg font-semibold">{t('app.name')}</div>
          <nav aria-label={t('nav.main')} className="flex flex-1 flex-col gap-1 px-2">
            {NAV_ITEMS.map((item) => (
              <NavLink
                key={item.to}
                to={item.to}
                end={item.to === '/'}
                className={({ isActive }) =>
                  cn(
                    'flex items-center gap-2 rounded-md px-3 py-2 text-sm hover:bg-sidebar-accent',
                    isActive && 'bg-sidebar-accent font-medium',
                  )
                }
              >
                <item.icon aria-hidden className="size-4" />
                {t(item.labelKey)}
              </NavLink>
            ))}
          </nav>
          <div className="grid gap-2 p-2">
            <p className="truncate px-1 text-sm">{me?.displayName ?? me?.email}</p>
            {signOutButton('w-full')}
          </div>
        </aside>
      )}

      <div className={cn('flex min-h-dvh min-w-0 flex-col', !desktop && 'pb-16')}>
        {!desktop && (
          <header className="flex items-center justify-between border-b px-4 py-2">
            <span className="font-semibold">{t('app.name')}</span>
            {signOutButton()}
          </header>
        )}
        <SessionExpiry />
        {signOut.isError && (
          <Alert variant="destructive" className="m-4 mb-0 w-auto">
            <AlertDescription>{errorMessage(t, signOut.error)}</AlertDescription>
          </Alert>
        )}
        <main id="main" tabIndex={-1} className="mx-auto w-full max-w-5xl flex-1 p-4 outline-none">
          <ToastProvider>
            <Outlet />
          </ToastProvider>
        </main>
      </div>

      {!desktop && (
        <nav
          aria-label={t('nav.main')}
          className="fixed inset-x-0 bottom-0 z-40 flex justify-around border-t bg-background"
        >
          {NAV_ITEMS.map((item) => (
            <NavLink
              key={item.to}
              to={item.to}
              end={item.to === '/'}
              className={({ isActive }) =>
                cn(
                  'flex min-w-0 flex-1 flex-col items-center gap-0.5 px-1 py-2 text-[10px] text-muted-foreground',
                  isActive && 'font-medium text-foreground',
                )
              }
            >
              <item.icon aria-hidden className="size-5" />
              <span className="max-w-full truncate">{t(item.labelKey)}</span>
            </NavLink>
          ))}
        </nav>
      )}
    </div>
  );
}
