import { BASE_URL, IDP_ORIGIN } from '../config.ts';
import { useServiceWorker } from '../fixtures/service-worker.ts';
import { expect, test } from '../fixtures/test.ts';

// BUILD_PLAN §6.3, word for word. The guard fixture checks in every test that nothing violates it.
const CSP =
  "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; font-src 'self'; " +
  "connect-src 'self'; worker-src 'self'; manifest-src 'self'; object-src 'none'; base-uri 'none'; " +
  "form-action 'self'; frame-ancestors 'none'; upgrade-insecure-requests";

const DOCUMENT_HEADERS = {
  'content-security-policy': CSP,
  'strict-transport-security': 'max-age=63072000; includeSubDomains',
  'x-content-type-options': 'nosniff',
  'referrer-policy': 'no-referrer',
  'permissions-policy': 'camera=(), microphone=(), geolocation=(), payment=(), usb=()',
  'cross-origin-opener-policy': 'same-origin',
  'cross-origin-resource-policy': 'same-origin',
};

test('SEC-W02 SEC-W06 the page has exactly the planned headers @security', async ({ page }) => {
  const fromServer = await page.goto('/');
  expect(fromServer?.fromServiceWorker()).toBe(false);
  expect(fromServer?.headers()).toMatchObject(DOCUMENT_HEADERS);

  // The service worker stores the page together with its headers, and answers from then on.
  await useServiceWorker(page);
  const stored = await page.goto('/transactions');
  expect(stored?.fromServiceWorker()).toBe(true);
  expect(stored?.headers()).toMatchObject(DOCUMENT_HEADERS);
});

test('SEC-W08 another site can not frame the app @security', async ({ page, browserName }) => {
  test.skip(browserName !== 'chromium', 'the other browsers name the reason differently');
  const app = `${BASE_URL}/signed-out`;
  // A real page of another site: Chrome blocks frames in a made-up one for reasons of its own.
  await page.goto(`${IDP_ORIGIN}/realms/budget/.well-known/openid-configuration`);

  const [blocked] = await Promise.all([
    page.waitForEvent('requestfailed', (request) => request.url() === app),
    page.evaluate((src) => {
      const frame = document.createElement('iframe');
      frame.src = src;
      document.body.append(frame);
    }, app),
  ]);

  // The answer arrived, and its headers made the browser refuse to show it.
  expect(blocked.failure()?.errorText).toBe('net::ERR_BLOCKED_BY_RESPONSE');
  await expect(page.frameLocator('iframe').getByRole('link', { name: 'Sign in' })).toHaveCount(0);
});

test('SEC-W12 after signing out, no way back shows data @security', async ({
  page,
  sessionPage,
  throwawayUser,
}) => {
  const name = page.getByText(throwawayUser.displayName);
  await sessionPage.signIn(throwawayUser);
  await useServiceWorker(page);
  await expect(name).toBeVisible();
  await page.getByRole('link', { name: 'Categories' }).click();
  await expect(page.getByRole('button', { name: 'Edit Food' })).toBeVisible();
  // Leave the app directly for the signed-out page, so that one step back is the app itself.
  await page.route(/\/protocol\/openid-connect\/logout/, (route) =>
    route.fulfill({ status: 302, headers: { Location: `${BASE_URL}/signed-out` } }),
  );
  await sessionPage.signOutButton.click();
  await expect(page.getByRole('heading', { name: 'You are signed out' })).toBeVisible();

  const expectNoData = async () => {
    await expect(page.getByRole('heading', { name: 'Sign in to Budget' })).toBeVisible();
    await expect(name).toHaveCount(0);
    await expect(page.getByText('Food')).toHaveCount(0);
  };
  await page.goBack();
  await expect(page).toHaveURL('/categories');
  await expectNoData();
  await page.reload();
  await expectNoData();
  await page.goForward();
  await expect(page.getByRole('heading', { name: 'You are signed out' })).toBeVisible();
  await expect(name).toHaveCount(0);
  await page.goto('/categories');
  await expectNoData();
});

test('SEC-W07 a signed-in browser holds exactly the two known cookies @security', async ({
  browser,
  aliceState,
}) => {
  const context = await browser.newContext({ storageState: aliceState });
  const page = await context.newPage();
  await page.goto('/');
  await expect(page.getByRole('heading', { name: 'Dashboard' })).toBeVisible();

  const cookies = (await context.cookies(page.url())).map(
    ({ name, httpOnly, secure, sameSite }) => ({ name, httpOnly, secure, sameSite }),
  );
  await context.close();

  expect(cookies.sort((a, b) => a.name.localeCompare(b.name))).toEqual([
    { name: '__Host-SESSION', httpOnly: true, secure: true, sameSite: 'Lax' },
    { name: 'XSRF-TOKEN', httpOnly: false, secure: true, sameSite: 'Lax' },
  ]);
});
