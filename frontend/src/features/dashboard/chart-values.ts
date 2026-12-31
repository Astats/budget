import { currencyDecimals } from '@/lib/currencies';

/** Only for the size of a bar: a float is not exact. Amounts people read come from `formatAmount`. */
export function toChartValue(minor: bigint, currency: string): number {
  return Number(minor) / 10 ** currencyDecimals(currency);
}

/** Labels of an axis, for example "1.5K". */
export function formatAxisValue(value: number, locale: string): string {
  return new Intl.NumberFormat(locale, { notation: 'compact', maximumFractionDigits: 1 }).format(
    value,
  );
}

const MAX_BARS = 8;

export interface CategoryAmount {
  key: string;
  name: string;
  color: string | undefined;
  total: bigint;
}

/** The largest categories; the rest becomes one bar, so that the chart stays readable. */
export function foldSmallest(
  rows: readonly CategoryAmount[],
  otherName: string,
): readonly CategoryAmount[] {
  if (rows.length <= MAX_BARS + 1) return rows; // a bar for "others" would take as much room
  const total = rows.slice(MAX_BARS).reduce((sum, row) => sum + row.total, 0n);
  return [...rows.slice(0, MAX_BARS), { key: 'other', name: otherName, color: undefined, total }];
}
