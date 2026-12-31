import { QueryClientProvider } from '@tanstack/react-query';
import { act, renderHook } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import { server } from '@/testing/msw/server';
import { FakeTransactions } from '@/testing/msw/transactions';

import { createQueryClient } from './query-client';
import { useCreateTransaction, type TransactionDraft } from './transactions';

const coffee: TransactionDraft = {
  kind: 'expense',
  amountMinor: 350,
  currency: 'EUR',
  categoryId: '0197f000-0000-7000-8000-000000000001',
  date: '2026-12-31',
  note: 'Coffee',
};

describe('useCreateTransaction', () => {
  it('stores the same content again once the first was confirmed', async () => {
    const api = new FakeTransactions();
    server.use(...api.handlers);
    const queryClient = createQueryClient();
    const { result } = renderHook(() => useCreateTransaction(), {
      wrapper: ({ children }) => (
        <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>
      ),
    });

    await act(() => result.current.mutateAsync(coffee));
    await act(() => result.current.mutateAsync(coffee));

    expect(api.items).toHaveLength(2);
  });
});
