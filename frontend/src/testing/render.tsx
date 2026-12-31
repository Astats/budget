import { render } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter } from 'react-router';
import { vi } from 'vitest';

import { createQueryClient } from '@/api/query-client';
import { session } from '@/api/session';
import { App } from '@/app/App';
import { routes } from '@/app/router';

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
