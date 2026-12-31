import { Plus } from 'lucide-react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';

import { useCategories, type Category } from '@/api/categories';
import { useLatestTransactions, type Transaction } from '@/api/transactions';
import { CategoryIcon } from '@/components/CategoryIcon';
import { PageHeader } from '@/components/layout/PageHeader';
import { QueryStatus } from '@/components/QueryStatus';
import { buttonVariants } from '@/components/ui/button';
import { formatDate } from '@/lib/dates';
import { formatAmount } from '@/lib/money';
import { cn } from '@/lib/utils';

function TransactionRow({
  transaction: { id, kind, amountMinor, currency, date, note },
  category,
}: {
  transaction: Transaction;
  /** Unknown for a moment when it was created elsewhere. */
  category: Category | undefined;
}) {
  const { t, i18n } = useTranslation();
  return (
    <li className="min-w-0">
      <Link
        to={`/transactions/${id}`}
        className="flex items-center gap-3 rounded-md border bg-card p-2 text-sm outline-none hover:bg-muted focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-ring/50"
      >
        {category && <CategoryIcon icon={category.icon} color={category.color} />}
        <div className="min-w-0 flex-1">
          <div className="font-medium break-words">
            {category?.name ?? t('transactions.unknownCategory')}
          </div>
          {note && <div className="truncate text-muted-foreground">{note}</div>}
        </div>
        <div className="text-right">
          <div className="font-medium tabular-nums">
            {formatAmount(
              kind === 'expense' ? -amountMinor : amountMinor,
              currency,
              i18n.language,
              {
                signDisplay: 'always',
              },
            )}
          </div>
          <div className="text-muted-foreground">{formatDate(date, i18n.language)}</div>
        </div>
      </Link>
    </li>
  );
}

/** The latest transactions. Sorting, filters and pages come in Step 2.4. */
export function TransactionsPage() {
  const { t } = useTranslation();
  const transactions = useLatestTransactions();
  const categories = useCategories();
  const page = transactions.data;
  return (
    <>
      <PageHeader
        title={t('nav.transactions')}
        actions={
          <Link to="/transactions/new" className={cn(buttonVariants())}>
            <Plus aria-hidden /> {t('pages.newTransaction')}
          </Link>
        }
      />
      {!page || !categories.data ? (
        <QueryStatus query={page ? categories : transactions} />
      ) : page.items.length === 0 ? (
        <p className="text-muted-foreground">{t('transactions.empty')}</p>
      ) : (
        <>
          <ul aria-label={t('nav.transactions')} className="grid gap-1">
            {page.items.map((transaction) => (
              <TransactionRow
                key={transaction.id}
                transaction={transaction}
                category={categories.data.find(({ id }) => id === transaction.categoryId)}
              />
            ))}
          </ul>
          {page.totalItems > page.items.length && (
            <p className="mt-4 text-sm text-muted-foreground">
              {t('transactions.latestOf', { shown: page.items.length, total: page.totalItems })}
            </p>
          )}
        </>
      )}
    </>
  );
}
