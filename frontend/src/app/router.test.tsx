import { screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';

import { reloadPage } from '@/lib/navigation';
import type * as Navigation from '@/lib/navigation';
import { allowConsole } from '@/testing/console';
import { renderApp } from '@/testing/render';

import { routes } from './router';

vi.mock('@/lib/navigation', async (original) => ({
  ...(await original<typeof Navigation>()),
  reloadPage: vi.fn(),
}));

describe('pages that are loaded later', () => {
  it.each([
    ['/transactions', 'Transactions'],
    ['/transactions/new', 'New transaction'],
    ['/categories', 'Categories'],
    ['/settings', 'Settings'],
  ])('%s says that it is loading, then appears', async (route, heading) => {
    renderApp(route);

    expect(screen.getByRole('status')).toHaveTextContent('Loading…');
    expect(await screen.findByRole('heading', { level: 1, name: heading })).toBeInTheDocument();
  });

  it('offers to reload when the code of a page is gone', async () => {
    allowConsole(); // React Router reports the error
    const settings = routes[0]?.children?.[1]?.children?.find(({ path }) => path === 'settings');
    vi.spyOn(settings as { lazy: () => Promise<object> }, 'lazy').mockRejectedValue(
      new TypeError('Failed to fetch dynamically imported module'),
    );
    const { user } = renderApp();

    await user.click(await screen.findByRole('link', { name: 'Settings' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Something went wrong');
    await user.click(screen.getByRole('button', { name: 'Reload' }));
    expect(reloadPage).toHaveBeenCalledOnce();
  });
});
