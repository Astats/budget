import { afterEach, describe, expect, it, vi } from 'vitest';

import { formatDate, toIsoDate } from './dates';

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
  });
});
