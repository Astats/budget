import { zodResolver } from '@hookform/resolvers/zod';
import { useEffect, useMemo, useState, type ReactNode } from 'react';
import { useController, useForm, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';

import type { Category } from '@/api/categories';
import { fieldErrorMessages } from '@/api/error-messages';
import type { TransactionDraft } from '@/api/transactions';
import { Field, NativeSelect } from '@/components/form/Field';
import { Input } from '@/components/ui/input';
import { Textarea } from '@/components/ui/textarea';
import { CURRENCIES } from '@/lib/currencies';
import { formatAmountInput } from '@/lib/money';
import { cn, withCurrent } from '@/lib/utils';

import {
  NOTE_MAX_LENGTH,
  transactionFormSchema,
  type TransactionFormValues,
} from './transaction-form';

const KINDS = ['expense', 'income'] as const;

/**
 * The form's field for each property of the API that can be refused, in the order of the page: the
 * first one with an error gets the focus.
 */
const FIELDS: readonly [property: string, field: keyof TransactionFormValues][] = [
  ['kind', 'kind'],
  ['amountMinor', 'amount'],
  ['currency', 'currency'],
  ['categoryId', 'categoryId'],
  ['date', 'date'],
  ['note', 'note'],
];

export function TransactionForm({
  initialValues,
  initialLocale,
  categories,
  error,
  onChange,
  onSubmit,
  children,
}: {
  initialValues: TransactionFormValues;
  /** The one `initialValues` were written for. */
  initialLocale: string;
  categories: readonly Category[];
  /** Why saving failed; errors of single fields are shown at the field. */
  error: unknown;
  onChange: () => void;
  /** Settles when the request has; until then, submitting again does nothing. */
  onSubmit: (draft: TransactionDraft) => Promise<void>;
  /** Messages and buttons. */
  children: ReactNode;
}) {
  const { t } = useTranslation();
  // Kept while the form is open: "1.234" is another amount when read with another locale.
  const [locale] = useState(initialLocale);
  const schema = useMemo(
    () => transactionFormSchema(t, locale, categories),
    [t, locale, categories],
  );
  const { register, handleSubmit, control, formState, setError, trigger } = useForm({
    resolver: zodResolver(schema),
    defaultValues: initialValues,
    mode: 'onTouched',
    // The library focuses in a timer, also with `setFocus`. By then the user may be typing, and would
    // lose the focus to another field. `focusFirstError` does it at once.
    shouldFocusError: false,
  });
  const { errors } = formState;
  const focusFirstError = (found: typeof errors) => {
    const first = FIELDS.find(([, field]) => found[field]);
    if (first) found[first[1]]?.ref?.focus?.();
  };
  const kind = useWatch({ control, name: 'kind' });
  const currency = useWatch({ control, name: 'currency' });
  const kindField = register('kind');
  const amountField = register('amount');
  const currencyField = register('currency', {
    // Whether the amount has too many decimals depends on the currency.
    onChange: () => {
      if (errors.amount) void trigger('amount');
    },
  });
  const { field: categoryField } = useController({ control, name: 'categoryId' });
  const dateField = register('date');
  const noteField = register('note');
  const ofKind = categories.filter((candidate) => candidate.kind === kind);

  useEffect(() => {
    const messages = fieldErrorMessages(t, error);
    let shouldFocus = true;
    for (const [property, field] of FIELDS) {
      const message = messages[property];
      if (message) {
        setError(field, { type: 'server', message }, { shouldFocus });
        shouldFocus = false;
      }
    }
  }, [error, setError, t]);

  return (
    <form
      className="grid gap-4"
      noValidate
      onChange={onChange}
      onSubmit={(event) => {
        event.preventDefault();
        // A double click is faster than the button that gets disabled.
        if (!formState.isSubmitting) void handleSubmit(onSubmit, focusFirstError)(event);
      }}
    >
      <fieldset>
        <legend className="mb-1.5 text-sm font-medium">{t('transactions.kind')}</legend>
        <div className="inline-flex rounded-lg border p-0.5">
          {KINDS.map((option) => (
            <label
              key={option}
              className={cn(
                'relative rounded-md px-3 py-1 text-sm has-focus-visible:ring-3 has-focus-visible:ring-ring/50',
                kind === option && 'bg-primary text-primary-foreground',
              )}
            >
              {/* Transparent, but on top: it takes the clicks and keeps the keyboard behaviour. */}
              <input
                type="radio"
                value={option}
                className="absolute inset-0 cursor-pointer appearance-none opacity-0"
                {...kindField}
              />
              {t(`transactions.kinds.${option}`)}
            </label>
          ))}
        </div>
      </fieldset>
      <div className="grid items-start gap-4 sm:grid-cols-[1fr_10rem]">
        <Field
          label={t('transactions.amount')}
          hint={t('transactions.amountHint', {
            example: formatAmountInput(123456, currency, locale),
          })}
          error={errors.amount?.message}
        >
          {(props) => (
            <Input {...props} required inputMode="decimal" autoComplete="off" {...amountField} />
          )}
        </Field>
        <Field label={t('transactions.currency')} error={errors.currency?.message}>
          {(props) => (
            <NativeSelect {...props} {...currencyField}>
              {withCurrent(CURRENCIES, initialValues.currency).map((code) => (
                <option key={code} value={code}>
                  {code}
                </option>
              ))}
            </NativeSelect>
          )}
        </Field>
      </div>
      <div className="grid items-start gap-4 sm:grid-cols-2">
        <Field label={t('transactions.category')} error={errors.categoryId?.message}>
          {(props) => (
            <NativeSelect
              {...props}
              {...categoryField}
              required
              // A category of the other kind is remembered, in case the user switches back.
              value={ofKind.some(({ id }) => id === categoryField.value) ? categoryField.value : ''}
            >
              <option value="">{t('transactions.chooseCategory')}</option>
              {ofKind.map(({ id, name }) => (
                <option key={id} value={id}>
                  {name}
                </option>
              ))}
            </NativeSelect>
          )}
        </Field>
        <Field label={t('transactions.date')} error={errors.date?.message}>
          {(props) => <Input {...props} required type="date" {...dateField} />}
        </Field>
      </div>
      <Field
        label={t('transactions.note')}
        hint={t('transactions.noteHint', { max: NOTE_MAX_LENGTH })}
        error={errors.note?.message}
      >
        {(props) => <Textarea {...props} rows={2} maxLength={NOTE_MAX_LENGTH} {...noteField} />}
      </Field>
      {children}
    </form>
  );
}
