import { defineConfig, devices } from '@playwright/test';

import { BASE_URL } from './config.ts';

const isCi = Boolean(process.env.CI);

// Runs against a stack that is already up (`pnpm stack:up`): the same images and headers as production.
export default defineConfig({
  testDir: './specs',
  fullyParallel: true,
  forbidOnly: isCi,
  retries: isCi ? 1 : 0,
  workers: 2,
  timeout: 30_000,
  expect: { timeout: 10_000 },
  reporter: isCi
    ? [['list'], ['html', { open: 'never' }], ['github']]
    : [['list'], ['html', { open: 'never' }]],
  use: {
    baseURL: BASE_URL,
    // Only for Caddy's local CA, which the browser doesn't know.
    ignoreHTTPSErrors: new URL(BASE_URL).hostname === 'localhost',
    screenshot: 'only-on-failure',
    // Not in CI: a trace contains session cookies and typed passwords, and artifacts can be downloaded.
    trace: isCi ? 'off' : 'retain-on-failure',
    contextOptions: { reducedMotion: 'reduce' },
  },
  projects: [
    { name: 'chromium', use: { ...devices['Desktop Chrome'] } },
    { name: 'firefox', use: { ...devices['Desktop Firefox'] } },
    { name: 'webkit', use: { ...devices['Desktop Safari'] } },
    { name: 'mobile-chrome', use: { ...devices['Pixel 7'] } },
  ],
});
