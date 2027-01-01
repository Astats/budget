import type { ImportJob, ImportOptions, ImportRow } from '@/api/imports';

/** Names of missing categories to list; a file can have 200. */
export const SHOWN_NAMES = 20;

/** What an import with these options would do. The server decides when it does it. */
export function plan({ summary, newCategories }: ImportJob, options: ImportOptions) {
  const { skipDuplicates, createMissingCategories } = options;
  const rows = summary.valid + (skipDuplicates ? 0 : summary.duplicates);
  const withoutCategory =
    summary.validWithoutCategory + (skipDuplicates ? 0 : summary.duplicatesWithoutCategory);
  return {
    rows: createMissingCategories ? rows : rows - withoutCategory,
    /** Those that the rows need. The same name can be there for incomes and for expenses. */
    categories: newCategories
      .filter(({ onlyDuplicates }) => !skipDuplicates || !onlyDuplicates)
      .map(({ name }) => name),
  };
}

export function statusOf(row: ImportRow, options: ImportOptions) {
  if (row.duplicate && options.skipDuplicates) return 'duplicate';
  if (row.newCategory && !options.createMissingCategories) return 'category';
  return 'ready';
}
