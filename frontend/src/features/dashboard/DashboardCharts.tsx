import { useTranslation } from 'react-i18next';
import {
  Bar,
  BarChart,
  CartesianGrid,
  Legend,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts';

import type { MonthlyTotal } from '@/api/reports';
import { formatMonth } from '@/lib/dates';
import { formatAmount } from '@/lib/money';

import { formatAxisValue, toChartValue, type CategoryAmount } from './chart-values';

/*
 * Only the drawings, and the only module that imports Recharts: it is loaded when it is needed. They
 * can't be focused, because the tables next to them say the same (Reports.tsx).
 */

const INCOME = 'var(--chart-income)';
const EXPENSE = 'var(--chart-expense)';
const TICK = { fill: 'var(--muted-foreground)', fontSize: 12 };
const GRID = 'var(--border)';
const CURSOR = { fill: 'var(--muted)', stroke: 'none' };
/** Until the real size is known. */
const INITIAL_SIZE = { width: 480, height: 256 };
const BAR_ROOM = 34;
const AXIS_ROOM = 32;
const MAX_NAME = 14;

const shorten = (name: string) => {
  const characters = Array.from(name);
  return characters.length > MAX_NAME ? `${characters.slice(0, MAX_NAME - 1).join('')}…` : name;
};

function TooltipBox({
  title,
  lines,
}: {
  title: string;
  lines: readonly { label: string; amount: string; color: string }[];
}) {
  return (
    <div className="max-w-64 rounded-md border bg-popover px-3 py-2 text-xs text-popover-foreground shadow-md">
      <p className="mb-1 font-medium break-words">{title}</p>
      {lines.map(({ label, amount, color }) => (
        <p key={label} className="flex items-center gap-2">
          <span className="size-2 rounded-sm" style={{ backgroundColor: color }} />
          <span className="text-muted-foreground">{label}</span>
          <span className="ml-auto tabular-nums">{amount}</span>
        </p>
      ))}
    </div>
  );
}

export interface MonthlyChartProps {
  months: readonly MonthlyTotal[];
  currency: string;
}

export function MonthlyChart({ months, currency }: MonthlyChartProps) {
  const { t, i18n } = useTranslation();
  const locale = i18n.language;
  const data = months.map(({ month, income, expense }) => ({
    month,
    income: toChartValue(BigInt(income), currency),
    expense: toChartValue(BigInt(expense), currency),
  }));
  return (
    <div className="h-64">
      <ResponsiveContainer width="100%" height="100%" initialDimension={INITIAL_SIZE}>
        <BarChart
          data={data}
          accessibilityLayer={false}
          barGap={2}
          barCategoryGap="20%"
          margin={{ top: 8, right: 8, bottom: 0, left: 0 }}
        >
          <CartesianGrid vertical={false} stroke={GRID} />
          <XAxis
            dataKey="month"
            tickFormatter={(month: string) => formatMonth(month, locale)}
            tick={TICK}
            tickLine={false}
            axisLine={{ stroke: GRID }}
          />
          <YAxis
            tickFormatter={(value: number) => formatAxisValue(value, locale)}
            tick={TICK}
            tickLine={false}
            axisLine={false}
            width={56}
          />
          <Tooltip
            cursor={CURSOR}
            isAnimationActive={false}
            content={({ active, label }) => {
              const item = months.find(({ month }) => month === label);
              if (!active || !item) return null;
              const amount = (minor: string) => formatAmount(BigInt(minor), currency, locale);
              return (
                <TooltipBox
                  title={formatMonth(item.month, locale)}
                  lines={[
                    { label: t('dashboard.income'), amount: amount(item.income), color: INCOME },
                    {
                      label: t('dashboard.expenses'),
                      amount: amount(item.expense),
                      color: EXPENSE,
                    },
                  ]}
                />
              );
            }}
          />
          <Legend
            iconType="square"
            iconSize={10}
            itemSorter={null}
            formatter={(name: string) => <span className="text-xs text-foreground">{name}</span>}
          />
          <Bar
            dataKey="income"
            name={t('dashboard.income')}
            fill={INCOME}
            radius={[4, 4, 0, 0]}
            maxBarSize={18}
            isAnimationActive={false}
          />
          <Bar
            dataKey="expense"
            name={t('dashboard.expenses')}
            fill={EXPENSE}
            radius={[4, 4, 0, 0]}
            maxBarSize={18}
            isAnimationActive={false}
          />
        </BarChart>
      </ResponsiveContainer>
    </div>
  );
}

export interface CategoryChartProps {
  rows: readonly CategoryAmount[];
  currency: string;
}

/** All bars have one color: the categories' own ones are the user's choice, and may be alike or too light. */
export function CategoryChart({ rows, currency }: CategoryChartProps) {
  const { t, i18n } = useTranslation();
  const locale = i18n.language;
  const find = (key: unknown) => rows.find((row) => row.key === key);
  const data = rows.map(({ key, total }) => ({ key, value: toChartValue(total, currency) }));
  return (
    // React sets this through the CSSOM, which `style-src 'self'` allows, unlike a style attribute.
    <div style={{ height: rows.length * BAR_ROOM + AXIS_ROOM }}>
      <ResponsiveContainer width="100%" height="100%" initialDimension={INITIAL_SIZE}>
        <BarChart
          data={data}
          layout="vertical"
          accessibilityLayer={false}
          margin={{ top: 0, right: 16, bottom: 0, left: 0 }}
        >
          <CartesianGrid horizontal={false} stroke={GRID} />
          <XAxis
            type="number"
            tickFormatter={(value: number) => formatAxisValue(value, locale)}
            tick={TICK}
            tickLine={false}
            axisLine={false}
          />
          <YAxis
            type="category"
            dataKey="key"
            tickFormatter={(key: string) => shorten(find(key)?.name ?? '')}
            interval={0}
            tick={TICK}
            tickLine={false}
            axisLine={false}
            width={110}
          />
          <Tooltip
            cursor={CURSOR}
            isAnimationActive={false}
            content={({ active, label }) => {
              const row = find(label);
              if (!active || !row) return null;
              const amount = formatAmount(row.total, currency, locale);
              return (
                <TooltipBox
                  title={row.name}
                  lines={[{ label: t('dashboard.expenses'), amount, color: EXPENSE }]}
                />
              );
            }}
          />
          <Bar
            dataKey="value"
            fill={EXPENSE}
            radius={[0, 4, 4, 0]}
            maxBarSize={20}
            isAnimationActive={false}
          />
        </BarChart>
      </ResponsiveContainer>
    </div>
  );
}
