import {
  createColumnHelper,
  rowSortingFeature,
  tableFeatures,
  useTable,
  type SortingState,
} from '@tanstack/react-table';
import { ArrowDown, ArrowUp, ArrowUpDown } from 'lucide-react';
import { useCallback, useMemo } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useLocation } from 'react-router';

import type { Category } from '@/api/categories';
import type { Transaction, TransactionSort } from '@/api/transactions';
import { CategoryIcon } from '@/components/CategoryIcon';
import { formatDate } from '@/lib/dates';
import { formatAmount } from '@/lib/money';
import { cn } from '@/lib/utils';

import { SORTS } from './list-params';

/** A transaction with its category, which is unknown for a moment when it was created elsewhere. */
export interface Row extends Transaction {
  category: Category | undefined;
}

const signedAmount = ({ kind, amountMinor, currency }: Transaction, locale: string) =>
  formatAmount(kind === 'expense' ? -amountMinor : amountMinor, currency, locale, {
    signDisplay: 'always',
  });

/** Remembers the filters, so that the editor can lead back to the same list. */
function useEditorLink() {
  const { pathname, search } = useLocation();
  // The dashboard's address isn't about the list, although both have a `period`.
  const listSearch = pathname === '/' ? '' : search;
  return useCallback(
    ({ id }: Transaction) => ({ to: `/transactions/${id}`, state: { listSearch } }),
    [listSearch],
  );
}

/** For small screens and the dashboard. */
export function TransactionCards({ rows, label }: { rows: readonly Row[]; label: string }) {
  const { t, i18n } = useTranslation();
  const linkTo = useEditorLink();
  return (
    <ul aria-label={label} className="grid gap-1">
      {rows.map((row) => (
        <li key={row.id} className="min-w-0">
          <Link
            {...linkTo(row)}
            className="flex items-center gap-3 rounded-md border bg-card p-2 text-sm outline-none hover:bg-muted focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-ring/50"
          >
            {row.category && <CategoryIcon icon={row.category.icon} color={row.category.color} />}
            <div className="min-w-0 flex-1">
              <div className="font-medium break-words">
                {row.category?.name ?? t('transactions.unknownCategory')}
              </div>
              {row.note && <div className="truncate text-muted-foreground">{row.note}</div>}
            </div>
            <div className="text-right">
              <div className="font-medium tabular-nums">{signedAmount(row, i18n.language)}</div>
              <div className="text-muted-foreground">{formatDate(row.date, i18n.language)}</div>
            </div>
          </Link>
        </li>
      ))}
    </ul>
  );
}

const features = tableFeatures({ rowSortingFeature });
const column = createColumnHelper<typeof features, Row>();

const WIDTHS: Record<string, string> = {
  date: 'w-32',
  category: 'w-1/4',
  kind: 'w-24',
  amount: 'w-40 text-right',
};
const ARIA_SORT = { asc: 'ascending', desc: 'descending' } as const;
const SORT_ICONS = { asc: ArrowUp, desc: ArrowDown } as const;

/** For large screens. The server sorts, because the browser has only one page (`manualSorting`). */
export function TransactionTable({
  rows,
  sort,
  onSort,
}: {
  rows: readonly Row[];
  sort: TransactionSort;
  onSort: (sort: TransactionSort) => void;
}) {
  const { t, i18n } = useTranslation();
  const locale = i18n.language;
  const linkTo = useEditorLink();

  // The ids of the sortable columns are the sort keys of the API.
  const columns = useMemo(
    () =>
      column.columns([
        column.accessor('date', {
          header: () => t('transactions.date'),
          cell: ({ getValue }) => formatDate(getValue(), locale),
        }),
        column.accessor('category', {
          header: () => t('transactions.category'),
          cell: ({ row: { original } }) => (
            <span className="flex items-center gap-2">
              {original.category && (
                <CategoryIcon icon={original.category.icon} color={original.category.color} />
              )}
              {/* The link covers its whole row, like a card. */}
              <Link
                {...linkTo(original)}
                className="min-w-0 font-medium break-words outline-none after:absolute after:inset-0 after:rounded-md focus-visible:after:ring-3 focus-visible:after:ring-ring/50 focus-visible:after:ring-inset"
              >
                {original.category?.name ?? t('transactions.unknownCategory')}
              </Link>
            </span>
          ),
        }),
        column.accessor('note', {
          header: () => t('transactions.note'),
          enableSorting: false,
          cell: ({ getValue }) => <div className="truncate">{getValue()}</div>,
        }),
        column.accessor('kind', {
          header: () => t('transactions.kind'),
          cell: ({ getValue }) => t(`transactions.kinds.${getValue()}`),
        }),
        column.accessor('amountMinor', {
          id: 'amount',
          header: () => t('transactions.amount'),
          cell: ({ row }) => (
            <span className="font-medium tabular-nums">{signedAmount(row.original, locale)}</span>
          ),
        }),
      ]),
    [t, locale, linkTo],
  );
  const sorting = useMemo<SortingState>(() => {
    const [id = '', direction] = sort.split(',');
    return [{ id, desc: direction === 'desc' }];
  }, [sort]);

  const table = useTable({
    features,
    columns,
    data: rows,
    getRowId: ({ id }) => id,
    manualSorting: true,
    enableSortingRemoval: false,
    sortDescFirst: false,
    state: { sorting },
    onSortingChange: (updater) => {
      const [first] = typeof updater === 'function' ? updater(sorting) : updater;
      const next = SORTS.find(
        (key) => key === `${first?.id ?? ''},${first?.desc ? 'desc' : 'asc'}`,
      );
      if (next) onSort(next);
    },
  });

  return (
    <table aria-label={t('nav.transactions')} className="w-full table-fixed text-sm">
      <thead>
        {table.getHeaderGroups().map((group) => (
          <tr key={group.id} className="border-b text-left">
            {group.headers.map((header) => {
              const sorted = header.column.getIsSorted();
              const Icon = sorted ? SORT_ICONS[sorted] : ArrowUpDown;
              return (
                <th
                  key={header.id}
                  scope="col"
                  className={cn('h-10 px-2 font-medium', WIDTHS[header.column.id])}
                  {...(sorted ? { 'aria-sort': ARIA_SORT[sorted] } : {})}
                >
                  {header.column.getCanSort() ? (
                    <button
                      type="button"
                      className="inline-flex min-h-6 items-center gap-1 rounded outline-none hover:underline focus-visible:ring-3 focus-visible:ring-ring/50"
                      onClick={header.column.getToggleSortingHandler()}
                    >
                      <table.FlexRender header={header} />
                      <Icon aria-hidden className={cn('size-3.5', !sorted && 'opacity-50')} />
                    </button>
                  ) : (
                    <table.FlexRender header={header} />
                  )}
                </th>
              );
            })}
          </tr>
        ))}
      </thead>
      <tbody>
        {table.getRowModel().rows.map((row) => (
          <tr key={row.id} className="relative border-b last:border-0 hover:bg-muted">
            {row.getAllCells().map((cell) => (
              <td key={cell.id} className={cn('p-2', WIDTHS[cell.column.id])}>
                <table.FlexRender cell={cell} />
              </td>
            ))}
          </tr>
        ))}
      </tbody>
    </table>
  );
}
