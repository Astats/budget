import { describe, expect, it } from 'vitest';

import {
  DEFAULT_PARAMS,
  parseListParams,
  toQuery,
  toSearchParams,
  type ListParams,
} from './list-params';

const ID = '0197f000-0000-7000-8000-000000000001';
const OTHER = '0197f000-0000-7000-8000-000000000002';
const parse = (search: string) => parseListParams(new URLSearchParams(search));

describe('address of the list', () => {
  it('is empty for the defaults', () => {
    expect(toSearchParams(DEFAULT_PARAMS).toString()).toBe('');
    expect(parse('')).toEqual(DEFAULT_PARAMS);
  });

  it.each<[string, Partial<ListParams>]>([
    [
      'everything',
      {
        kind: 'income',
        categoryIds: [ID, OTHER],
        period: 'custom',
        dateFrom: '2026-01-01',
        dateTo: '2026-01-31',
        sort: 'category,asc',
        page: 3,
        size: 100,
      },
    ],
    ['a preset', { period: 'last-month' }],
    ['an open range', { period: 'custom', dateTo: '2026-01-31' }],
  ])('keeps %s', (_name, patch) => {
    const params = { ...DEFAULT_PARAMS, ...patch };

    expect(parse(toSearchParams(params).toString())).toEqual(params);
  });

  it.each([
    'kind=both',
    "categories=food,' OR 1=1 --",
    'period=forever',
    'from=2026-01-01&to=2026-01-31',
    'sort=note,asc',
    'sort=date',
    'page=0',
    'page=-1',
    'page=1.5',
    'page=99999999',
    'size=500',
    'q=secret&text=secret',
  ])('ignores %s', (search) => {
    expect(parse(search)).toEqual(DEFAULT_PARAMS);
  });

  it.each(['from=2026-02-30', 'from=2026-02-02&to=2026-02-01', 'from=2000-01-01&to=2026-01-01'])(
    'ignores the impossible dates %s',
    (dates) => {
      expect(parse(`period=custom&${dates}`)).toEqual({ ...DEFAULT_PARAMS, period: 'custom' });
    },
  );

  it('takes at most 100 categories, as the server does', () => {
    expect(parse(`categories=${`${ID},`.repeat(101)}`).categoryIds).toHaveLength(100);
  });
});

describe('request of the list', () => {
  const query = (patch: Partial<ListParams>, text = '') =>
    toQuery({ ...DEFAULT_PARAMS, ...patch }, text, '2026-12-31');

  it('asks for the latest by default', () => {
    expect(query({})).toEqual({ filter: {}, sort: 'date,desc', page: 0, size: 50 });
  });

  it('counts pages from 0', () => {
    expect(query({ page: 3 }).page).toBe(2);
  });

  it('turns a preset into dates, and takes custom ones as they are', () => {
    expect(query({ period: 'last-month' }).filter).toEqual({
      dateFrom: '2026-11-01',
      dateTo: '2026-11-30',
    });
    expect(query({ period: 'custom', dateFrom: '2026-01-05' }).filter).toEqual({
      dateFrom: '2026-01-05',
    });
  });

  it('has the other filters and the text', () => {
    expect(query({ kind: 'income', categoryIds: [ID] }, 'rent').filter).toEqual({
      kind: 'income',
      categoryIds: [ID],
      text: 'rent',
    });
  });
});
