import { act, screen } from '@testing-library/react';
import { http } from 'msw';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { fixtures, meEndingIn, settingsResponse } from '@/testing/msw/handlers';
import { server } from '@/testing/msw/server';
import { renderApp } from '@/testing/render';

const MINUTE = 60_000;
const stayButton = () => screen.queryByRole('button', { name: 'Stay signed in' });
const advance = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));

/** Serves `/me` and counts the calls. Each call gets the next lifetime; the last one repeats. */
function serveMe(...lifetimes: number[]) {
  let calls = 0;
  server.use(
    http.get('*/api/v1/me', () => {
      const lifetime = lifetimes[Math.min(calls, lifetimes.length - 1)]!;
      calls++;
      return meEndingIn(lifetime);
    }),
  );
  return () => calls;
}

async function renderDashboard() {
  const app = renderApp('/', { fakeTimers: true });
  await screen.findByRole('heading', { name: 'Dashboard' });
  return app;
}

beforeEach(() => {
  vi.useFakeTimers({ shouldAdvanceTime: true });
});
afterEach(() => {
  vi.useRealTimers();
});

describe('session expiry', () => {
  it('warns two minutes before the end, not earlier', async () => {
    serveMe(30 * MINUTE);
    await renderDashboard();

    await advance(27.8 * MINUTE);
    expect(stayButton()).toBeNull();
    await advance(0.4 * MINUTE);
    expect(stayButton()).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent('Your session ends at');
  });

  it('extends the session on request, and warns again later', async () => {
    serveMe(30 * MINUTE);
    const { user } = await renderDashboard();
    await advance(28.5 * MINUTE);

    await user.click(stayButton()!);

    await vi.waitFor(() => expect(stayButton()).toBeNull());
    await advance(27 * MINUTE);
    expect(stayButton()).toBeNull();
    await advance(1.5 * MINUTE);
    expect(stayButton()).toBeInTheDocument();
  });

  it('says that the absolute limit cannot be extended', async () => {
    serveMe(30 * MINUTE, 1.4 * MINUTE);
    const { user } = await renderDashboard();
    await advance(28.5 * MINUTE);

    await user.click(stayButton()!);

    expect(await screen.findByText(/cannot be extended/)).toBeInTheDocument();
    expect(stayButton()).toBeNull();
  });

  it('hides the data at the end without asking the server, which would extend the session', async () => {
    const calls = serveMe(30 * MINUTE);
    const { queryClient } = await renderDashboard();

    await advance(30.1 * MINUTE);

    expect(screen.getByRole('alert')).toHaveTextContent('Your session ended');
    expect(queryClient.getQueryCache().getAll()).toEqual([]);
    expect(calls()).toBe(1);
  });

  it('ends at once when the device wakes up after the end', async () => {
    serveMe(30 * MINUTE);
    await renderDashboard();

    vi.setSystemTime(Date.now() + 31 * MINUTE); // the timers don't notice
    act(() => {
      document.dispatchEvent(new Event('visibilitychange'));
    });

    expect(screen.getByRole('alert')).toHaveTextContent('Your session ended');
  });

  it('works when the clock of the device is wrong', async () => {
    server.use(
      http.get('*/api/v1/me', () => meEndingIn(30 * MINUTE, Date.now() - 3 * 60 * MINUTE)),
    );
    await renderDashboard();

    await advance(27 * MINUTE);
    expect(stayButton()).toBeNull();
    await advance(1.5 * MINUTE);
    expect(stayButton()).toBeInTheDocument();
  });

  it('learns the new end after other API calls, at most once a minute', async () => {
    const calls = serveMe(30 * MINUTE);
    server.use(http.get('*/api/v1/settings', () => settingsResponse(fixtures.settings, 0)));
    const { queryClient } = await renderDashboard();
    const callApi = () => act(() => queryClient.refetchQueries({ queryKey: ['settings'] }));

    await advance(0.5 * MINUTE);
    await callApi();
    expect(calls()).toBe(1);

    await advance(9.5 * MINUTE);
    await callApi();
    await vi.waitFor(() => expect(calls()).toBe(2));

    await advance(19 * MINUTE); // 29 minutes after the first answer
    expect(stayButton()).toBeNull();
  });
});
