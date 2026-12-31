import type { Page } from '@playwright/test';

/**
 * Waits until the service worker answers for this page. The first page load of a browser is always
 * without it, and signing in loads the page again before it may be ready.
 */
export async function useServiceWorker(page: Page): Promise<void> {
  await page.evaluate(() => navigator.serviceWorker.ready.then(() => undefined));
  await page.reload();
  await page.waitForFunction(() => navigator.serviceWorker.controller !== null);
}

/**
 * Makes this browser look as if it had an older version of the app. Another address counts as another
 * version, because Playwright can't change the file itself. The app then brings the current one, from
 * every tab. Pretending a newer version instead would race with that.
 */
export async function installOldVersion(page: Page): Promise<void> {
  await page.goto('/api/v1/info'); // a page of the same origin that isn't the app
  await page.evaluate(async () => {
    await navigator.serviceWorker.register('/sw.js?old');
    await navigator.serviceWorker.ready;
  });
}
