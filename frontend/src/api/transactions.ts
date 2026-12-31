import {
  keepPreviousData,
  noop,
  queryOptions,
  useMutation,
  useQuery,
  useQueryClient,
} from '@tanstack/react-query';
import { useEffect, useState } from 'react';

import { api } from './client';
import { CATEGORIES_KEY, TRANSACTIONS_KEY } from './query-keys';
import type { components } from './schema';

export type Transaction = components['schemas']['Transaction'];
export type TransactionDraft = Omit<Transaction, 'id'>;
export type TransactionSort = components['schemas']['TransactionSort'];
/** All of it given: the page needs to know what it shows. */
export type TransactionQuery = Required<components['schemas']['TransactionQuery']>;

/** A transaction with the version the server wants back in `If-Match`. */
export interface VersionedTransaction {
  transaction: Transaction;
  etag: string;
}

const pageOptions = (query: TransactionQuery) =>
  queryOptions({
    queryKey: [...TRANSACTIONS_KEY, 'search', query],
    // A POST that changes nothing: the search text must not be in a URL (ADR 0017).
    queryFn: async ({ signal }) => {
      const { data } = await api.POST('/api/v1/transactions/search', { body: query, signal });
      if (!data) throw new Error('POST /transactions/search returned no body');
      return data;
    },
  });

/**
 * One page of the list. Until another one has arrived, the last one stays (`isPlaceholderData`).
 * Loads the next page ahead, so pass the same object as long as the query is the same.
 */
export function useTransactionPage(query: TransactionQuery) {
  const queryClient = useQueryClient();
  const result = useQuery({ ...pageOptions(query), placeholderData: keepPreviousData });
  const { data, dataUpdatedAt, isPlaceholderData } = result;
  const hasNext =
    data !== undefined && !isPlaceholderData && (query.page + 1) * query.size < data.totalItems;
  useEffect(() => {
    if (!hasNext) return;
    // A failure doesn't matter yet: turning the page asks again.
    queryClient.query(pageOptions({ ...query, page: query.page + 1 })).catch(noop);
    // `dataUpdatedAt`: after a change, the page loaded ahead is outdated too.
  }, [hasNext, dataUpdatedAt, query, queryClient]);
  return result;
}

const LATEST: TransactionQuery = { filter: {}, sort: 'date,desc', page: 0, size: 5 };

/** The latest few, whatever they are. */
export function useLatestTransactions() {
  return useQuery(pageOptions(LATEST));
}

/** One transaction with its version, to change it. Never cached: an old version is of no use. */
export function useTransaction(id: string) {
  return useQuery({
    queryKey: ['transaction', id],
    gcTime: 0,
    // Only when asked: a failure would replace a form the user is filling in.
    refetchOnReconnect: false,
    queryFn: async ({ signal }): Promise<VersionedTransaction> => {
      const { data, response } = await api.GET('/api/v1/transactions/{transactionId}', {
        params: { path: { transactionId: id } },
        signal,
      });
      const etag = response.headers.get('ETag');
      if (!data || !etag) throw new Error('Transaction without body or ETag');
      return { transaction: data, etag };
    },
  });
}

/** After every change. A failed one can also mean that the category is gone. */
function useRefreshAfterChange() {
  const queryClient = useQueryClient();
  return async (_data: unknown, error: unknown) => {
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: TRANSACTIONS_KEY }),
      error ? queryClient.invalidateQueries({ queryKey: CATEGORIES_KEY }) : undefined,
    ]);
  };
}

/**
 * Creates a transaction, once: after a lost answer, sending the same content again repeats the
 * idempotency key, so the server returns the first result. Other content is another request and
 * needs its own key; the server refuses a key it has seen with something else (ADR 0011).
 */
export function useCreateTransaction() {
  const [keys] = useState(() => new Map<string, string>());
  return useMutation({
    mutationFn: async (draft: TransactionDraft) => {
      const content = JSON.stringify(draft);
      const key = keys.get(content) ?? crypto.randomUUID();
      keys.set(content, key);
      await api.POST('/api/v1/transactions', {
        params: { header: { 'Idempotency-Key': key } },
        body: draft,
      });
      // Stored. The same content from now on is a second transaction, such as another coffee.
      keys.delete(content);
    },
    onSettled: useRefreshAfterChange(),
  });
}

export function useUpdateTransaction() {
  return useMutation({
    mutationFn: async ({
      id,
      etag,
      draft,
    }: {
      id: string;
      etag: string;
      draft: TransactionDraft;
    }) => {
      await api.PATCH('/api/v1/transactions/{transactionId}', {
        params: { path: { transactionId: id }, header: { 'If-Match': etag } },
        headers: { 'Content-Type': 'application/merge-patch+json' },
        body: draft,
      });
    },
    onSettled: useRefreshAfterChange(),
  });
}

export function useDeleteTransaction() {
  return useMutation({
    mutationFn: async ({ id, etag }: { id: string; etag: string }) => {
      await api.DELETE('/api/v1/transactions/{transactionId}', {
        params: { path: { transactionId: id }, header: { 'If-Match': etag } },
      });
    },
    onSettled: useRefreshAfterChange(),
  });
}

/** Undoes a deletion. Doing it twice does no harm. */
export function useRestoreTransaction() {
  return useMutation({
    mutationFn: async (id: string) => {
      await api.POST('/api/v1/transactions/{transactionId}/restore', {
        params: { path: { transactionId: id } },
      });
    },
    onSettled: useRefreshAfterChange(),
  });
}
