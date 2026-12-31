import { MutationCache, onlineManager, QueryCache, QueryClient } from '@tanstack/react-query';

import { ME_KEY } from './account';
import { ApiError } from './errors';

/** Calls closer together than this don't ask again when the session ends. */
const SESSION_REFRESH_MS = 60_000;

/** Temporary failures of the proxy or the network. Anything else fails again when repeated. */
function isTemporary(error: Error): boolean {
  return error instanceof ApiError ? [502, 503, 504].includes(error.status) : true;
}

export function createQueryClient(): QueryClient {
  // TanStack Query only listens for changes. The app can also start offline, from the service worker.
  onlineManager.setOnline(navigator.onLine);
  /*
   * Every API call postpones the idle timeout on the server, so `sessionExpiresAt` goes stale. Ask
   * again after other calls, never on a timer: a timer would keep an unattended session alive.
   */
  const refreshSessionEnd = () => {
    const askedAt = client.getQueryState(ME_KEY)?.dataUpdatedAt;
    if (askedAt && Date.now() - askedAt > SESSION_REFRESH_MS) {
      void client.invalidateQueries({ queryKey: ME_KEY });
    }
  };
  const client = new QueryClient({
    queryCache: new QueryCache({
      onSuccess: (_data, query) => {
        if (query.queryKey[0] !== ME_KEY[0]) refreshSessionEnd();
      },
    }),
    mutationCache: new MutationCache({ onSuccess: refreshSessionEnd }),
    defaultOptions: {
      queries: {
        staleTime: 30_000,
        refetchOnWindowFocus: false,
        retry: (failures, error) => failures < 2 && isTemporary(error),
      },
      mutations: { retry: false },
    },
  });
  return client;
}
