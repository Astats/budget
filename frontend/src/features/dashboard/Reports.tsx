import { lazy, Suspense, type ComponentType, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';

import type { MonthlyTotal } from '@/api/reports';
import { formatMonth } from '@/lib/dates';
import { formatAmount } from '@/lib/money';

import { foldSmallest, type CategoryAmount } from './chart-values';
import type { CategoryChartProps, MonthlyChartProps } from './DashboardCharts';

/*
 * Each report is a drawing and a table with the same amounts. To screen readers the drawing is one
 * image with a summary.
 */

/** After a new release the old file may be gone. The page must not fail because of a drawing. */
function ChartFailed() {
  const { t } = useTranslation();
  return <p className="text-sm text-muted-foreground">{t('dashboard.chartFailed')}</p>;
}

const MonthlyChart = lazy<ComponentType<MonthlyChartProps>>(() =>
  import('./DashboardCharts').then(
    (charts) => ({ default: charts.MonthlyChart }),
    () => ({ default: ChartFailed }),
  ),
);
const CategoryChart = lazy<ComponentType<CategoryChartProps>>(() =>
  import('./DashboardCharts').then(
    (charts) => ({ default: charts.CategoryChart }),
    () => ({ default: ChartFailed }),
  ),
);

function Drawing({ summary, children }: { summary: string; children: ReactNode }) {
  const { t } = useTranslation();
  return (
    <div role="img" aria-label={summary}>
      <Suspense fallback={<p className="h-64 text-sm text-muted-foreground">{t('app.loading')}</p>}>
        {children}
      </Suspense>
    </div>
  );
}

const NUMBER_CELL = 'py-1 pl-2 text-right tabular-nums';

export function MonthlyReport({ months, currency }: MonthlyChartProps) {
  const { t, i18n } = useTranslation();
  const amount = (minor: bigint) => formatAmount(minor, currency, i18n.language);
  const sum = (kind: keyof Omit<MonthlyTotal, 'month'>) =>
    amount(months.reduce((total, month) => total + BigInt(month[kind]), 0n));
  return (
    <div className="grid gap-2">
      <Drawing
        summary={t('dashboard.monthlySummary', { income: sum('income'), expenses: sum('expense') })}
      >
        <MonthlyChart months={months} currency={currency} />
      </Drawing>
      <details>
        <summary className="cursor-pointer rounded text-muted-foreground outline-none focus-visible:ring-3 focus-visible:ring-ring/50">
          {t('dashboard.showTable')}
        </summary>
        <table aria-label={t('dashboard.monthly')} className="mt-2 w-full">
          <thead>
            <tr className="text-muted-foreground">
              <th scope="col" className="py-1 text-left font-medium">
                {t('dashboard.month')}
              </th>
              <th scope="col" className="py-1 pl-2 text-right font-medium">
                {t('dashboard.income')}
              </th>
              <th scope="col" className="py-1 pl-2 text-right font-medium">
                {t('dashboard.expenses')}
              </th>
            </tr>
          </thead>
          <tbody>
            {months.map(({ month, income, expense }) => (
              <tr key={month} className="border-t">
                <th scope="row" className="py-1 text-left font-normal whitespace-nowrap">
                  {formatMonth(month, i18n.language)}
                </th>
                <td className={NUMBER_CELL}>{amount(BigInt(income))}</td>
                <td className={NUMBER_CELL}>{amount(BigInt(expense))}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </details>
    </div>
  );
}

/** The largest first. */
export function CategoryReport({ rows, currency }: CategoryChartProps) {
  const { t, i18n } = useTranslation();
  const amount = (minor: bigint) => formatAmount(minor, currency, i18n.language);
  const [largest] = rows;
  if (!largest) return <p>{t('dashboard.noExpenses', { currency })}</p>;
  return (
    <div className="grid gap-2">
      <Drawing
        summary={t('dashboard.byCategorySummary', {
          name: largest.name,
          amount: amount(largest.total),
        })}
      >
        <CategoryChart
          rows={foldSmallest(rows, t('dashboard.otherCategories'))}
          currency={currency}
        />
      </Drawing>
      <table aria-label={t('dashboard.byCategory')} className="w-full">
        <thead className="sr-only">
          <tr>
            <th scope="col">{t('transactions.category')}</th>
            <th scope="col">{t('dashboard.expenses')}</th>
          </tr>
        </thead>
        <tbody>
          {rows.map(({ key, name, color, total }: CategoryAmount) => (
            <tr key={key} className="border-t">
              <th scope="row" className="py-1 text-left font-normal">
                <span className="flex items-center gap-2">
                  <span
                    aria-hidden
                    className="size-2.5 shrink-0 rounded-sm"
                    style={{ backgroundColor: color }}
                  />
                  <span className="min-w-0 wrap-anywhere">{name}</span>
                </span>
              </th>
              <td className={NUMBER_CELL}>{amount(total)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
