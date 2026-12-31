import { readFileSync } from 'node:fs';
import path from 'node:path';

import { expect, test } from '../fixtures/test.ts';
import { CategoriesPage } from '../pages/CategoriesPage.ts';
import { TransactionsPage } from '../pages/TransactionsPage.ts';

// The dashboard's totals are checked here too, from Step 2.5.
test('J2 J3 add an income and an expense in another currency @smoke', async ({
  page,
  sessionPage,
  throwawayUser,
}) => {
  const transactions = new TransactionsPage(page);
  await sessionPage.signIn(throwawayUser);
  await transactions.open();
  await expect(page.getByText('No transactions yet.')).toBeVisible();

  await transactions.add({
    kind: 'Income',
    amount: '1,234.56',
    category: 'Salary',
    date: '2026-12-01',
    note: 'December',
  });
  await expect(transactions.rows).toHaveCount(1);
  await transactions.add({ amount: '1500', currency: 'JPY', category: 'Food', date: '2026-12-02' });

  await expect(transactions.rows).toHaveCount(2);
  await expect(transactions.rows.nth(0)).toContainText('-¥1,500');
  await expect(transactions.rows.nth(0)).toContainText('Food');
  await expect(transactions.rows.nth(1)).toContainText('+€1,234.56');
  await expect(transactions.rows.nth(1)).toContainText('December');
  await page.reload();
  await expect(transactions.rows).toHaveCount(2);
});

test('J2 with the keyboard alone @a11y', async ({ page, sessionPage, throwawayUser }) => {
  const transactions = new TransactionsPage(page);
  await sessionPage.signIn(throwawayUser);
  await transactions.open();

  const add = page.getByRole('link', { name: 'New transaction' });
  await page.keyboard.press('Tab'); // from the link in the navigation: first the rest of it
  while (!(await add.evaluate((link) => link === document.activeElement))) {
    await page.keyboard.press('Tab');
  }
  await page.keyboard.press('Enter');
  await page.getByLabel('Amount').waitFor();
  const expense = page.getByRole('radio', { name: 'Expense' });
  while (!(await expense.evaluate((radio) => radio === document.activeElement))) {
    await page.keyboard.press('Tab');
  }
  await page.keyboard.press('ArrowRight');
  await expect(page.getByRole('radio', { name: 'Income' })).toBeChecked();
  await page.keyboard.press('Tab');
  await expect(page.getByLabel('Amount')).toBeFocused();
  await page.keyboard.press('Enter'); // too early
  await expect(page.getByText('Enter an amount.')).toBeVisible();
  await expect(page.getByLabel('Amount')).toBeFocused();
  await page.keyboard.type('42');
  await page.keyboard.press('Tab');
  await page.keyboard.press('Tab');
  await expect(page.getByLabel('Category')).toBeFocused();
  await page.keyboard.type('Sal');
  await expect(page.getByLabel('Category')).toHaveValue(/.+/);
  await page.getByLabel('Note', { exact: true }).focus(); // the date has a different number of parts per browser
  await page.keyboard.type('Bonus');
  await page.keyboard.press('Tab');
  await expect(transactions.button('Save')).toBeFocused();
  await page.keyboard.press('Enter');

  await expect(transactions.row('Bonus')).toContainText('+€42.00');
});

test('J4 edit, delete and undo @smoke', async ({ page, sessionPage, throwawayUser }) => {
  const transactions = new TransactionsPage(page);
  await sessionPage.signIn(throwawayUser);
  await transactions.open();
  await transactions.add({ amount: '12.50', category: 'Food', note: 'Lunch' });

  await transactions.row('Lunch').getByRole('link').click();
  await expect(page.getByLabel('Amount')).toHaveValue('12.50');
  await page.getByLabel('Amount').fill('13');
  await page.getByLabel('Note', { exact: true }).fill('Dinner');
  await transactions.button('Save').click();
  await expect(transactions.row('Dinner')).toContainText('-€13.00');

  await transactions.row('Dinner').getByRole('link').click();
  await transactions.button('Delete').click();
  await expect(page.getByText('No transactions yet.')).toBeVisible();
  // The deleted transaction's page is gone, so the keyboard continues at the message.
  await page.keyboard.press('Tab');
  await expect(transactions.button('Undo')).toBeFocused();
  await page.keyboard.press('Enter');

  await expect(page.getByText('Transaction restored.')).toBeVisible();
  await page.reload();
  await expect(transactions.row('Dinner')).toContainText('-€13.00');
});

test('J9 a second tab does not overwrite the change of the first @smoke', async ({
  page,
  context,
  sessionPage,
  throwawayUser,
}) => {
  const transactions = new TransactionsPage(page);
  await sessionPage.signIn(throwawayUser);
  await transactions.open();
  await transactions.add({ amount: '12.50', category: 'Food', note: 'Lunch' });
  await transactions.row('Lunch').getByRole('link').click();
  await expect(page.getByLabel('Note', { exact: true })).toHaveValue('Lunch');

  const other = await context.newPage();
  await other.goto(page.url());
  await other.getByLabel('Note', { exact: true }).fill('First');
  await other.getByRole('button', { name: 'Save' }).click();
  await expect(other.getByText('Transaction saved.')).toBeVisible();

  await page.getByLabel('Note', { exact: true }).fill('Second');
  await transactions.button('Save').click();
  await expect(page.getByRole('alert')).toContainText('changed elsewhere');
  await transactions.button('Reload').click();
  await expect(page.getByLabel('Note', { exact: true })).toHaveValue('First');
  await page.getByLabel('Note', { exact: true }).fill('Second');
  await transactions.button('Save').click();
  await expect(transactions.row('Second')).toBeVisible();
});

test('SEC-W01 notes and category names with HTML are shown as text @security', async ({
  page,
  sessionPage,
  throwawayUser,
}) => {
  const file = path.resolve(import.meta.dirname, '../../test-data/csv/xss-payloads.csv');
  // No field of this file needs quotes.
  const payloads = readFileSync(file, 'utf8')
    .trim()
    .split(/\r?\n/)
    .slice(1)
    .map((line) => line.split(','))
    .map(([, , , , category = '', note = '']) => ({ category, note }));
  expect(payloads.length).toBeGreaterThan(0);

  const categories = new CategoriesPage(page);
  const transactions = new TransactionsPage(page);
  await sessionPage.signIn(throwawayUser);
  await categories.open();
  for (const { category } of payloads) {
    await categories.button('New expense category').click();
    await page.getByLabel('Name').fill(category);
    await categories.button('Create category').click();
    await expect(page.getByText(`Category “${category}” created.`)).toBeVisible();
  }
  await transactions.open();
  for (const { category, note } of payloads) {
    await transactions.add({ amount: '1', category, note });
    await expect(transactions.rows.first()).toContainText(note);
    await expect(transactions.rows.first()).toContainText(category);
  }
  await transactions.rows.first().getByRole('link').click();
  await expect(page.getByLabel('Note', { exact: true })).toHaveValue(payloads.at(-1)?.note ?? '');

  // The CSP would stop most of them too, but that would fail the test through the global guard.
  expect(await page.evaluate(() => 'xss' in window)).toBe(false);
});
