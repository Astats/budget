import { useTranslation } from 'react-i18next';
import { Link, type RouteObject } from 'react-router';

import { AppShell } from '@/components/layout/AppShell';
import { FullScreen } from '@/components/layout/FullScreen';
import { PageHeader } from '@/components/layout/PageHeader';
import { StatusScreen } from '@/components/layout/StatusScreen';
import { Button } from '@/components/ui/button';
import { DashboardPage } from '@/features/dashboard/DashboardPage';
import { SessionGuard } from '@/features/session/SessionGuard';
import { SignedOutPage } from '@/features/session/SignInScreen';
import { reloadPage } from '@/lib/navigation';

/** Stands in for the pages of Steps 3.1–3.3. */
function ComingSoon({ titleKey }: { titleKey: string }) {
  const { t } = useTranslation();
  return (
    <>
      <PageHeader title={t(titleKey)} />
      <p className="text-muted-foreground">{t('app.comingSoon')}</p>
    </>
  );
}

function NotFound() {
  const { t } = useTranslation();
  return (
    <>
      <PageHeader title={t('app.notFound')} />
      <Link className="underline" to="/">
        {t('app.backHome')}
      </Link>
    </>
  );
}

/**
 * A bug in a page, or a page whose code could not be loaded, for example because a new version of the
 * app has replaced it on the server. Reloading helps with the second.
 */
function RouteError() {
  const { t } = useTranslation();
  return (
    <FullScreen>
      <p role="alert" className="text-center">
        {t('errors.generic')}
      </p>
      <Button type="button" className="mt-4 self-center" onClick={reloadPage}>
        {t('common.reload')}
      </Button>
    </FullScreen>
  );
}

function Loading() {
  const { t } = useTranslation();
  return <StatusScreen text={t('app.loading')} />;
}

const transactionEditor = () => import('@/features/transactions/TransactionEditorPages');

/*
 * Pages with `lazy` are files of their own, loaded when somebody first goes there. The start page is
 * not: it would only appear later. Meanwhile the previous page stays, or `hydrateFallbackElement`
 * if there is none.
 */
export const routes: RouteObject[] = [
  {
    hydrateFallbackElement: <Loading />,
    errorElement: <RouteError />,
    children: [
      { path: 'signed-out', element: <SignedOutPage /> },
      {
        element: (
          <SessionGuard>
            <AppShell />
          </SessionGuard>
        ),
        children: [
          { index: true, element: <DashboardPage /> },
          {
            path: 'transactions',
            lazy: async () => ({
              Component: (await import('@/features/transactions/TransactionsPage'))
                .TransactionsPage,
            }),
          },
          {
            path: 'transactions/new',
            lazy: async () => ({ Component: (await transactionEditor()).NewTransactionPage }),
          },
          {
            path: 'transactions/:id',
            lazy: async () => ({ Component: (await transactionEditor()).EditTransactionPage }),
          },
          {
            path: 'categories',
            lazy: async () => ({
              Component: (await import('@/features/categories/CategoriesPage')).CategoriesPage,
            }),
          },
          { path: 'import-export', element: <ComingSoon titleKey="nav.importExport" /> },
          {
            path: 'settings',
            lazy: async () => ({
              Component: (await import('@/features/settings/SettingsPage')).SettingsPage,
            }),
          },
          { path: '*', element: <NotFound /> },
        ],
      },
    ],
  },
];
