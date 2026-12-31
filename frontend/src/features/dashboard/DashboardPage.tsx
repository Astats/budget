import { Plus } from 'lucide-react';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useSearchParams } from 'react-router';

import { useSettings } from '@/api/account';
import { useCategories } from '@/api/categories';
import {
  useExpensesByCategory,
  useMonthlyTotals,
  useTotals,
  type PeriodTotals,
} from '@/api/reports';
import { useLatestTransactions } from '@/api/transactions';
import { NativeSelect } from '@/components/form/Field';
import { PageHeader } from '@/components/layout/PageHeader';
import { QueryStatus } from '@/components/QueryStatus';
import { buttonVariants } from '@/components/ui/button';
import { Card, CardAction, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { DATE_PRESETS, formatDate, presetRange, toIsoDate, type DateRange } from '@/lib/dates';
import { formatAmount } from '@/lib/money';
import { cn } from '@/lib/utils';

import { TransactionCards } from '../transactions/TransactionRows';
import { CategoryReport, MonthlyReport } from './Reports';

const DEFAULT_PERIOD = 'this-month';

function Section({
  title,
  action,
  className,
  children,
}: {
  title: string;
  action?: ReactNode;
  className?: string;
  children: ReactNode;
}) {
  return (
    <Card className={cn('min-w-0', className)}>
      <CardHeader>
        <CardTitle>
          <h2>{title}</h2>
        </CardTitle>
        {action && <CardAction>{action}</CardAction>}
      </CardHeader>
      <CardContent>{children}</CardContent>
    </Card>
  );
}

function Tiles({ totals }: { totals: PeriodTotals }) {
  const { t, i18n } = useTranslation();
  const { currency } = totals;
  return (
    <dl className="grid gap-3 sm:grid-cols-3">
      {(['income', 'expense', 'balance'] as const).map((field) => {
        const minor = BigInt(totals[field]);
        return (
          <div key={field} className="min-w-0 rounded-xl bg-card p-3 ring-1 ring-foreground/10">
            <dt className="text-sm text-muted-foreground">
              {t(`dashboard.tile.${field}`, { currency })}
            </dt>
            <dd
              className={cn(
                'text-2xl font-semibold wrap-anywhere tabular-nums',
                minor < 0n && 'text-destructive',
              )}
            >
              {formatAmount(minor, currency, i18n.language)}
            </dd>
          </div>
        );
      })}
    </dl>
  );
}

/*
 * Each section shows its report, or why there is none. That includes a failed refresh: the amounts from
 * before a change would look like the current ones.
 */

function Totals({ range, baseCurrency }: { range: DateRange; baseCurrency: string }) {
  const { t } = useTranslation();
  const totals = useTotals(range);
  if (!totals.data || totals.isError) return <QueryStatus query={totals} />;
  const nothing = { currency: baseCurrency, income: '0', expense: '0', balance: '0' };
  return (
    <section
      aria-label={t('dashboard.totals')}
      aria-busy={totals.isPlaceholderData}
      className="grid gap-3"
    >
      {(totals.data.length > 0 ? totals.data : [nothing]).map((item) => (
        <Tiles key={item.currency} totals={item} />
      ))}
    </section>
  );
}

function ExpensesByCategory({ range, currency }: { range: DateRange; currency: string }) {
  const { t } = useTranslation();
  const expenses = useExpensesByCategory(range);
  const categories = useCategories();
  if (!expenses.data || expenses.isError) return <QueryStatus query={expenses} />;
  if (!categories.data) return <QueryStatus query={categories} />;
  const rows = expenses.data
    .filter((item) => item.currency === currency)
    .map(({ categoryId, total }) => {
      const category = categories.data.find(({ id }) => id === categoryId);
      return {
        key: categoryId,
        name: category?.name ?? t('transactions.unknownCategory'),
        color: category?.color,
        total: BigInt(total),
      };
    });
  return (
    <div aria-busy={expenses.isPlaceholderData}>
      <CategoryReport rows={rows} currency={currency} />
    </div>
  );
}

function LastMonths({ currency }: { currency: string }) {
  const months = useMonthlyTotals(currency);
  if (!months.data || months.isError) return <QueryStatus query={months} />;
  return <MonthlyReport months={months.data} currency={currency} />;
}

function RecentTransactions() {
  const { t } = useTranslation();
  const latest = useLatestTransactions();
  const categories = useCategories();
  if (!latest.data || latest.isError) return <QueryStatus query={latest} />;
  if (!categories.data) return <QueryStatus query={categories} />;
  if (latest.data.items.length === 0) return <p>{t('transactions.empty')}</p>;
  const rows = latest.data.items.map((transaction) => ({
    ...transaction,
    category: categories.data.find(({ id }) => id === transaction.categoryId),
  }));
  return <TransactionCards rows={rows} label={t('dashboard.recent')} />;
}

export function DashboardPage() {
  const { t, i18n } = useTranslation();
  const [searchParams, setSearchParams] = useSearchParams();
  // Anyone can write an address, so another period than these is as good as none.
  const period =
    DATE_PRESETS.find((preset) => preset === searchParams.get('period')) ?? DEFAULT_PERIOD;
  const range = presetRange(period, toIsoDate(new Date()));
  const settings = useSettings();
  const baseCurrency = settings.data?.settings.baseCurrency;

  return (
    <>
      <PageHeader
        title={t('nav.dashboard')}
        actions={
          <>
            <NativeSelect
              aria-label={t('dashboard.period')}
              className="w-auto"
              value={period}
              onChange={({ target }) => {
                setSearchParams(target.value === DEFAULT_PERIOD ? {} : { period: target.value }, {
                  replace: true,
                });
              }}
            >
              {DATE_PRESETS.map((preset) => (
                <option key={preset} value={preset}>
                  {t(`periods.${preset}`)}
                </option>
              ))}
            </NativeSelect>
            <Link to="/transactions/new" className={cn(buttonVariants())}>
              <Plus aria-hidden /> {t('pages.newTransaction')}
            </Link>
          </>
        }
      />
      <p className="mb-3 text-sm text-muted-foreground">
        {formatDate(range.dateFrom, i18n.language)} – {formatDate(range.dateTo, i18n.language)}
      </p>
      {baseCurrency ? (
        <div className="grid gap-4">
          <Totals range={range} baseCurrency={baseCurrency} />
          <div className="grid items-start gap-4 lg:grid-cols-2">
            <Section title={t('dashboard.byCategoryIn', { currency: baseCurrency })}>
              <ExpensesByCategory range={range} currency={baseCurrency} />
            </Section>
            <Section title={t('dashboard.monthlyIn', { currency: baseCurrency })}>
              <LastMonths currency={baseCurrency} />
            </Section>
            <Section
              title={t('dashboard.recent')}
              className="lg:col-span-2"
              action={
                <Link className="underline-offset-4 hover:underline" to="/transactions">
                  {t('dashboard.viewAll')}
                </Link>
              }
            >
              <RecentTransactions />
            </Section>
          </div>
        </div>
      ) : (
        <QueryStatus query={settings} />
      )}
    </>
  );
}
