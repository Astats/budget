import {
  queryOptions,
  useMutation,
  useQuery,
  useQueryClient,
  type QueryClient,
} from '@tanstack/react-query';

import { leaveTo } from '@/lib/navigation';

import { api } from './client';
import type { components } from './schema';
import { session } from './session';

export type Me = components['schemas']['Me'];
export type Settings = components['schemas']['Settings'];

export interface CurrentUser extends Me {
  /** `sessionExpiresAt` as a time of this device's clock, which may be wrong. */
  sessionEndsAt: number;
}

/** Settings with the version the server wants back in `If-Match`. */
export interface VersionedSettings {
  settings: Settings;
  etag: string;
}

export const ME_KEY = ['me'] as const;
export const SETTINGS_KEY = ['settings'] as const;

const meQuery = queryOptions({
  queryKey: ME_KEY,
  queryFn: async ({ signal }): Promise<CurrentUser> => {
    const { data, response } = await api.GET('/api/v1/me', { signal });
    if (!data) throw new Error('GET /me returned no body');
    session.signedIn();
    const now = Date.now();
    const serverNow = Date.parse(response.headers.get('Date') ?? '') || now;
    return { ...data, sessionEndsAt: now + Date.parse(data.sessionExpiresAt) - serverNow };
  },
  // Refreshed by createQueryClient after other calls.
  staleTime: Infinity,
});

export function useMe() {
  return useQuery(meQuery);
}

function versioned(data: Settings | undefined, response: Response): VersionedSettings {
  const etag = response.headers.get('ETag');
  if (!data || !etag) throw new Error('Settings without body or ETag');
  return { settings: data, etag };
}

export function useSettings() {
  return useQuery({
    queryKey: SETTINGS_KEY,
    queryFn: async ({ signal }) => {
      const { data, response } = await api.GET('/api/v1/settings', { signal });
      return versioned(data, response);
    },
  });
}

export function useReplaceSettings() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ settings, etag }: VersionedSettings) => {
      const { data, response } = await api.PUT('/api/v1/settings', {
        params: { header: { 'If-Match': etag } },
        body: settings,
      });
      return versioned(data, response);
    },
    onSuccess: (saved) => {
      queryClient.setQueryData(SETTINGS_KEY, saved);
    },
  });
}

/** Ends the server session, then leaves for the identity provider, which ends its own. */
export function useSignOut() {
  return useMutation({
    mutationFn: async () => {
      const { data } = await api.POST('/api/v1/auth/logout');
      if (!data) throw new Error('Logout returned no body');
      session.leaving();
      leaveTo(data.logoutUrl);
    },
  });
}

/** What `DELETE /account` wants to read, so that no stray request deletes an account. */
export const DELETE_CONFIRMATION = 'DELETE';

export function useDeleteAccount() {
  return useMutation({
    mutationFn: async () => {
      await api.DELETE('/api/v1/account', { body: { confirm: DELETE_CONFIRMATION } });
      session.accountDeleted();
    },
  });
}

/** Forgets all user data as soon as nobody is signed in any more. Returns the unsubscribe function. */
export function clearCacheOnSignOut(queryClient: QueryClient): () => void {
  return session.subscribe(() => {
    const { status } = session.getState();
    if (status === 'signed-out' || status === 'leaving') queryClient.clear();
  });
}
