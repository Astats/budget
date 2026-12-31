import { expect, test } from '../fixtures/test.ts';

test('settings are stored on the server @smoke', async ({ page, sessionPage, throwawayUser }) => {
  await sessionPage.signIn(throwawayUser);
  await page.getByRole('link', { name: 'Settings' }).click();
  await page.getByLabel('Base currency').selectOption('JPY');
  await page.getByLabel('Theme').selectOption('Dark');
  await page.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByText('Settings saved.')).toBeVisible();

  await page.reload();

  await expect(page.getByLabel('Base currency')).toHaveValue('JPY');
  await expect(page.locator('html')).toHaveClass(/dark/);
});

test('a change in another tab is not overwritten @smoke', async ({
  page,
  context,
  sessionPage,
  throwawayUser,
}) => {
  await sessionPage.signIn(throwawayUser);
  await page.getByRole('link', { name: 'Settings' }).click();
  const other = await context.newPage();
  await other.goto('/settings');
  await other.getByLabel('Base currency').selectOption('CHF');
  await other.getByRole('button', { name: 'Save' }).click();
  await expect(other.getByText('Settings saved.')).toBeVisible();

  await page.getByLabel('Base currency').selectOption('USD');
  await page.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByRole('alert')).toHaveText(/changed elsewhere/);
  await page.getByRole('button', { name: 'Reload' }).click();

  await expect(page.getByLabel('Base currency')).toHaveValue('CHF');
});

test('J14 delete the account, then start afresh @smoke', async ({
  page,
  sessionPage,
  throwawayUser,
}) => {
  await sessionPage.signIn(throwawayUser);
  const before = (await (await page.request.get('/api/v1/me')).json()) as { id: string };
  await page.getByRole('link', { name: 'Settings' }).click();
  await page.getByLabel('Base currency').selectOption('JPY');
  await page.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByText('Settings saved.')).toBeVisible();

  await page.getByLabel('Type DELETE to confirm').fill('DELETE');
  await page.getByRole('button', { name: 'Delete my account' }).click();
  await expect(page.getByRole('alert')).toHaveText(/account and all its data were deleted/);
  expect((await page.request.get('/api/v1/me')).status()).toBe(401);

  await sessionPage.signInLink.click();
  await expect(sessionPage.dashboardHeading).toBeVisible();
  const after = (await (await page.request.get('/api/v1/me')).json()) as { id: string };
  expect(after.id).not.toBe(before.id);
  await page.getByRole('link', { name: 'Settings' }).click();
  await expect(page.getByLabel('Base currency')).toHaveValue('EUR');
  const categories = (await (await page.request.get('/api/v1/categories')).json()) as {
    items: unknown[];
  };
  expect(categories.items.length).toBeGreaterThan(0);
});
