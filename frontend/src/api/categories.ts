import { useMutation, useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query';

import { api } from './client';
import { CATEGORIES_KEY, TRANSACTIONS_KEY } from './query-keys';
import type { components } from './schema';

export type Category = components['schemas']['Category'];
export type CategoryIconKey = components['schemas']['CategoryIcon'];
export type Kind = components['schemas']['Kind'];
/** What the user can change; the kind is fixed when a category is created. */
export type CategoryDraft = Pick<Category, 'name' | 'color' | 'icon'>;

/** A category with the version the server wants back in `If-Match`. Lists carry no version (ADR 0010). */
export interface VersionedCategory {
  category: Category;
  etag: string;
}

const ACTIVE_KEY = [...CATEGORIES_KEY, 'active'] as const;
const DELETED_KEY = [...CATEGORIES_KEY, 'deleted'] as const;
const ORDER_KEY = ['reorder-categories'] as const;

const refreshLists = (client: QueryClient) =>
  client.invalidateQueries({ queryKey: CATEGORIES_KEY });

/** Ordered by kind, then in the user's order. */
export function useCategories() {
  return useQuery({
    queryKey: ACTIVE_KEY,
    queryFn: async ({ signal }) => {
      const { data } = await api.GET('/api/v1/categories', { signal });
      if (!data) throw new Error('GET /categories returned no body');
      return data.items;
    },
  });
}

/** Deleted categories, the latest first. */
export function useDeletedCategories(enabled: boolean) {
  return useQuery({
    queryKey: DELETED_KEY,
    enabled,
    queryFn: async ({ signal }) => {
      const { data } = await api.GET('/api/v1/categories', {
        params: { query: { includeDeleted: true } },
        signal,
      });
      if (!data) throw new Error('GET /categories returned no body');
      return data.items
        .filter(({ deletedAt }) => deletedAt)
        .sort((a, b) => Date.parse(b.deletedAt ?? '') - Date.parse(a.deletedAt ?? ''));
    },
  });
}

/** One category with its version, to change it. Never cached: an old version is of no use. */
export function useCategory(id: string) {
  return useQuery({
    queryKey: ['category', id],
    gcTime: 0,
    queryFn: async ({ signal }): Promise<VersionedCategory> => {
      const { data, response } = await api.GET('/api/v1/categories/{categoryId}', {
        params: { path: { categoryId: id } },
        signal,
      });
      const etag = response.headers.get('ETag');
      if (!data || !etag) throw new Error('Category without body or ETag');
      return { category: data, etag };
    },
  });
}

/*
 * Failed changes refresh the lists too: most failures mean that the categories are not what the
 * screen shows (deleted, renamed or added elsewhere).
 */

export function useCreateCategory() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (category: CategoryDraft & { kind: Kind }) => {
      await api.POST('/api/v1/categories', { body: category });
    },
    onSettled: () => refreshLists(queryClient),
  });
}

export function useUpdateCategory() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ id, etag, draft }: { id: string; etag: string; draft: CategoryDraft }) => {
      await api.PATCH('/api/v1/categories/{categoryId}', {
        params: { path: { categoryId: id }, header: { 'If-Match': etag } },
        headers: { 'Content-Type': 'application/merge-patch+json' },
        body: draft,
      });
    },
    onSettled: () => refreshLists(queryClient),
  });
}

/** Deletes a category; with `reassignTo`, moves its transactions first. Returns how many moved. */
export function useDeleteCategory() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({
      id,
      etag,
      reassignTo,
    }: {
      id: string;
      etag: string;
      reassignTo?: string;
    }) => {
      const path = { categoryId: id };
      let moved = 0;
      if (reassignTo) {
        // Two requests: if the second one fails, repeating both does no harm.
        const { data } = await api.POST('/api/v1/categories/{categoryId}/reassign', {
          params: { path },
          body: { targetId: reassignTo },
        });
        moved = data?.movedTransactions ?? 0;
      }
      await api.DELETE('/api/v1/categories/{categoryId}', {
        params: { path, header: { 'If-Match': etag } },
      });
      return moved;
    },
    // Moved transactions have another category now, also if deleting failed afterwards.
    onSettled: () =>
      Promise.all([
        refreshLists(queryClient),
        queryClient.invalidateQueries({ queryKey: TRANSACTIONS_KEY }),
      ]),
  });
}

export function useRestoreCategory() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ id }: Category) => {
      await api.POST('/api/v1/categories/{categoryId}/restore', {
        params: { path: { categoryId: id } },
      });
    },
    onSettled: () => refreshLists(queryClient),
  });
}

/**
 * Stores a new order of all categories of a kind. The list changes at once, without waiting for the
 * server; `scope` sends quick changes one after the other, so the last one wins.
 */
export function useReorderCategories() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationKey: ORDER_KEY,
    scope: { id: ORDER_KEY[0] },
    mutationFn: async ({ kind, categories }: { kind: Kind; categories: readonly Category[] }) => {
      await api.PUT('/api/v1/categories/order', {
        body: { kind, ids: categories.map(({ id }) => id) },
      });
    },
    onMutate: async ({ kind, categories }) => {
      queryClient.setQueryData<Category[]>(ACTIVE_KEY, (list) => [
        ...(list ?? []).filter((category) => category.kind !== kind),
        ...categories,
      ]);
      // An answer that is still on its way has the old order.
      await queryClient.cancelQueries({ queryKey: ACTIVE_KEY }, { revert: false });
    },
    onSettled: async () => {
      // Only after the last change: until then, the server's order is older than the one shown.
      if (queryClient.isMutating({ mutationKey: ORDER_KEY }) === 1) await refreshLists(queryClient);
    },
  });
}
