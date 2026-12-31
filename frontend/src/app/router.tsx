import { useTranslation } from 'react-i18next';
import { Link, type RouteObject } from 'react-router';

import { AppShell } from '@/components/layout/AppShell';
import { FullScreen } from '@/components/layout/FullScreen';
import { PageHeader } from '@/components/layout/PageHeader';
import { CategoriesPage } from '@/features/categories/CategoriesPage';
import { DashboardPage } from '@/features/dashboard/DashboardPage';
import { SessionGuard } from '@/features/session/SessionGuard';
import { SignedOutPage } from '@/features/session/SignInScreen';
import { SettingsPage } from '@/features/settings/SettingsPage';
import {
  EditTransactionPage,
  NewTransactionPage,
} from '@/features/transactions/TransactionEditorPages';
import { TransactionsPage } from '@/features/transactions/TransactionsPage';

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

/** A bug in a page: the router catches what React would otherwise answer with a blank screen. */
function RouteError() {
  const { t } = useTranslation();
  return (
    <FullScreen>
      <p role="alert" className="text-center">
        {t('errors.generic')}
      </p>
    </FullScreen>
  );
}

export const routes: RouteObject[] = [
  {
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
          { path: 'transactions', element: <TransactionsPage /> },
          { path: 'transactions/new', element: <NewTransactionPage /> },
          { path: 'transactions/:id', element: <EditTransactionPage /> },
          { path: 'categories', element: <CategoriesPage /> },
          { path: 'import-export', element: <ComingSoon titleKey="nav.importExport" /> },
          { path: 'settings', element: <SettingsPage /> },
          { path: '*', element: <NotFound /> },
        ],
      },
    ],
  },
];
