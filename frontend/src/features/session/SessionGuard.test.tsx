import { screen, waitFor } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { describe, expect, it, vi } from 'vitest';

import { leaveTo } from '@/lib/navigation';
import type * as Navigation from '@/lib/navigation';
import { problem } from '@/testing/msw/handlers';
import { server } from '@/testing/msw/server';
import { renderApp } from '@/testing/render';

vi.mock('@/lib/navigation', async (original) => ({
  ...(await original<typeof Navigation>()),
  leaveTo: vi.fn(),
}));

const unauthenticated = () => problem(401, 'unauthenticated');

describe('session guard', () => {
  it('shows the requested page to a signed-in user', async () => {
    renderApp('/settings');

    expect(await screen.findByRole('heading', { level: 1, name: 'Settings' })).toBeInTheDocument();
  });

  it('shows the sign-in screen when nobody is signed in', async () => {
    server.use(http.get('*/api/v1/me', unauthenticated));
    renderApp('/transactions');

    expect(await screen.findByRole('link', { name: 'Sign in' })).toHaveAttribute(
      'href',
      '/oauth2/authorization/keycloak',
    );
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(screen.queryByRole('navigation')).not.toBeInTheDocument();
  });

  it('says so when signing in failed', async () => {
    server.use(http.get('*/api/v1/me', unauthenticated));
    renderApp('/?sign-in=failed');

    expect(await screen.findByRole('alert')).toHaveTextContent('Signing in did not work');
  });

  it('forgets all data and explains it when a later call returns 401', async () => {
    server.use(http.get('*/api/v1/settings', unauthenticated));
    const { queryClient } = renderApp();

    expect(await screen.findByRole('alert')).toHaveTextContent('Your session ended');
    expect(screen.getByRole('link', { name: 'Sign in' })).toBeInTheDocument();
    expect(queryClient.getQueryCache().getAll()).toEqual([]);
  });

  it('offers to try again when the server fails', async () => {
    server.use(http.get('*/api/v1/me', () => problem(500, 'internal-error'), { once: true }));
    const { user } = renderApp();

    expect(await screen.findByRole('alert')).toHaveTextContent('Something went wrong');
    await user.click(screen.getByRole('button', { name: 'Try again' }));

    expect(await screen.findByRole('heading', { name: 'Dashboard' })).toBeInTheDocument();
  });

  it('shows /signed-out without calling the API', () => {
    server.use(http.all('*/api/*', () => HttpResponse.error()));
    renderApp('/signed-out');

    expect(screen.getByRole('heading', { name: 'You are signed out' })).toBeInTheDocument();
    expect(document.title).toBe('You are signed out · Budget');
  });

  it('answers an unknown path with a way back', async () => {
    const { user } = renderApp('/nope');

    expect(await screen.findByRole('heading', { name: 'Page not found' })).toBeInTheDocument();
    await user.click(screen.getByRole('link', { name: 'Back to the dashboard' }));

    expect(screen.getByRole('heading', { name: 'Dashboard' })).toBeInTheDocument();
  });
});

describe('sign out', () => {
  it('removes all data from the page before leaving for the identity provider', async () => {
    const logoutUrl = 'http://idp.example.test/logout?client_id=budget-web';
    server.use(http.post('*/api/v1/auth/logout', () => HttpResponse.json({ logoutUrl })));
    const { user, queryClient } = renderApp();

    await user.click(await screen.findByRole('button', { name: 'Sign out' }));

    expect(await screen.findByText('Signing out…')).toBeInTheDocument();
    expect(leaveTo).toHaveBeenCalledExactlyOnceWith(logoutUrl);
    expect(queryClient.getQueryCache().getAll()).toEqual([]);
  });

  it('stays signed in and says so when signing out fails', async () => {
    server.use(http.post('*/api/v1/auth/logout', () => problem(503, 'service-unavailable')));
    const { user } = renderApp();

    await user.click(await screen.findByRole('button', { name: 'Sign out' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('not available right now');
    await waitFor(() => {
      expect(screen.getByRole('button', { name: 'Sign out' })).toBeEnabled();
    });
  });
});
