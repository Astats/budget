import { useSyncExternalStore } from 'react';

/** Why the user is signed out, if they were signed in before. */
export type SignedOutReason = 'ended' | 'deleted';

export type SessionState =
  | { status: 'unknown' }
  | { status: 'signed-in' }
  | { status: 'leaving' }
  | { status: 'signed-out'; reason: SignedOutReason | null };

/**
 * What the SPA knows about the server session. The cookie is HttpOnly, so the only evidence is how
 * the API answers: `GET /me` succeeds, or any call returns 401. Outside React, because the API
 * client reports to it. Signing in is a full page load, which starts over at `unknown`.
 */
export class SessionStore {
  #state: SessionState = { status: 'unknown' };
  readonly #listeners = new Set<() => void>();

  readonly getState = (): SessionState => this.#state;

  readonly subscribe = (listener: () => void): (() => void) => {
    this.#listeners.add(listener);
    return () => {
      this.#listeners.delete(listener);
    };
  };

  /** `GET /me` answered. A late answer doesn't undo a sign-out. */
  signedIn(): void {
    if (this.#state.status === 'unknown') this.#set({ status: 'signed-in' });
  }

  /** The API answered 401. Several calls can fail at once; the first one decides the reason. */
  unauthorized(): void {
    if (this.#state.status === 'signed-in') this.ended();
    else if (this.#state.status === 'unknown') this.#set({ status: 'signed-out', reason: null });
  }

  ended(): void {
    this.#set({ status: 'signed-out', reason: 'ended' });
  }

  accountDeleted(): void {
    this.#set({ status: 'signed-out', reason: 'deleted' });
  }

  /** Signed out here; the browser is about to go to the identity provider. */
  leaving(): void {
    this.#set({ status: 'leaving' });
  }

  /** Back to the state of a fresh page load. */
  reset(): void {
    this.#set({ status: 'unknown' });
  }

  #set(state: SessionState): void {
    this.#state = state;
    for (const listener of this.#listeners) listener();
  }
}

export const session = new SessionStore();

export function useSessionState(): SessionState {
  return useSyncExternalStore(session.subscribe, session.getState);
}
