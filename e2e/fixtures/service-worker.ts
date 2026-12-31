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
