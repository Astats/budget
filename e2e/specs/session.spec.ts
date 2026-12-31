import { request } from '@playwright/test';

import { BASE_URL } from '../config.ts';
import { expect, test } from '../fixtures/test.ts';
import { alice } from '../fixtures/users.ts';
import { DashboardPage } from '../pages/DashboardPage.ts';

test('J1 sign in, see the dashboard, sign out @smoke', async ({ page, sessionPage }) => {
  const user = alice();
  await sessionPage.signIn(user);
  await expect(page.getByText(user.displayName)).toBeVisible();

  await sessionPage.signOut();
  await expect(page.getByRole('heading', { name: 'You are signed out' })).toBeVisible();
  await expect(sessionPage.signInLink).toBeVisible();

  // Whatever the browser kept for the back button, it must not show the user's data again.
  await page.goBack();
  await page.goto('/');
  await expect(sessionPage.signInLink).toBeVisible();
  await expect(page.getByText(user.displayName)).toHaveCount(0);
});

test('J1 the back button shows no data after signing out @smoke @security', async ({
  page,
  sessionPage,
}) => {
  const user = alice();
  await sessionPage.signIn(user);
  // Leave the app directly for the signed-out page, so that one step back is the app itself.
  await page.route(/\/protocol\/openid-connect\/logout/, (route) =>
    route.fulfill({ status: 302, headers: { Location: `${BASE_URL}/signed-out` } }),
  );
  await sessionPage.signOutButton.click();
  await expect(page.getByRole('heading', { name: 'You are signed out' })).toBeVisible();

  await page.goBack();

  await expect(page).not.toHaveURL(/signed-out/);
  await expect(sessionPage.signInLink).toBeVisible();
  await expect(page.getByText(user.displayName)).toHaveCount(0);
});

test('J7 an ended session leads to the sign-in screen and back @smoke', async ({
  page,
  context,
  sessionPage,
}) => {
  await sessionPage.signIn(alice());
  // Otherwise a report still on its way could be the first to learn that the session is over.
  await new DashboardPage(page).waitUntilLoaded();

  // End the session from outside the browser, which keeps its cookie: what a timeout looks like.
  const cookies = await context.cookies(BASE_URL);
  const outside = await request.newContext({
    baseURL: BASE_URL,
    ignoreHTTPSErrors: true,
    extraHTTPHeaders: {
      Cookie: cookies.map(({ name, value }) => `${name}=${value}`).join('; '),
      'X-XSRF-TOKEN': cookies.find(({ name }) => name === 'XSRF-TOKEN')?.value ?? '',
    },
  });
  expect((await outside.post('/api/v1/auth/logout')).status()).toBe(200);
  await outside.dispose();

  await page.getByRole('button', { name: 'Sign out' }).click(); // any action that calls the API

  await expect(page.getByRole('alert')).toHaveText(/Your session ended/);
  await expect(page.getByRole('navigation')).toHaveCount(0);

  // Keycloak's own session is still there, so it doesn't ask for the password again.
  await sessionPage.signInLink.click();
  await expect(sessionPage.dashboardHeading).toBeVisible();
  await page.getByRole('link', { name: 'Settings' }).click();
  await expect(page.getByLabel('Base currency')).toBeVisible();
});

test('a failed sign-in is explained @smoke', async ({ page }) => {
  await page.goto('/login/oauth2/code/keycloak?code=forged&state=forged');

  await expect(page).toHaveURL('/?sign-in=failed');
  await expect(page.getByRole('alert')).toHaveText(/Signing in did not work/);
});
