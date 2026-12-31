import { X } from 'lucide-react';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';

import type { Category, Kind } from '@/api/categories';
import { Field, NativeSelect } from '@/components/form/Field';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { rangeProblem } from '@/lib/dates';

import { PERIODS, type ListParams, type Period } from './list-params';

type Dates = Pick<ListParams, 'dateFrom' | 'dateTo'>;

/**
 * Two dates that are applied only when they make sense together. While someone types the year 2026,
 * the browser reports the years 2, 20 and 202.
 */
function CustomDates({ dateFrom, dateTo, onChange }: Dates & { onChange: (dates: Dates) => void }) {
  const { t } = useTranslation();
  const [typed, setTyped] = useState({ dateFrom: dateFrom ?? '', dateTo: dateTo ?? '' });
  const isUnfinished = (date: string) => date !== '' && date < '1000';
  const problemOf = (dates: typeof typed) =>
    dates.dateFrom && dates.dateTo && !Object.values(dates).some(isUnfinished)
      ? rangeProblem(dates)
      : undefined;
  const change = (patch: Partial<typeof typed>) => {
    const next = { ...typed, ...patch };
    setTyped(next);
    if (problemOf(next) || Object.values(next).some(isUnfinished)) return;
    onChange({ dateFrom: next.dateFrom || undefined, dateTo: next.dateTo || undefined });
  };
  const problem = problemOf(typed);
  return (
    <>
      <Field label={t('transactions.filters.from')}>
        {(control) => (
          <Input
            {...control}
            type="date"
            value={typed.dateFrom}
            onChange={({ target }) => {
              change({ dateFrom: target.value });
            }}
          />
        )}
      </Field>
      <Field
        label={t('transactions.filters.to')}
        error={problem && t(`transactions.filters.errors.${problem}`)}
      >
        {(control) => (
          <Input
            {...control}
            type="date"
            value={typed.dateTo}
            onChange={({ target }) => {
              change({ dateTo: target.value });
            }}
          />
        )}
      </Field>
    </>
  );
}

export function FilterBar({
  params,
  categories,
  text,
  onTextChange,
  onChange,
  onReset,
}: {
  params: ListParams;
  categories: readonly Category[];
  text: string;
  onTextChange: (text: string) => void;
  onChange: (patch: Partial<ListParams>) => void;
  onReset: () => void;
}) {
  const { t } = useTranslation();
  const { kind, categoryIds, period } = params;
  const ofKind = (wanted: Kind | undefined) =>
    categories.filter((category) => !wanted || category.kind === wanted);
  return (
    <section
      aria-label={t('transactions.filters.title')}
      className="mb-4 grid gap-2 rounded-lg border p-3"
    >
      <div className="grid gap-x-3 sm:grid-cols-2 lg:grid-cols-3">
        <Field label={t('transactions.filters.text')} className="sm:col-span-2 lg:col-span-1">
          {(control) => (
            <Input
              {...control}
              type="search"
              autoComplete="off"
              maxLength={500}
              value={text}
              onChange={({ target }) => {
                onTextChange(target.value);
              }}
            />
          )}
        </Field>
        <Field label={t('transactions.kind')}>
          {(control) => (
            <NativeSelect
              {...control}
              value={kind ?? ''}
              onChange={({ target }) => {
                const next = target.value === '' ? undefined : (target.value as Kind);
                const possible = new Set(ofKind(next).map(({ id }) => id));
                onChange({ kind: next, categoryIds: categoryIds.filter((id) => possible.has(id)) });
              }}
            >
              <option value="">{t('transactions.filters.allKinds')}</option>
              <option value="expense">{t('transactions.kinds.expense')}</option>
              <option value="income">{t('transactions.kinds.income')}</option>
            </NativeSelect>
          )}
        </Field>
        <Field label={t('transactions.filters.period')}>
          {(control) => (
            <NativeSelect
              {...control}
              value={period ?? ''}
              onChange={({ target }) => {
                onChange({
                  period: target.value === '' ? undefined : (target.value as Period),
                  dateFrom: undefined,
                  dateTo: undefined,
                });
              }}
            >
              <option value="">{t('transactions.filters.allTime')}</option>
              {PERIODS.map((option) => (
                <option key={option} value={option}>
                  {t(`periods.${option}`)}
                </option>
              ))}
            </NativeSelect>
          )}
        </Field>
        {period === 'custom' && (
          <CustomDates dateFrom={params.dateFrom} dateTo={params.dateTo} onChange={onChange} />
        )}
      </div>
      <details>
        <summary className="w-fit cursor-pointer rounded text-sm font-medium outline-none focus-visible:ring-3 focus-visible:ring-ring/50">
          {t('transactions.filters.categories', { count: categoryIds.length })}
        </summary>
        <fieldset className="mt-2 flex flex-wrap gap-x-4 gap-y-1">
          <legend className="sr-only">{t('transactions.filters.categoriesLegend')}</legend>
          {ofKind(kind).map((category) => (
            <label key={category.id} className="flex min-h-6 min-w-0 items-center gap-1.5 text-sm">
              <input
                type="checkbox"
                className="size-4 shrink-0 accent-primary"
                checked={categoryIds.includes(category.id)}
                onChange={({ target }) => {
                  onChange({
                    categoryIds: target.checked
                      ? [...categoryIds, category.id]
                      : categoryIds.filter((id) => id !== category.id),
                  });
                }}
              />
              <span className="min-w-0 break-words">
                {category.name} {/* An income and an expense category can have the same name. */}
                {!kind && (
                  <span className="text-muted-foreground">
                    ({t(`transactions.kinds.${category.kind}`)})
                  </span>
                )}
              </span>
            </label>
          ))}
        </fieldset>
      </details>
      <div>
        <Button type="button" variant="ghost" size="sm" onClick={onReset}>
          <X aria-hidden /> {t('transactions.filters.reset')}
        </Button>
      </div>
    </section>
  );
}
