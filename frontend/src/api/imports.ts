import { useIsMutating, useMutation, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';

import { fileName, saveFile } from '@/lib/download';

import { api } from './client';
import { CATEGORIES_KEY, TRANSACTIONS_KEY } from './query-keys';
import type { components } from './schema';

export type ImportJob = components['schemas']['ImportJob'];
export type ImportRow = components['schemas']['ImportRow'];
export type ImportError = components['schemas']['ImportError'];
export type ImportOptions = components['schemas']['ImportCommit'];
export type ImportResult = components['schemas']['ImportResult'];

/** The server's limit. Checked before the upload too, which can take long. */
export const MAX_IMPORT_BYTES = 5 * 1024 * 1024;

/** Lets the server check a file. It imports nothing yet. */
export function useUploadImport() {
  return useMutation({
    mutationFn: async (file: File) => {
      const { data } = await api.POST('/api/v1/imports', {
        // The contract's type for a file is a string; the serializer ignores it.
        body: { file: file.name },
        bodySerializer: () => {
          const form = new FormData();
          form.append('file', file);
          return form;
        },
      });
      if (!data) throw new Error('POST /imports returned no body');
      return data;
    },
  });
}

/** Forgets an upload. If that fails, the server does it by itself after half an hour. */
export function useDiscardImport() {
  return useMutation({
    mutationFn: async (importId: string) => {
      await api.DELETE('/api/v1/imports/{importId}', { params: { path: { importId } } });
    },
  });
}

const COMMIT_KEY = ['commit-import'];

/** Whether an import is being stored. It can't be stopped then. */
export const useIsCommitting = () => useIsMutating({ mutationKey: COMMIT_KEY }) > 0;

/**
 * Imports the rows of an upload, once: after a lost answer, trying again with the same options gets the first
 * result (ADR 0011).
 */
export function useCommitImport(importId: string) {
  const queryClient = useQueryClient();
  const [keys] = useState(() => new Map<string, string>());
  return useMutation({
    mutationKey: COMMIT_KEY,
    mutationFn: async (options: ImportOptions) => {
      const content = JSON.stringify(options);
      const key = keys.get(content) ?? crypto.randomUUID();
      keys.set(content, key);
      const { data } = await api.POST('/api/v1/imports/{importId}/commit', {
        params: { path: { importId }, header: { 'Idempotency-Key': key } },
        body: options,
      });
      if (!data) throw new Error('POST /imports/{importId}/commit returned no body');
      return data;
    },
    onSettled: () =>
      Promise.all(
        [TRANSACTIONS_KEY, CATEGORIES_KEY].map((queryKey) =>
          queryClient.invalidateQueries({ queryKey }),
        ),
      ),
  });
}

/** Saves all errors of an upload as a CSV file; the preview has only the first ones. */
export function useDownloadImportErrors(callbacks: { onError: (error: Error) => void }) {
  return useMutation({
    ...callbacks,
    mutationFn: async (importId: string) => {
      const { data, response } = await api.GET('/api/v1/imports/{importId}/errors.csv', {
        params: { path: { importId } },
        parseAs: 'blob',
      });
      if (!data) throw new Error('GET /imports/{importId}/errors.csv returned no body');
      saveFile(fileName(response, 'budget-import-errors.csv'), data);
    },
  });
}
