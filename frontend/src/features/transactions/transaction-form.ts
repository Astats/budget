import type { TFunction } from 'i18next';

import type { Category } from '@/api/categories';
import type { Transaction, TransactionDraft } from '@/api/transactions';
import { formatAmountInput, parseAmount } from '@/lib/money';
import { z } from '@/lib/zod';

export const NOTE_MAX_LENGTH = 500;

/**
 * Checks what the user typed and turns it into what the API takes. Only what helps while filling
 * in the form: the server is the authority (BUILD_PLAN Step 2.3).
 */
export function transactionFormSchema(
  t: TFunction,
  locale: string,
  categories: readonly Category[],
) {
  return z
    .object({
      kind: z.enum(['expense', 'income']),
      amount: z.string(),
      currency: z.string(),
      categoryId: z.string(),
      date: z.iso.date(t('transactions.errors.date')),
      note: z.string().trim().max(NOTE_MAX_LENGTH, t('transactions.errors.note')),
    })
    .superRefine(({ amount, currency, categoryId, kind }, context) => {
      const parsed = parseAmount(amount, currency, locale);
      if ('error' in parsed) {
        context.addIssue({
          code: 'custom',
          path: ['amount'],
          message: t(`transactions.errors.amount.${parsed.error}`),
        });
      }
      // Also after switching the kind, or when the category was deleted in the meantime.
      if (!categories.some((category) => category.id === categoryId && category.kind === kind)) {
        context.addIssue({
          code: 'custom',
          path: ['categoryId'],
          message: t('transactions.errors.category'),
        });
      }
    })
    .transform(({ amount, ...values }): TransactionDraft => {
      const parsed = parseAmount(amount, values.currency, locale);
      if ('error' in parsed) throw new Error('Not reached: the amount was checked above');
      return { ...values, amountMinor: parsed.amountMinor };
    });
}

/** What the user sees and edits; the amount as text, in the way of their locale. */
export type TransactionFormValues = z.input<ReturnType<typeof transactionFormSchema>>;

export function toFormValues(transaction: Transaction, locale: string): TransactionFormValues {
  const { id: _id, amountMinor, ...values } = transaction;
  return { ...values, amount: formatAmountInput(amountMinor, values.currency, locale) };
}
