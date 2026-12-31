import type { Page } from '@playwright/test';

import { BASE_URL } from '../config.ts';
import { expect, test } from '../fixtures/test.ts';
import { CategoriesPage } from '../pages/CategoriesPage.ts';

/** Through the API, because the app has no transaction form yet (Step 2.3). */
async function addExpense(page: Page, categoryName: string) {
  const { items } = (await (await page.request.get('/api/v1/categories')).json()) as {
    items: { id: string; name: string; kind: string }[];
  };
  const category = items.find(({ name, kind }) => name === categoryName && kind === 'expense');
  const cookies = await page.context().cookies(BASE_URL);
  const response = await page.request.post('/api/v1/transactions', {
    headers: { 'X-XSRF-TOKEN': cookies.find(({ name }) => name === 'XSRF-TOKEN')?.value ?? '' },
    data: {
      kind: 'expense',
      amountMinor: 1250,
      currency: 'EUR',
      categoryId: category?.id,
      date: '2026-12-31',
    },
  });
  expect(response.status()).toBe(201);
}

test('J6 create, edit, blocked delete, reassign, delete, restore @smoke', async ({
  page,
  sessionPage,
  throwawayUser,
}) => {
  const categories = new CategoriesPage(page);
  await sessionPage.signIn(throwawayUser);
  await categories.open();

  await categories.button('New expense category').click();
  await page.getByLabel('Name').fill('Pets');
  await page.getByLabel('Color').fill('#123abc');
  await page.getByRole('radio', { name: 'Pets' }).check();
  await categories.button('Create category').click();
  await expect(page.getByText('Category “Pets” created.')).toBeVisible();
  await expect(categories.expenses.last()).toHaveText('Pets');

  await categories.button('Edit Pets').click();
  await page.getByLabel('Name').fill('Animals');
  await categories.button('Save').click();
  await expect(page.getByText('Category “Animals” saved.')).toBeVisible();

  await addExpense(page, 'Animals');
  await categories.button('Delete Animals').click();
  await categories.button('Delete').click();
  await expect(categories.dialog).toContainText('still has transactions');
  await page.getByLabel('Move transactions to').selectOption('Food');
  await categories.button('Move transactions and delete').click();
  await expect(
    page.getByText('Category “Animals” deleted. 1 transaction moved to “Food”.'),
  ).toBeVisible();
  await expect(categories.button('Edit Animals')).toHaveCount(0);

  await page.getByText('Deleted categories').click();
  await categories.button('Restore Animals').click();
  await expect(page.getByText('Category “Animals” restored.')).toBeVisible();

  await page.reload();
  await expect(categories.button('Edit Animals')).toBeVisible();
});

test('categories are reordered with the keyboard, and the order is stored @smoke @a11y', async ({
  page,
  sessionPage,
  throwawayUser,
}) => {
  const categories = new CategoriesPage(page);
  await sessionPage.signIn(throwawayUser);
  await categories.open();
  await expect(categories.expenses.nth(2)).toHaveText('Transport');

  const up = categories.button('Move Transport up');
  await up.focus();
  await page.keyboard.press('Enter');
  await expect(categories.expenses.nth(1)).toHaveText('Transport');
  await expect(up).toBeFocused();
  const stored = page.waitForResponse(
    (response) =>
      response.url().endsWith('/categories/order') &&
      response.request().postData()?.includes('expense') === true,
  );
  await page.keyboard.press('Enter');
  await expect(categories.expenses.first()).toHaveText('Transport');
  await expect(up).toBeFocused();
  // Down moves the other way in the DOM, where the focused button itself is taken out and put back.
  await categories.button('Move Transport down').focus();
  await page.keyboard.press('Enter');
  await expect(categories.expenses.nth(1)).toHaveText('Transport');
  await expect(categories.button('Move Transport down')).toBeFocused();
  await stored;
  await page.waitForLoadState('networkidle');

  await page.reload();
  await expect(categories.expenses.nth(1)).toHaveText('Transport');
});

test('the category dialogs keep and return the keyboard focus @a11y', async ({
  page,
  sessionPage,
  throwawayUser,
}) => {
  const categories = new CategoriesPage(page);
  await sessionPage.signIn(throwawayUser);
  await categories.open();

  await categories.button('Edit Food').press('Enter');
  await expect(page.getByLabel('Name')).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(categories.dialog).toHaveCount(0);
  await expect(categories.button('Edit Food')).toBeFocused();

  // The button that opened this dialog goes away with its category.
  await categories.button('Delete Food').press('Enter');
  await expect(categories.button('Delete')).toBeEnabled(); // press() doesn't wait for that
  await categories.button('Delete').press('Enter');
  await expect(page.getByText('Category “Food” deleted.')).toBeFocused();
});
