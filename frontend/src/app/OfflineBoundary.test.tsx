import { onlineManager } from '@tanstack/react-query';
import { act, screen, waitFor } from '@testing-library/react';
import { http } from 'msw';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { fixtures, settingsResponse } from '@/testing/msw/handlers';
import { server } from '@/testing/msw/server';
import { renderApp } from '@/testing/render';

const offlineScreen = () => screen.queryByRole('dialog', { name: 'You are offline' });
const connection = (state: 'online' | 'offline') =>
  act(() => {
    window.dispatchEvent(new Event(state));
  });

afterEach(() => {
  onlineManager.setOnline(true);
});

describe('offline screen', () => {
  it('replaces the app while there is no connection', async () => {
    renderApp();
    await screen.findByRole('heading', { name: 'Dashboard' });
    expect(offlineScreen()).toBeNull();

    connection('offline');

    expect(offlineScreen()).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Dashboard' })).toBeNull();
    expect(screen.queryByRole('navigation')).toBeNull();

    connection('online');

    expect(offlineScreen()).toBeNull();
    expect(screen.getByRole('heading', { name: 'Dashboard' })).toBeInTheDocument();
  });

  it('keeps what was typed, and the focus', async () => {
    const { user } = renderApp('/transactions/new');
    await user.type(await screen.findByLabelText('Amount'), '12.50');

    connection('offline');
    (document.activeElement as HTMLElement).blur(); // hidden elements lose it, except in jsdom
    connection('online');

    expect(screen.getByLabelText('Amount')).toHaveValue('12.50');
    expect(screen.getByLabelText('Amount')).toHaveFocus();
  });

  it('shows when the app starts offline, and loads the page once there is a connection', async () => {
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false);
    let calls = 0;
    server.events.on('request:start', () => {
      calls++;
    });
    renderApp();

    expect(offlineScreen()).toBeInTheDocument();
    expect(calls).toBe(0);

    connection('online');

    expect(await screen.findByRole('heading', { name: 'Dashboard' })).toBeInTheDocument();
    server.events.removeAllListeners();
  });

  it('asks the server again for data that got old in the meantime', async () => {
    let calls = 0;
    server.use(
      http.get('*/api/v1/settings', () => {
        calls++;
        return settingsResponse(fixtures.settings, 0);
      }),
    );
    const { queryClient } = renderApp();
    await waitFor(() => {
      expect(calls).toBe(1);
    });
    await waitFor(() => {
      expect(queryClient.isFetching()).toBe(0);
    });

    connection('offline');
    vi.spyOn(Date, 'now').mockReturnValue(Date.now() + 60_000);
    connection('online');

    await waitFor(() => {
      expect(calls).toBe(2);
    });
  });

  it('cannot be closed with Escape', () => {
    renderApp();
    connection('offline');
    const dialog = offlineScreen() as HTMLDialogElement;

    const cancel = new Event('cancel', { cancelable: true });
    act(() => {
      dialog.dispatchEvent(cancel);
    });
    expect(cancel.defaultPrevented).toBe(true);

    act(() => {
      dialog.close(); // what Chrome does at the second Escape
      dialog.dispatchEvent(new Event('close'));
    });
    expect(offlineScreen()).toBeInTheDocument();
  });
});
