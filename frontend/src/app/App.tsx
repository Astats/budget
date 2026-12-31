import { QueryClientProvider, type QueryClient } from '@tanstack/react-query';
import { useEffect, type ReactNode } from 'react';
import type { createBrowserRouter } from 'react-router';
// Not the one from 'react-router', which ignores `flushSync`.
import { RouterProvider } from 'react-router/dom';

import { clearCacheOnSignOut } from '@/api/account';
import { reloadWhenRestored } from '@/lib/navigation';

import { OfflineBoundary } from './OfflineBoundary';

export function App({
  queryClient,
  router,
  banner,
}: {
  queryClient: QueryClient;
  router: ReturnType<typeof createBrowserRouter>;
  /** Shown above every page. */
  banner?: ReactNode;
}) {
  useEffect(() => clearCacheOnSignOut(queryClient), [queryClient]);
  useEffect(() => reloadWhenRestored(), []);
  return (
    <QueryClientProvider client={queryClient}>
      <OfflineBoundary>
        {banner}
        <RouterProvider router={router} />
      </OfflineBoundary>
    </QueryClientProvider>
  );
}
