import { expect, test } from '../fixtures/test.ts';

// BUILD_PLAN §6.3, word for word. The guard fixture checks in every test that nothing violates it.
const CSP =
  "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; font-src 'self'; " +
  "connect-src 'self'; worker-src 'self'; manifest-src 'self'; object-src 'none'; base-uri 'none'; " +
  "form-action 'self'; frame-ancestors 'none'; upgrade-insecure-requests";

test('SEC-W02 the page has exactly the planned CSP @security', async ({ page }) => {
  const response = await page.goto('/');

  expect(response?.headers()['content-security-policy']).toBe(CSP);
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
