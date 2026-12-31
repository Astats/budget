import { describe, expect, it } from 'vitest';

import { foldSmallest, formatAxisValue, toChartValue } from './chart-values';

describe('toChartValue', () => {
  it.each([
    ['EUR', 1250n, 12.5],
    ['JPY', 1500n, 1500],
    ['KWD', 1500n, 1.5],
  ])('counts the decimals of %s', (currency, minor, value) => {
    expect(toChartValue(minor, currency)).toBe(value);
  });
});

it('formatAxisValue is short', () => {
  expect(formatAxisValue(1500, 'en-US')).toBe('1.5K');
});

describe('foldSmallest', () => {
  const rows = (count: number) =>
    Array.from({ length: count }, (_, i) => ({
      key: String(i),
      name: `Category ${String(i)}`,
      color: '#ea580c',
      total: BigInt(100 - i),
    }));

  it('leaves up to 9 rows alone', () => {
    expect(foldSmallest(rows(9), 'Others')).toEqual(rows(9));
  });

  it('adds up everything after the 8th row otherwise', () => {
    const folded = foldSmallest(rows(10), 'Others');

    expect(folded).toHaveLength(9);
    expect(folded.slice(0, 8)).toEqual(rows(8));
    expect(folded[8]).toMatchObject({ name: 'Others', total: 92n + 91n });
  });
});
