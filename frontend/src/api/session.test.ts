import { describe, expect, it, vi } from 'vitest';

import { SessionStore } from './session';

describe('SessionStore', () => {
  it('tells a first visit from a session that ended', () => {
    const store = new SessionStore();
    store.unauthorized();
    expect(store.getState()).toEqual({ status: 'signed-out', reason: null });

    store.reset();
    store.signedIn();
    store.unauthorized();
    expect(store.getState()).toEqual({ status: 'signed-out', reason: 'ended' });
  });

  it('ignores late answers after signing out', () => {
    const store = new SessionStore();
    store.signedIn();
    store.accountDeleted();

    store.unauthorized();
    store.signedIn();

    expect(store.getState()).toEqual({ status: 'signed-out', reason: 'deleted' });
  });

  it('stops notifying after unsubscribing', () => {
    const store = new SessionStore();
    const listener = vi.fn();
    const unsubscribe = store.subscribe(listener);
    store.signedIn();
    unsubscribe();
    store.leaving();

    expect(listener).toHaveBeenCalledOnce();
  });
});
