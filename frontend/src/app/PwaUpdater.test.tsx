import { act, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { RegisterSWOptions } from 'vite-plugin-pwa/types';

import { reloadPage } from '@/lib/navigation';
import type * as Navigation from '@/lib/navigation';

import { PwaUpdater } from './PwaUpdater';

vi.mock('@/lib/navigation', async (original) => ({
  ...(await original<typeof Navigation>()),
  reloadPage: vi.fn(),
}));

const updateServiceWorker = vi.fn(() => Promise.resolve());
/** The new version, while it waits. */
let waiting: (EventTarget & { state: string }) | null;
/** What the service worker tells the page. */
let worker: { waiting: () => void; tookOver: () => void };
vi.mock('virtual:pwa-register/react', () => ({
  useRegisterSW: ({ onNeedReload }: RegisterSWOptions) => {
    const [needRefresh, setNeedRefresh] = useState(false);
    worker = {
      waiting: () => {
        setNeedRefresh(true);
      },
      tookOver: () => onNeedReload?.(),
    };
    return { needRefresh: [needRefresh, setNeedRefresh], updateServiceWorker };
  },
}));

const message = () => screen.queryByRole('alert');
const click = (name: string) => userEvent.click(screen.getByRole('button', { name }));

const activate = () => {
  const activated = waiting!;
  waiting = null;
  activated.state = 'activated';
  activated.dispatchEvent(new Event('statechange'));
};

beforeEach(() => {
  updateServiceWorker.mockClear();
  vi.mocked(reloadPage).mockClear();
  waiting = Object.assign(new EventTarget(), { state: 'installed' });
  vi.stubGlobal(
    'navigator',
    Object.assign(Object.create(navigator) as Navigator, {
      serviceWorker: { getRegistration: () => Promise.resolve({ waiting }) },
    }),
  );
  render(<PwaUpdater />);
});

describe('update prompt', () => {
  it('appears when a new version is waiting', () => {
    expect(message()).toBeNull();

    act(() => worker.waiting());

    expect(message()).toHaveTextContent('A new version of Budget is available.');
  });

  it('starts the new version on request, and reloads once it has taken over', async () => {
    act(() => worker.waiting());

    await click('Reload');
    expect(updateServiceWorker).toHaveBeenCalledOnce();
    expect(reloadPage).not.toHaveBeenCalled();

    activate(); // and no `tookOver`, as in a tab without a service worker
    expect(reloadPage).toHaveBeenCalledOnce();
  });

  it('can be put off', async () => {
    act(() => worker.waiting());

    await click('Later');

    expect(message()).toBeNull();
    expect(updateServiceWorker).not.toHaveBeenCalled();
  });

  it('never reloads because of another tab, but asks again', async () => {
    act(() => worker.waiting());
    await click('Later');

    activate();
    act(() => worker.tookOver());

    expect(reloadPage).not.toHaveBeenCalled();
    expect(message()).toBeInTheDocument();

    // Nothing is waiting any more, so nothing would answer a second request.
    await click('Reload');
    expect(updateServiceWorker).not.toHaveBeenCalled();
    expect(reloadPage).toHaveBeenCalledOnce();
  });
});
