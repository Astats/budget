import { test as base, expect, type BrowserContext } from '@playwright/test';

import { SessionPage } from '../pages/SessionPage.ts';
import { watch } from './guard.ts';
import { alice, createThrowawayUser, type TestUser } from './users.ts';

type StorageState = Awaited<ReturnType<BrowserContext['storageState']>>;

interface TestFixtures {
  guard: undefined;
  sessionPage: SessionPage;
  /** A user of this test alone, not signed in yet. */
  throwawayUser: TestUser;
}

interface WorkerFixtures {
  /** Cookies of a session of alice. Don't sign out with it: other tests use the same session. */
  aliceState: StorageState;
}

export const test = base.extend<TestFixtures, WorkerFixtures>({
  guard: [
    async ({ context }, use) => {
      const problems = await watch(context);
      await use(undefined);
      expect(await problems(), 'global guard (e2e/fixtures/guard.ts)').toEqual([]);
    },
    { auto: true },
  ],
  sessionPage: async ({ page }, use) => {
    await use(new SessionPage(page));
  },
  throwawayUser: async ({}, use) => {
    const { user, remove } = await createThrowawayUser();
    await use(user);
    await remove();
  },
  aliceState: [
    async ({ browser }, use, workerInfo) => {
      const { baseURL, ignoreHTTPSErrors } = workerInfo.project.use;
      const context = await browser.newContext({
        ...(baseURL ? { baseURL } : {}),
        ...(ignoreHTTPSErrors ? { ignoreHTTPSErrors } : {}),
      });
      await new SessionPage(await context.newPage()).signIn(alice());
      const state = await context.storageState();
      await context.close();
      await use(state);
    },
    { scope: 'worker' },
  ],
});

export { expect };
