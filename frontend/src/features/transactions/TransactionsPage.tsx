import { ChevronLeft, ChevronRight, Plus } from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useSearchParams } from 'react-router';

import { useCategories } from '@/api/categories';
import { useTransactionPage, type TransactionSort } from '@/api/transactions';
import { NativeSelect } from '@/components/form/Field';
import { PageHeader } from '@/components/layout/PageHeader';
import { QueryStatus } from '@/components/QueryStatus';
import { Button, buttonVariants } from '@/components/ui/button';
import { useDebouncedValue } from '@/hooks/useDebouncedValue';
import { ExportButton } from '@/features/import-export/ExportButton';
import { useMediaQuery } from '@/hooks/useMediaQuery';
import { toIsoDate } from '@/lib/dates';
import { cn } from '@/lib/utils';

import { FilterBar } from './FilterBar';
import {
  DEFAULT_PARAMS,
  hasFilters,
  PAGE_SIZES,
  parseListParams,
  SORTS,
  toQuery,
  toSearchParams,
  type ListParams,
} from './list-params';
import { TransactionCards, TransactionTable } from './TransactionRows';

const SEARCH_DELAY_MS = 300;

function Pagination({
  page,
  pages,
  size,
  onChange,
}: {
  page: number;
  pages: number;
  size: number;
  onChange: (patch: Partial<ListParams>) => void;
}) {
  const { t } = useTranslation();
  const button = (label: string, target: number, content: React.ReactNode) => {
    const isPossible = target >= 1 && target <= pages;
    return (
      <Button
        type="button"
        variant="outline"
        // Not `disabled`: on the last page, the button just pressed would lose the focus.
        aria-disabled={!isPossible}
        aria-label={label}
        className="aria-disabled:pointer-events-none aria-disabled:opacity-50"
        onClick={() => {
          if (isPossible) onChange({ page: target });
        }}
      >
        {content}
      </Button>
    );
  };
  return (
    <nav
      aria-label={t('transactions.pages.title')}
      className="mt-4 flex flex-wrap items-center gap-2"
    >
      {button(
        t('transactions.pages.previous'),
        page - 1,
        <>
          <ChevronLeft aria-hidden /> {t('transactions.pages.previousShort')}
        </>,
      )}
      <span className="text-sm">{t('transactions.pages.position', { page, pages })}</span>
      {button(
        t('transactions.pages.next'),
        page + 1,
        <>
          {t('transactions.pages.nextShort')} <ChevronRight aria-hidden />
        </>,
      )}
      <NativeSelect
        aria-label={t('transactions.pages.size')}
        className="ml-auto w-auto"
        value={size}
        onChange={({ target }) => {
          onChange({ size: PAGE_SIZES[target.selectedIndex] ?? size, page: 1 });
        }}
      >
        {PAGE_SIZES.map((option) => (
          <option key={option} value={option}>
            {t('transactions.pages.perPage', { count: option })}
          </option>
        ))}
      </NativeSelect>
    </nav>
  );
}

export function TransactionsPage() {
  const { t } = useTranslation();
  const wide = useMediaQuery('(min-width: 48rem)');
  const [searchParams, setSearchParams] = useSearchParams();
  const params = useMemo(() => parseListParams(searchParams), [searchParams]);
  // Only here, never in the address (SEC-W04). Leaving the page or reloading it forgets the text.
  const [text, setText] = useState('');
  const settledText = useDebouncedValue(text.trim(), SEARCH_DELAY_MS);
  const searchText = text.trim() && settledText;
  const today = toIsoDate(new Date());
  const query = useMemo(() => toQuery(params, searchText, today), [params, searchText, today]);
  const transactions = useTransactionPage(query);
  const categories = useCategories();

  const show = (next: ListParams) => {
    // At once (`flushSync`): the next click must build on this address, not on the one before.
    setSearchParams(toSearchParams(next), { replace: true, flushSync: true });
  };
  /** Another selection starts at its first page. */
  const change = (patch: Partial<ListParams>) => {
    show({ ...params, page: 1, ...patch });
  };

  const total = transactions.data?.totalItems ?? 0;
  const pages = Math.max(1, Math.ceil(total / params.size));
  // The last transaction of the last page was deleted, or the address is old.
  const isAfterLastPage =
    transactions.isSuccess && !transactions.isPlaceholderData && params.page > pages;
  useEffect(() => {
    if (isAfterLastPage) {
      setSearchParams(toSearchParams({ ...params, page: pages }), { replace: true });
    }
  }, [isAfterLastPage, params, pages, setSearchParams]);

  const rows = useMemo(
    () =>
      transactions.data?.items.map((transaction) => ({
        ...transaction,
        category: categories.data?.find(({ id }) => id === transaction.categoryId),
      })),
    [transactions.data, categories.data],
  );

  const list = () => {
    if (!rows || !categories.data) return <QueryStatus query={rows ? categories : transactions} />;
    /** About the rows shown, which can still be those of the last address. */
    const summary = () => {
      const { page, size } = transactions.data ?? { page: 0, size: 0 };
      if (total > 0) {
        const last = Math.min(total, (page + 1) * size);
        return t('transactions.shown', { first: page * size + 1, last, total });
      }
      if (transactions.isPlaceholderData) return t('app.loading');
      const isFiltered = hasFilters(params) || searchText !== '';
      return t(isFiltered ? 'transactions.noMatches' : 'transactions.empty');
    };
    return (
      <div aria-busy={transactions.isPlaceholderData}>
        <p role="status" className="mb-2 text-sm text-muted-foreground">
          {summary()}
        </p>
        {total > 0 && (
          <>
            {wide ? (
              <TransactionTable
                rows={rows}
                sort={params.sort}
                onSort={(sort) => {
                  change({ sort });
                }}
              />
            ) : (
              <TransactionCards rows={rows} label={t('nav.transactions')} />
            )}
            <Pagination page={params.page} pages={pages} size={params.size} onChange={change} />
          </>
        )}
      </div>
    );
  };

  return (
    <>
      <PageHeader
        title={t('nav.transactions')}
        actions={
          <>
            <ExportButton
              filter={query.filter}
              label={t('importExport.exportView')}
              variant="outline"
            />
            <Link to="/transactions/new" className={cn(buttonVariants())}>
              <Plus aria-hidden /> {t('pages.newTransaction')}
            </Link>
          </>
        }
      />
      <FilterBar
        params={params}
        categories={categories.data ?? []}
        text={text}
        onTextChange={(next) => {
          setText(next);
          if (params.page !== 1) change({});
        }}
        onChange={change}
        onReset={() => {
          setText('');
          show({ ...DEFAULT_PARAMS, sort: params.sort, size: params.size });
        }}
      />
      {/* The table has its column headers for this. */}
      {!wide && (
        <NativeSelect
          aria-label={t('transactions.sortBy')}
          className="mb-3"
          value={params.sort}
          onChange={({ target }) => {
            change({ sort: target.value as TransactionSort });
          }}
        >
          {SORTS.map((sort) => (
            <option key={sort} value={sort}>
              {t(`transactions.sorts.${sort}`)}
            </option>
          ))}
        </NativeSelect>
      )}
      {list()}
    </>
  );
}
