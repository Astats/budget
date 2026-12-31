import { keepPreviousData, useQuery } from '@tanstack/react-query';

import type { DateRange } from '@/lib/dates';

import { api } from './client';
import { TRANSACTIONS_KEY } from './query-keys';
import type { components } from './schema';

export type PeriodTotals = components['schemas']['PeriodTotals'];
export type CategoryTotal = components['schemas']['CategoryTotal'];
export type MonthlyTotal = components['schemas']['MonthlyTotal'];

/** Reports are sums of transactions, so whatever outdates the lists of transactions outdates them too. */
const REPORTS_KEY = [...TRANSACTIONS_KEY, 'reports'] as const;

/** One item per currency. Until those of another period have arrived, the last ones stay. */
export function useTotals({ dateFrom, dateTo }: DateRange) {
  return useQuery({
    queryKey: [...REPORTS_KEY, 'totals', dateFrom, dateTo],
    placeholderData: keepPreviousData,
    queryFn: async ({ signal }) => {
      const { data } = await api.GET('/api/v1/reports/totals', {
        params: { query: { dateFrom, dateTo } },
        signal,
      });
      if (!data) throw new Error('GET /reports/totals returned no body');
      return data.items;
    },
  });
}

/** Expenses by category in all currencies, for each currency the largest first. */
export function useExpensesByCategory({ dateFrom, dateTo }: DateRange) {
  return useQuery({
    queryKey: [...REPORTS_KEY, 'expenses-by-category', dateFrom, dateTo],
    placeholderData: keepPreviousData,
    queryFn: async ({ signal }) => {
      const { data } = await api.GET('/api/v1/reports/by-category', {
        params: { query: { dateFrom, dateTo, kind: 'expense' } },
        signal,
      });
      if (!data) throw new Error('GET /reports/by-category returned no body');
      return data.items;
    },
  });
}

/**
 * The last 12 months, the oldest first. No placeholder: the items don't name their currency, so those
 * of another one would be shown with the wrong symbol.
 */
export function useMonthlyTotals(currency: string) {
  return useQuery({
    queryKey: [...REPORTS_KEY, 'monthly', currency],
    queryFn: async ({ signal }) => {
      const { data } = await api.GET('/api/v1/reports/monthly', {
        params: { query: { currency, months: 12 } },
        signal,
      });
      if (!data) throw new Error('GET /reports/monthly returned no body');
      return data.items;
    },
  });
}
