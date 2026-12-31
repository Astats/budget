import { render } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter } from 'react-router';
import { vi } from 'vitest';

import { createQueryClient } from '@/api/query-client';
import { session } from '@/api/session';
import { App } from '@/app/App';
import { routes } from '@/app/router';
// The router loads these when they are needed. Loaded here already, because the first time takes Vitest
// longer than `findBy…` waits.
import '@/features/categories/CategoriesPage';
import '@/features/import-export/ImportExportPage';
import '@/features/settings/SettingsPage';
import '@/features/transactions/TransactionEditorPages';
import '@/features/transactions/TransactionsPage';

/** Renders the whole app, with its real routes and guard, as after a page load at `route`. */
export function renderApp(route = '/', { fakeTimers = false } = {}) {
  session.reset();
  const queryClient = createQueryClient();
  const router = createMemoryRouter(routes, { initialEntries: [route] });
  const user = userEvent.setup(fakeTimers ? { advanceTimers: vi.advanceTimersByTime } : {});
  return {
    ...render(<App queryClient={queryClient} router={router} />),
    queryClient,
    router,
    user,
  };
}
