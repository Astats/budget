import { readFileSync } from 'node:fs';

import type { Page } from '@playwright/test';

import { createTransactions } from '../fixtures/api.ts';
import { expect, test } from '../fixtures/test.ts';
import { TransactionsPage } from '../pages/TransactionsPage.ts';

const COLUMNS = ['date', 'kind', 'amount', 'currency', 'category', 'note', 'id'];

/** Presses the button and reads the file that the browser saves. */
async function download(page: Page, button: string): Promise<string> {
  const started = page.waitForEvent('download');
  await page.getByRole('button', { name: button }).click();
  const file = await started;
  expect(file.suggestedFilename()).toMatch(/^budget-transactions-\d{4}-\d{2}-\d{2}\.csv$/);
  await expect(page.getByText('Transactions exported.')).toBeVisible();
  return readFileSync(await file.path(), 'utf8');
}

/** Rows of cells without the header. A small reader of its own, so that it can't share a bug with the app. */
function parse(csv: string): string[][] {
  expect(csv.startsWith('\uFEFF')).toBe(true);
  expect(csv.endsWith('\r\n')).toBe(true);
  const rows: string[][] = [[]];
  for (const [, quoted, plain, end] of csv
    .slice(1)
    .matchAll(/(?:"((?:[^"]|"")*)"|([^",\r\n]*))(,|\r\n)/g)) {
    rows.at(-1)?.push(quoted?.replaceAll('""', '"') ?? plain ?? '');
    if (end !== ',') rows.push([]);
  }
  const [header, ...data] = rows.slice(0, -1);
  expect(header).toEqual(COLUMNS);
  return data;
}

test('J13 the export of a filtered view has the rows of that view @smoke', async ({
  page,
  context,
  sessionPage,
  throwawayUser,
}) => {
  const transactions = new TransactionsPage(page);
  await sessionPage.signIn(throwawayUser);
  await createTransactions(context, [
    { kind: 'income', category: 'Salary', amountMinor: 350_000, date: '2026-03-01', note: 'Pay' },
    {
      kind: 'expense',
      category: 'Food',
      amountMinor: 1250,
      date: '2026-03-02',
      note: 'Lunch, big',
    },
    { kind: 'expense', category: 'Food', amountMinor: 900, date: '2026-03-03', note: 'Late lunch' },
    { kind: 'expense', category: 'Housing', amountMinor: 80_000, date: '2026-03-04', note: 'Rent' },
  ]);
  await transactions.open();
  await page.getByLabel('Type').selectOption('Expense');
  await transactions.search.fill('lunch');
  await transactions.expectRows('Late lunch', 'Lunch, big');

  const view = parse(await download(page, 'Export current view'));

  expect(view.map((row) => row.slice(0, 6))).toEqual([
    ['2026-03-03', 'expense', '9.00', 'EUR', 'Food', 'Late lunch'],
    ['2026-03-02', 'expense', '12.50', 'EUR', 'Food', 'Lunch, big'],
  ]);

  await page.getByRole('link', { name: 'Import / Export' }).click();
  const all = parse(await download(page, 'Export all'));
  expect(all.map((row) => row[5])).toEqual(['Rent', 'Late lunch', 'Lunch, big', 'Pay']);
});

test('SEC-W10 exported cells are no formulas @security', async ({
  page,
  context,
  sessionPage,
  throwawayUser,
}) => {
  const notes = [
    '=HYPERLINK("http://example.invalid","x")',
    '+SUM(1,2)',
    '-2+3',
    '@cmd',
    ' =1+1',
    "'quoted",
  ];
  await sessionPage.signIn(throwawayUser);
  await createTransactions(
    context,
    [...notes, 'harmless = "text"'].map((note, day) => ({
      kind: 'expense',
      category: 'Food',
      amountMinor: 100,
      date: `2026-03-0${day + 1}`,
      note,
    })),
  );
  await page.getByRole('link', { name: 'Import / Export' }).click();

  const rows = parse(await download(page, 'Export all'));

  expect(rows.map((row) => row[5]).reverse()).toEqual([
    ...notes.map((note) => `'${note}`),
    'harmless = "text"',
  ]);
  for (const row of rows) expect(row[2]).toBe('1.00');
});
