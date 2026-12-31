import { expectAccessible } from '../fixtures/axe.ts';
import { createTransactions } from '../fixtures/api.ts';
import { useServiceWorker } from '../fixtures/service-worker.ts';
import { expect, test } from '../fixtures/test.ts';
import { DashboardPage } from '../pages/DashboardPage.ts';

test('J15 offline there is only the offline screen, online the app works @smoke', async ({
  page,
  context,
  sessionPage,
  throwawayUser,
}) => {
  const offline = page.getByRole('dialog', { name: 'You are offline' });
  const dashboard = new DashboardPage(page);
  await sessionPage.signIn(throwawayUser);
  await useServiceWorker(page);
  await expect(dashboard.total('Income · EUR')).toHaveText('€0.00');

  // While the app is open.
  await context.setOffline(true);
  await expect(offline).toBeVisible();
  await expect(page.getByText(throwawayUser.displayName)).toBeHidden();
  await expect(page.getByText('€0.00').first()).toBeHidden();

  // Starting it: the page comes from the service worker, and has no data at all.
  await page.reload();
  await expect(offline).toBeVisible();
  await expect(page.getByText(throwawayUser.displayName)).toHaveCount(0);
  await expect(page.getByText('€0.00')).toHaveCount(0);
  await page.goto('/transactions');
  await expect(offline).toBeVisible();
  await page.goto('/');

  // Changed on another device in the meantime: what appears has to be new.
  await createTransactions(context, [
    {
      kind: 'income',
      category: 'Salary',
      amountMinor: 350_000,
      date: `${new Date().toISOString().slice(0, 7)}-01`,
      note: '',
    },
  ]);
  await context.setOffline(false);
  await expect(offline).toBeHidden();
  await expect(dashboard.total('Income · EUR')).toHaveText('€3,500.00');
});

test('a lost connection keeps the form, its focus and an open dialog', async ({
  page,
  context,
  aliceState,
}) => {
  const offline = page.getByRole('dialog', { name: 'You are offline' });
  await context.addCookies(aliceState.cookies);
  await page.goto('/transactions/new');
  await page.getByLabel('Note', { exact: true }).fill('Lunch');

  await context.setOffline(true);
  await expect(offline).toBeVisible();
  await page.keyboard.press('Escape');
  await page.keyboard.press('Escape');
  await expect(offline).toBeVisible();
  await context.setOffline(false);

  await expect(offline).toBeHidden();
  await expect(page.getByLabel('Note', { exact: true })).toHaveValue('Lunch');
  await expect(page.getByLabel('Note', { exact: true })).toBeFocused();

  await page.goto('/categories');
  await page.getByRole('button', { name: 'Edit Food' }).click();
  await expect(page.getByRole('button', { name: 'Save' })).toBeEnabled();
  await context.setOffline(true);
  await expect(offline).toBeVisible();
  await expect(page.getByRole('button', { name: 'Save' })).toBeHidden();
  await context.setOffline(false);
  await expect(page.getByRole('button', { name: 'Save' })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(page.getByRole('button', { name: 'Save' })).toBeHidden();
});

for (const colorScheme of ['light', 'dark'] as const) {
  test(`the offline screen has no axe violations, ${colorScheme} @a11y`, async ({
    page,
    context,
  }) => {
    await page.emulateMedia({ colorScheme });
    await page.goto('/signed-out');
    await useServiceWorker(page); // installing it must not be what fails
    await context.setOffline(true);
    await expect(page.getByRole('dialog', { name: 'You are offline' })).toBeVisible();
    await expectAccessible(page, 'offline screen');
  });
}

test('a new version waits until the user reloads @smoke', async ({ page, context }) => {
  const message = page.getByRole('alert').filter({ hasText: 'A new version of Budget' });
  await page.goto('/signed-out');
  await useServiceWorker(page);
  const other = await context.newPage();
  await other.goto('/signed-out');
  const otherMessage = other.getByRole('alert').filter({ hasText: 'A new version of Budget' });
  let otherLoads = 0;
  other.on('load', () => otherLoads++);

  // Another address counts as another version of the worker. Playwright can't change the file itself.
  await page.evaluate(() => navigator.serviceWorker.register('/sw.js?next').then(() => undefined));

  await expect(message).toBeVisible();
  await expect(otherMessage).toBeVisible();
  await expectAccessible(page, 'message about a new version');

  await Promise.all([
    page.waitForEvent('load'),
    message.getByRole('button', { name: 'Reload' }).click(),
  ]);
  const worker = () =>
    page.evaluate(() => navigator.serviceWorker.controller?.scriptURL.replace(/.*\//, ''));
  await expect.poll(worker).toBe('sw.js?next');

  // The other tab may have a half-filled form, so it isn't reloaded.
  await expect(otherMessage).toBeVisible();
  expect(otherLoads).toBe(0);
});

test('a new version also starts from a page without a service worker', async ({
  page,
  browserName,
}) => {
  test.skip(browserName !== 'chromium', 'reloads through the Chrome DevTools Protocol');
  // The old version, installed from a page that isn't the app. The app then brings the new one.
  await page.goto('/api/v1/info');
  await page.evaluate(async () => {
    await navigator.serviceWorker.register('/sw.js?old');
    await navigator.serviceWorker.ready;
  });
  await page.goto('/signed-out');
  const message = page.getByRole('alert').filter({ hasText: 'A new version of Budget' });
  await expect(message).toBeVisible();
  // Keeps the old version in use: without another tab, the new one would start by itself now.
  await (await page.context().newPage()).goto('/signed-out');
  // What Ctrl+Shift+R does.
  const devTools = await page.context().newCDPSession(page);
  await Promise.all([
    page.waitForEvent('load'),
    devTools.send('Page.reload', { ignoreCache: true }),
  ]);
  expect(await page.evaluate(() => navigator.serviceWorker.controller)).toBeNull();
  await expect(message).toBeVisible();

  await Promise.all([
    page.waitForEvent('load'),
    message.getByRole('button', { name: 'Reload' }).click(),
  ]);

  await expect
    .poll(() => page.evaluate(() => navigator.serviceWorker.controller?.scriptURL))
    .toMatch(/sw\.js$/);
});

test('the app can be installed', async ({ page, browserName }) => {
  test.skip(browserName !== 'chromium', 'asks through the Chrome DevTools Protocol');
  await page.goto('/signed-out');
  await useServiceWorker(page);

  const devTools = await page.context().newCDPSession(page);
  const { errors, data } = await devTools.send('Page.getAppManifest');
  const { installabilityErrors } = await devTools.send('Page.getInstallabilityErrors');

  expect(errors).toEqual([]);
  expect(JSON.parse(data ?? '{}')).toMatchObject({ name: 'Budget', display: 'standalone' });
  // Playwright's contexts are like private windows, where nothing can be installed.
  expect(installabilityErrors.filter(({ errorId }) => errorId !== 'in-incognito')).toEqual([]);
});

test('the service worker leaves the paths of the backend alone @security', async ({
  page,
  sessionPage,
  throwawayUser,
}) => {
  await page.goto('/');
  await useServiceWorker(page);

  const api = await page.goto('/api/v1/info');
  expect(api?.fromServiceWorker()).toBe(false);
  expect(api?.headers()['content-type']).toContain('application/json');
  await page.goto('/login/oauth2/code/keycloak?code=forged&state=forged');
  await expect(page).toHaveURL('/?sign-in=failed');

  await sessionPage.signIn(throwawayUser);
  await sessionPage.signOut();
});
