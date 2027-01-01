import { useIsMutating, useMutation, useQueryClient } from '@tanstack/react-query';

import { fileName, saveFile } from '@/lib/download';

import { SETTINGS_KEY } from './account';
import { api } from './client';
import { CATEGORIES_KEY, TRANSACTIONS_KEY } from './query-keys';
import type { components } from './schema';

export type RestoreMode = components['schemas']['RestoreMode'];
export type RestoreResult = components['schemas']['RestoreResult'];

/** The server's limit. Checked before the upload too, which can take long. */
export const MAX_BACKUP_BYTES = 20 * 1024 * 1024;

const EXPORT_KEY = ['export-account'];
const RESTORE_KEY = ['restore-account'];

/** Saves the whole account as a file. Goes on when the user leaves the page, as `useExportTransactions`. */
export function useExportAccount(callbacks: {
  onSuccess: () => void;
  onError: (error: Error) => void;
}) {
  const isExporting = useIsMutating({ mutationKey: EXPORT_KEY }) > 0;
  const { mutate } = useMutation({
    ...callbacks,
    mutationKey: EXPORT_KEY,
    mutationFn: async () => {
      const { data, response } = await api.GET('/api/v1/account/export', { parseAs: 'blob' });
      if (!data) throw new Error('GET /account/export returned no body');
      saveFile(fileName(response, 'budget-account.json'), data);
    },
  });
  return { exportAccount: mutate, isExporting };
}

/** Whether a file is being restored, also if the user has left the page since. It can't be stopped then. */
export const useIsRestoring = () => useIsMutating({ mutationKey: RESTORE_KEY }) > 0;

export function useRestoreAccount() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationKey: RESTORE_KEY,
    mutationFn: async ({ file, mode }: { file: File; mode: RestoreMode }) => {
      const { data } = await api.POST('/api/v1/account/restore', {
        params: { query: { mode } },
        // Sent as it is. The server checks it, so reading it here would only take memory.
        body: file as never,
        bodySerializer: (content: unknown) => content as File,
      });
      if (!data) throw new Error('POST /account/restore returned no body');
      return data;
    },
    // Also after an error: if the answer was lost, the data may have changed.
    onSettled: () =>
      Promise.all(
        [TRANSACTIONS_KEY, CATEGORIES_KEY, SETTINGS_KEY].map((queryKey) =>
          queryClient.invalidateQueries({ queryKey }),
        ),
      ),
  });
}
