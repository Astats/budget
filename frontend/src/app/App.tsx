import { QueryClientProvider, type QueryClient } from '@tanstack/react-query';
import { useEffect } from 'react';
import { RouterProvider, type createBrowserRouter } from 'react-router';

import { clearCacheOnSignOut } from '@/api/account';
import { reloadWhenRestored } from '@/lib/navigation';

export function App({
  queryClient,
  router,
}: {
  queryClient: QueryClient;
  router: ReturnType<typeof createBrowserRouter>;
}) {
  useEffect(() => clearCacheOnSignOut(queryClient), [queryClient]);
  useEffect(() => reloadWhenRestored(), []);
  return (
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} />
    </QueryClientProvider>
  );
}
