import type { Kind } from '@/api/categories';
import type { TransactionQuery, TransactionSort } from '@/api/transactions';
import { DATE_PRESETS, isIsoDate, presetRange, rangeProblem, type DatePreset } from '@/lib/dates';

export const PAGE_SIZES = [25, 50, 100] as const;
export const SORTS = [
  'date,desc',
  'date,asc',
  'amount,desc',
  'amount,asc',
  'category,asc',
  'category,desc',
  'kind,asc',
  'kind,desc',
] as const satisfies readonly TransactionSort[];
export const PERIODS = [...DATE_PRESETS, 'custom'] as const;
export type Period = DatePreset | 'custom';

const DEFAULT_SORT = 'date,desc';
const DEFAULT_SIZE = 50;
/** The most the server takes. */
const MAX_CATEGORIES = 100;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/**
 * What the address of the list says. The search text is not part of it, and must never be: addresses
 * end up in the history and in logs (SEC-W04).
 */
export interface ListParams {
  kind: Kind | undefined;
  categoryIds: readonly string[];
  period: Period | undefined;
  /** Only with the period `custom`; one of them can be missing. */
  dateFrom: string | undefined;
  dateTo: string | undefined;
  sort: TransactionSort;
  /** Counted from 1, as people do. */
  page: number;
  size: number;
}

export const DEFAULT_PARAMS: ListParams = {
  kind: undefined,
  categoryIds: [],
  period: undefined,
  dateFrom: undefined,
  dateTo: undefined,
  sort: DEFAULT_SORT,
  page: 1,
  size: DEFAULT_SIZE,
};

function oneOf<T extends string | number>(allowed: readonly T[], value: unknown): T | undefined {
  return allowed.find((candidate) => candidate === value);
}

function wholeNumber(text: string | null): number | undefined {
  return text && /^[1-9]\d{0,6}$/.test(text) ? Number.parseInt(text, 10) : undefined;
}

/** Anyone can write an address, so whatever makes no sense is left out. */
export function parseListParams(search: URLSearchParams): ListParams {
  const period = oneOf(PERIODS, search.get('period'));
  const date = (name: string) => {
    const value = search.get(name);
    return period === 'custom' && value && isIsoDate(value) ? value : undefined;
  };
  const dateFrom = date('from');
  const dateTo = date('to');
  const impossible = dateFrom && dateTo && rangeProblem({ dateFrom, dateTo });
  return {
    kind: oneOf(['expense', 'income'], search.get('kind')),
    categoryIds: (search.get('categories') ?? '')
      .split(',')
      .filter((id) => UUID.test(id))
      .slice(0, MAX_CATEGORIES),
    period,
    dateFrom: impossible ? undefined : dateFrom,
    dateTo: impossible ? undefined : dateTo,
    sort: oneOf(SORTS, search.get('sort')) ?? DEFAULT_SORT,
    page: wholeNumber(search.get('page')) ?? 1,
    size: oneOf(PAGE_SIZES, wholeNumber(search.get('size'))) ?? DEFAULT_SIZE,
  };
}

/** The reverse; leaves out what is the default anyway. */
export function toSearchParams(params: ListParams): URLSearchParams {
  const search = new URLSearchParams();
  if (params.kind) search.set('kind', params.kind);
  if (params.categoryIds.length > 0) search.set('categories', params.categoryIds.join(','));
  if (params.period) search.set('period', params.period);
  if (params.period === 'custom') {
    if (params.dateFrom) search.set('from', params.dateFrom);
    if (params.dateTo) search.set('to', params.dateTo);
  }
  if (params.sort !== DEFAULT_SORT) search.set('sort', params.sort);
  if (params.page !== 1) search.set('page', String(params.page));
  if (params.size !== DEFAULT_SIZE) search.set('size', String(params.size));
  return search;
}

export function hasFilters({ kind, categoryIds, period }: ListParams): boolean {
  return Boolean(kind) || categoryIds.length > 0 || Boolean(period);
}

/** The request for what the address says, plus the text that isn't in it. */
export function toQuery(params: ListParams, text: string, today: string): TransactionQuery {
  const { kind, categoryIds, period, sort, page, size } = params;
  const { dateFrom, dateTo } = period && period !== 'custom' ? presetRange(period, today) : params;
  return {
    filter: {
      ...(kind ? { kind } : {}),
      ...(categoryIds.length > 0 ? { categoryIds: [...categoryIds] } : {}),
      ...(dateFrom ? { dateFrom } : {}),
      ...(dateTo ? { dateTo } : {}),
      ...(text ? { text } : {}),
    },
    sort,
    page: page - 1,
    size,
  };
}
