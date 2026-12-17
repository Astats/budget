import '@testing-library/jest-dom/vitest';

import { cleanup } from '@testing-library/react';
import { afterAll, afterEach, beforeAll, beforeEach, vi } from 'vitest';

import { initI18n } from '@/i18n';
import { checkConsoleGuard, startConsoleGuard } from '@/testing/console';
import { server } from '@/testing/msw/server';

initI18n('en-US');

// MSW: every request needs a handler. An unhandled request (MSW 3: "frame") is an error, never a
// real network call.
beforeAll(() => {
  server.listen({ onUnhandledFrame: 'error' });
});
afterAll(() => {
  server.close();
});

beforeEach(() => {
  startConsoleGuard();
  // jsdom has no matchMedia (used by the theme).
  vi.stubGlobal(
    'matchMedia',
    vi.fn((query: string) => ({
      matches: false,
      media: query,
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
    })),
  );
});

afterEach(() => {
  cleanup();
  server.resetHandlers();
  localStorage.clear();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  checkConsoleGuard();
});
