import { describe, expect, it } from 'vitest';

import { FakeImports, importRow } from '@/testing/msw/imports';

import { plan, statusOf } from './import-plan';

const { job } = new FakeImports({
  summary: {
    valid: 10,
    duplicates: 4,
    invalid: 1,
    errors: 1,
    validWithoutCategory: 3,
    duplicatesWithoutCategory: 2,
  },
  newCategories: [
    { kind: 'expense', name: 'Pets', onlyDuplicates: false },
    { kind: 'expense', name: 'Toys', onlyDuplicates: true },
  ],
});

describe('what an import would do', () => {
  it.each([
    [true, true, 10, ['Pets']],
    [true, false, 7, ['Pets']],
    [false, true, 14, ['Pets', 'Toys']],
    [false, false, 9, ['Pets', 'Toys']],
  ])(
    'skip duplicates %s, create categories %s',
    (skipDuplicates, createMissingCategories, rows, categories) => {
      expect(plan(job, { skipDuplicates, createMissingCategories })).toEqual({ rows, categories });
    },
  );

  it('tells for each row whether it is skipped', () => {
    const row = importRow(2, { duplicate: true, newCategory: true });
    const status = (skipDuplicates: boolean, createMissingCategories: boolean) =>
      statusOf(row, { skipDuplicates, createMissingCategories });
    expect(status(true, true)).toBe('duplicate');
    expect(status(false, false)).toBe('category');
    expect(status(false, true)).toBe('ready');
  });
});
