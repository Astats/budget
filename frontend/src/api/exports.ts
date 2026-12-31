import { useIsMutating, useMutation } from '@tanstack/react-query';

import { saveFile } from '@/lib/download';

import { api } from './client';
import type { TransactionQuery } from './transactions';

/** The name the server gave the file. It never contains anything a user typed. */
function fileName(response: Response): string {
  const name = /filename="([\w.-]+)"/.exec(response.headers.get('Content-Disposition') ?? '');
  return name?.[1] ?? 'budget-transactions.csv';
}

const EXPORT_KEY = ['export-transactions'];

/**
 * Downloads the matching transactions as CSV. With `fetch` instead of a link, because the filter must not be in
 * a URL (ADR 0017). Fails if the connection breaks halfway, so half a file is never saved (ADR 0020).
 *
 * An export goes on when the user leaves the page. So the callbacks are options here: those of `mutate` are
 * dropped with the component. `isExporting` counts exports of other pages too.
 */
export function useExportTransactions(callbacks: {
  onSuccess: () => void;
  onError: (error: Error) => void;
}) {
  const isExporting = useIsMutating({ mutationKey: EXPORT_KEY }) > 0;
  const { mutate } = useMutation({
    ...callbacks,
    mutationKey: EXPORT_KEY,
    mutationFn: async (filter: TransactionQuery['filter']) => {
      const { data, response } = await api.POST('/api/v1/exports/transactions.csv', {
        body: filter,
        parseAs: 'blob',
      });
      if (!data) throw new Error('POST /exports/transactions.csv returned no body');
      saveFile(fileName(response), data);
    },
  });
  return { exportTransactions: mutate, isExporting };
}
