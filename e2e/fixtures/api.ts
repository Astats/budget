import type { BrowserContext } from '@playwright/test';

import { BASE_URL } from '../config.ts';
import { expect } from './test.ts';

export interface NewTransaction {
  kind: 'expense' | 'income';
  category: string;
  amountMinor: number;
  date: string;
  note: string;
}

/** Stores transactions of the signed-in user one after the other, faster than with the form. */
export async function createTransactions(
  context: BrowserContext,
  transactions: readonly NewTransaction[],
): Promise<void> {
  const cookies = await context.cookies(BASE_URL);
  const csrf = cookies.find(({ name }) => name === 'XSRF-TOKEN')?.value ?? '';
  const answer = await context.request.get('/api/v1/categories');
  const { items } = (await answer.json()) as {
    items: { id: string; kind: string; name: string }[];
  };
  for (const { category, ...transaction } of transactions) {
    const owner = items.find(({ kind, name }) => kind === transaction.kind && name === category);
    const created = await context.request.post('/api/v1/transactions', {
      headers: { 'X-XSRF-TOKEN': csrf },
      data: { ...transaction, currency: 'EUR', categoryId: owner?.id },
    });
    expect(created.status()).toBe(201);
  }
}
