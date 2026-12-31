import { afterEach, describe, expect, it, vi } from 'vitest';

import { formatDate, formatMonth, isIsoDate, presetRange, rangeProblem, toIsoDate } from './dates';

afterEach(() => {
  vi.unstubAllEnvs();
});

describe.each(['Pacific/Kiritimati', 'UTC', 'Pacific/Pago_Pago'])('in the time zone %s', (zone) => {
  it('uses the calendar date of the device', () => {
    vi.stubEnv('TZ', zone);

    expect(toIsoDate(new Date(2026, 0, 5, 0, 0))).toBe('2026-01-05');
    expect(toIsoDate(new Date(2026, 11, 31, 23, 59))).toBe('2026-12-31');
  });

  it('never formats a date as another day', () => {
    vi.stubEnv('TZ', zone);

    expect(formatDate('2026-12-31', 'en-US')).toBe('Dec 31, 2026');
    expect(formatDate('2026-01-01', 'de-DE')).toBe('01.01.2026');
    expect(formatMonth('2026-01', 'en-US')).toBe('Jan 2026');
  });
});

describe('isIsoDate', () => {
  it.each(['2026-01-01', '2028-02-29', '0001-01-01', '9999-12-31'])('accepts %s', (date) => {
    expect(isIsoDate(date)).toBe(true);
  });

  it.each([
    '',
    '2026-02-29',
    '2026-02-30',
    '2026-13-01',
    '0000-01-01',
    '2026-1-1',
    '2026-01-01T00:00',
    'x',
  ])('refuses "%s"', (date) => {
    expect(isIsoDate(date)).toBe(false);
  });
});

describe('presetRange', () => {
  it.each([
    ['this-month', '2026-12-31', '2026-12-01', '2026-12-31'],
    ['this-month', '2028-02-10', '2028-02-01', '2028-02-29'],
    ['last-month', '2026-01-31', '2025-12-01', '2025-12-31'],
    ['last-month', '2026-03-31', '2026-02-01', '2026-02-28'],
    ['this-year', '2026-06-15', '2026-01-01', '2026-12-31'],
    ['last-12-months', '2026-12-31', '2026-01-01', '2026-12-31'],
    ['last-12-months', '2026-02-10', '2025-03-01', '2026-02-28'],
  ] as const)('%s on %s is %s to %s', (preset, today, dateFrom, dateTo) => {
    expect(presetRange(preset, today)).toEqual({ dateFrom, dateTo });
  });
});

describe('rangeProblem', () => {
  // The same examples as in the backend's DateRange.
  it.each([
    ['2026-01-05', '2026-01-05', undefined],
    ['2016-01-01', '2025-12-31', undefined],
    ['2016-01-01', '2026-01-01', 'tooLong'],
    ['2026-01-02', '2026-01-01', 'reversed'],
  ])('%s to %s: %s', (dateFrom, dateTo, problem) => {
    expect(rangeProblem({ dateFrom, dateTo })).toBe(problem);
  });
});
