import { readFileSync } from 'node:fs';

import { BASE_URL } from '../config.ts';
import { expect, test } from '../fixtures/test.ts';
import { CategoriesPage } from '../pages/CategoriesPage.ts';
import { fixture, ImportPage } from '../pages/ImportPage.ts';
import { TransactionsPage } from '../pages/TransactionsPage.ts';

test('J10 a valid file: preview, import, rows in the list @smoke', async ({
  page,
  sessionPage,
  throwawayUser,
}) => {
  const imports = new ImportPage(page);
  const transactions = new TransactionsPage(page);
  await sessionPage.signIn(throwawayUser);
  await imports.open();

  await imports.openPreview('valid-basic');
  await imports.expectCounts(5, 0, 0, 0);
  await expect(imports.rows).toHaveCount(5);
  await expect(imports.rows.last()).toContainText('Taxi');
  await transactions.open();
  await expect(page.getByText('No transactions yet.')).toBeVisible();

  await imports.open();
  await imports.openPreview('valid-basic');
  await imports.commit('Import 5 transactions', '5 transactions imported.');

  await transactions.open();
  await transactions.expectRows('Taxi', 'Sushi in yen', 'Groceries', 'Rent', 'March salary');
  await expect(transactions.row('Taxi')).toContainText('-KWD 2.125');
  await expect(transactions.row('March salary')).toContainText('+€3,500.00');
});

/** The file chooser belongs to the browser, so the test only answers it. */
test('J10 with the keyboard only @a11y', async ({
  page,
  browserName,
  sessionPage,
  throwawayUser,
}) => {
  test.skip(browserName === 'webkit', 'Safari reaches buttons with Alt+Tab, depending on settings');
  const imports = new ImportPage(page);
  await sessionPage.signIn(throwawayUser);
  await imports.open();

  const tabTo = async (name: string) => {
    const target = page.getByRole('button', { name, exact: true });
    await expect(async () => {
      await page.keyboard.press('Tab');
      await expect(target).toBeFocused({ timeout: 100 });
    }).toPass();
  };
  await tabTo('Export all');
  await page.keyboard.press('Tab');
  await expect(page.getByLabel('CSV file')).toBeFocused();
  const chooser = page.waitForEvent('filechooser');
  await page.keyboard.press('Enter');
  await (await chooser).setFiles(fixture('valid-basic'));
  await tabTo('Preview');
  await page.keyboard.press('Enter');
  await expect(
    imports.preview.getByRole('heading', { name: 'Preview of valid-basic.csv' }),
  ).toBeFocused();
  await page.keyboard.press('Tab');
  await expect(page.getByRole('region', { name: 'The first 5 rows' })).toBeFocused();
  await tabTo('Import 5 transactions');
  await page.keyboard.press('Enter');
  await expect(page.getByText('5 transactions imported.')).toBeFocused();
});

test('J11 errors, duplicates and missing categories', async ({
  page,
  sessionPage,
  throwawayUser,
}) => {
  const imports = new ImportPage(page);
  const transactions = new TransactionsPage(page);
  await sessionPage.signIn(throwawayUser);
  await imports.open();
  await imports.openPreview('duplicates-by-tuple');
  await imports.commit('Import 2 transactions', '2 transactions imported.');

  // One row that is already there, one new, one of an unknown category and one with two errors.
  await imports.upload({
    name: 'mixed.csv',
    mimeType: 'text/csv',
    buffer: Buffer.from(
      [
        'date,kind,amount,currency,category,note',
        '2026-03-01,expense,10.00,EUR,Food,Lunch',
        '2026-03-05,expense,5.00,EUR,food,Snack',
        '2026-03-06,expense,30.00,EUR,Pets,Vet',
        '2026-02-30,expense,0,EUR,Food,Wrong',
      ].join('\n'),
    ),
  });
  await imports.expectCounts(2, 1, 1, 1);
  await expect(imports.rows).toContainText([
    'Skipped: duplicate',
    'Ready',
    'Skipped: unknown category',
  ]);
  const errors = page.getByRole('region', { name: 'Errors (2)' }).getByRole('listitem');
  await expect(errors).toHaveText([/^Row 5, date: /, /^Row 5, amount: .* greater than zero\.$/]);

  const download = page.waitForEvent('download');
  await page.getByRole('button', { name: 'Download errors' }).click();
  const file = await download;
  expect(file.suggestedFilename()).toMatch(/^budget-import-errors-\d{4}-\d{2}-\d{2}\.csv$/);
  expect(readFileSync(await file.path(), 'utf8')).toBe(
    '\uFEFFrow,column,error\r\n5,date,invalid\r\n5,amount,zero\r\n',
  );

  await expect(page.getByRole('button', { name: 'Import 1 transaction' })).toBeVisible();
  await page.getByLabel('Create missing categories').check();
  await imports.commit(
    'Import 2 transactions',
    '2 transactions imported. Skipped duplicates: 1. New categories: 1.',
  );
  await transactions.open();
  await transactions.expectRows('Vet', 'Snack', 'Dinner', 'Lunch');
  await expect(transactions.row('Vet')).toContainText('Pets');
  await expect(transactions.row('Snack')).toContainText('Food');
});

test('J16 an export of the Monefy app', async ({ page, sessionPage, throwawayUser }) => {
  const imports = new ImportPage(page);
  const transactions = new TransactionsPage(page);
  const categories = new CategoriesPage(page);
  await sessionPage.signIn(throwawayUser);
  await imports.open();

  await imports.openPreview('monefy-basic');
  await expect(imports.preview).toContainText(
    'export of the Monefy app. Accounts are not imported',
  );
  await expect(imports.rows).toHaveCount(10);
  await page.getByLabel('Create missing categories').check();
  await page.getByRole('button', { name: 'Import 10 transactions' }).click();
  await expect(page.getByText(/^10 transactions imported\./)).toBeVisible();

  await transactions.open();
  await expect(transactions.rows).toHaveCount(10);
  await expect(transactions.row('Bus ticket')).toContainText('Oct 2, 2016');
  await expect(transactions.row('Bus ticket')).toContainText('-€5.60');
  await expect(transactions.row('Bus ticket')).toContainText('Transport');
  await expect(transactions.row('Salary, October')).toContainText('+€950.50');
  await expect(transactions.row('Taxi')).toContainText('-$15.00');
  await expect(transactions.row('Party')).toContainText('-€1,234.50');
  await expect(transactions.row('Bonus')).toContainText('+€2,500.00');
  await categories.open();
  await expect(page.getByRole('button', { name: 'Edit Pārtika' })).toHaveCount(1);
  await expect(page.getByRole('button', { name: 'Edit Gifts' })).toHaveCount(2);

  // The same file again.
  await imports.open();
  await imports.openPreview('monefy-basic');
  await imports.expectCounts(0, 10, 0, 0);
  await expect(page.getByText('There is nothing to import with these options.')).toBeVisible();
});

test('SEC-W11 malicious files are refused or only text @security', async ({
  page,
  context,
  sessionPage,
  throwawayUser,
}) => {
  const imports = new ImportPage(page);
  const transactions = new TransactionsPage(page);
  await sessionPage.signIn(throwawayUser);
  await imports.open();

  const message = page.getByLabel('CSV file').locator('xpath=following-sibling::p[last()]');
  const upload = (name: string, buffer: Buffer) =>
    imports.upload({ name, mimeType: 'text/csv', buffer });
  await upload('photo.csv', Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0xff, 0x00]));
  await expect(message).toHaveText(/^This is not a text file/);
  await upload('page.csv', Buffer.from('<!DOCTYPE html>\n<script>window.xss=1</script>'));
  await expect(message).toHaveText(/^The first row must have the columns/);
  const large = {
    name: 'large.csv',
    mimeType: 'text/csv',
    buffer: Buffer.alloc(6 * 1024 * 1024, 'x'),
  };
  await page.getByLabel('CSV file').setInputFiles(large);
  await expect(message).toHaveText('The file is larger than 5 MB.');
  // Also for a client that doesn't check it, and through the proxy.
  const cookies = await context.cookies(BASE_URL);
  const answer = await context.request.post('/api/v1/imports', {
    headers: { 'X-XSRF-TOKEN': cookies.find(({ name }) => name === 'XSRF-TOKEN')?.value ?? '' },
    multipart: { file: large },
  });
  expect(answer.status()).toBe(413);

  await imports.openPreview('formula-injection');
  await expect(imports.rows.first()).toContainText('=HYPERLINK("http://example.invalid","x")');
  await upload('<img src=x onerror=window.xss=1>.csv', readFileSync(fixture('xss-payloads')));
  await expect(imports.preview).toContainText('Preview of <img src=x onerror=window.xss=1>.csv');
  await expect(imports.rows.first()).toContainText('<script>window.xss=1</script>');
  await page.getByLabel('Create missing categories').check();
  await imports.commit('Import 5 transactions', '5 transactions imported. New categories: 5.');
  await transactions.open();
  await expect(transactions.rows).toHaveCount(5);
  await expect(transactions.rows.last()).toContainText('<script>window.xss=1</script>');
  // The CSP would stop most of them too, but that would fail the test through the global guard.
  expect(await page.evaluate(() => 'xss' in window)).toBe(false);
});
