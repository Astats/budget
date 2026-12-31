import type { BrowserContext } from '@playwright/test';

import { BASE_URL, IDP_ORIGIN } from '../config.ts';

const APP_ORIGIN = new URL(BASE_URL).origin;
/** Everything the app may keep in the browser besides cookies (frontend/src/lib/ui-prefs.ts). */
const ALLOWED_LOCAL_STORAGE = ['budget.ui-prefs'];

function originOf(url: string): string {
  return URL.canParse(url) ? new URL(url).origin : url;
}

/**
 * Watches a browser context for things no page of the app may ever do (TEST_PLAN §3.2). Returns a
 * function that lists what it found.
 */
export async function watch(context: BrowserContext): Promise<() => Promise<string[]>> {
  const problems: string[] = [];

  // SEC-W02. Chromium also logs violations, but only the event exists in every browser.
  await context.exposeBinding('__reportCspViolation', ({ frame }, detail: string) => {
    if (originOf(frame.url()) === APP_ORIGIN) problems.push(`CSP violation: ${detail}`);
  });
  await context.addInitScript(() => {
    document.addEventListener('securitypolicyviolation', (event) => {
      const report = (
        window as unknown as { __reportCspViolation: (detail: string) => Promise<void> }
      ).__reportCspViolation;
      void report(`${event.violatedDirective} blocked ${event.blockedURI}`);
    });
  });

  // SEC-W05
  context.on('request', (request) => {
    const url = new URL(request.url());
    if (!['http:', 'https:', 'ws:', 'wss:'].includes(url.protocol)) return;
    if (![APP_ORIGIN, IDP_ORIGIN].includes(url.origin)) {
      problems.push(`Request to another origin: ${url.origin}`);
    }
  });

  context.on('weberror', (error) => {
    if (originOf(error.page()?.url() ?? '') === APP_ORIGIN) {
      problems.push(`Uncaught error: ${error.error().message}`);
    }
  });
  context.on('console', (message) => {
    if (message.type() !== 'error' || originOf(message.page()?.url() ?? '') !== APP_ORIGIN) return;
    // The browser itself logs every 4xx. These are answers the app handles: not signed in, not
    // found, conflict, changed elsewhere, against a rule.
    const expected =
      message.location().url.startsWith(`${APP_ORIGIN}/api/`) &&
      /status of (401|404|409|412|422)\b/.test(message.text());
    if (!expected) problems.push(`Console error: ${message.text()}`);
  });

  return async () => {
    for (const page of context.pages()) {
      if (originOf(page.url()) === APP_ORIGIN) problems.push(...(await storageProblems(page)));
    }
    problems.push(...(await cookieProblems(context)));
    return problems;
  };
}

/** The files of the build (frontend/tooling/check-dist.ts), which the service worker may store. */
const STATIC_FILE = /^\/(?:assets\/[\w.-]+|[\w-]+\.(?:html|svg|png|webmanifest))$/;

/** SEC-W03: user data and tokens never reach browser storage. */
async function storageProblems(page: ReturnType<BrowserContext['pages']>[number]) {
  const found = await page.evaluate(async () => ({
    local: Object.keys(localStorage),
    session: Object.keys(sessionStorage),
    databases: (await indexedDB.databases()).map(({ name }) => name ?? ''),
    cached: (
      await Promise.all((await caches.keys()).map(async (name) => (await caches.open(name)).keys()))
    )
      .flat()
      .map(({ url }) => url),
  }));
  return [
    ...found.local.filter((key) => !ALLOWED_LOCAL_STORAGE.includes(key)),
    ...found.session,
    ...found.databases,
    ...found.cached.filter((url) => {
      const { origin, pathname } = new URL(url);
      return origin !== APP_ORIGIN || !STATIC_FILE.test(pathname);
    }),
  ].map((name) => `Unexpected browser storage: ${name}`);
}

/** SEC-W07 */
async function cookieProblems(context: BrowserContext): Promise<string[]> {
  return (await context.cookies(APP_ORIGIN)).flatMap((cookie) => {
    const ok =
      cookie.secure &&
      cookie.sameSite === 'Lax' &&
      cookie.path === '/' &&
      ((cookie.name === '__Host-SESSION' && cookie.httpOnly) || cookie.name === 'XSRF-TOKEN');
    return ok ? [] : [`Unexpected cookie or cookie flags: ${cookie.name}`];
  });
}
