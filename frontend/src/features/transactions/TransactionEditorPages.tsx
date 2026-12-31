import { Trash2 } from 'lucide-react';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useLocation, useNavigate, useParams } from 'react-router';

import { useSettings, type Settings } from '@/api/account';
import { useCategories, type Category } from '@/api/categories';
import { errorMessage } from '@/api/error-messages';
import { ApiError } from '@/api/errors';
import {
  useCreateTransaction,
  useDeleteTransaction,
  useRestoreTransaction,
  useTransaction,
  useUpdateTransaction,
  type VersionedTransaction,
} from '@/api/transactions';
import { PageHeader } from '@/components/layout/PageHeader';
import { QueryStatus } from '@/components/QueryStatus';
import { useToast } from '@/components/Toast';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Button, buttonVariants } from '@/components/ui/button';
import { Card, CardContent } from '@/components/ui/card';
import { toIsoDate } from '@/lib/dates';
import { cn } from '@/lib/utils';

import { toFormValues } from './transaction-form';
import { TransactionForm } from './TransactionForm';

/** The list this page was opened from, with its filters; otherwise the whole list. */
function useList() {
  const state: unknown = useLocation().state;
  const search =
    typeof state === 'object' && state && 'listSearch' in state ? state.listSearch : undefined;
  return { pathname: '/transactions', search: typeof search === 'string' ? search : '' };
}

/** The mutation keeps its error, and the form shows it from there. */
const shownInTheForm = () => undefined;

function ErrorAlert({ error }: { error: unknown }) {
  const { t } = useTranslation();
  if (!error) return null;
  return (
    <Alert variant="destructive">
      <AlertDescription>{errorMessage(t, error)}</AlertDescription>
    </Alert>
  );
}

function CancelLink() {
  const { t } = useTranslation();
  return (
    <Link to={useList()} className={cn(buttonVariants({ variant: 'outline' }))}>
      {t('common.cancel')}
    </Link>
  );
}

/** Says that it worked, on the list. */
function useFinish() {
  const toast = useToast();
  const navigate = useNavigate();
  const list = useList();
  return (message: string, action?: { label: string; onClick: () => void }) => {
    toast({ message, takeFocus: true, ...(action ? { action } : {}) });
    void navigate(list);
  };
}

function CreateForm({
  settings,
  categories,
}: {
  settings: Settings;
  categories: readonly Category[];
}) {
  const { t } = useTranslation();
  const create = useCreateTransaction();
  const finish = useFinish();
  const [initialValues] = useState(() => ({
    kind: 'expense' as const,
    amount: '',
    currency: settings.baseCurrency,
    categoryId: '',
    date: toIsoDate(new Date()),
    note: '',
  }));
  return (
    <TransactionForm
      initialValues={initialValues}
      initialLocale={settings.locale}
      categories={categories}
      error={create.error}
      onChange={() => {
        // Not while it is being saved: resetting would lose track of the request.
        if (create.isError) create.reset();
      }}
      onSubmit={(draft) =>
        create.mutateAsync(draft).then(() => {
          finish(t('transactions.saved'));
        }, shownInTheForm)
      }
    >
      <ErrorAlert error={create.error} />
      <div className="flex flex-wrap gap-2">
        <Button type="submit" disabled={create.isPending}>
          {t('common.save')}
        </Button>
        <CancelLink />
      </div>
    </TransactionForm>
  );
}

function EditForm({
  loaded,
  settings,
  categories,
  onReload,
}: {
  loaded: VersionedTransaction;
  settings: Settings;
  categories: readonly Category[];
  onReload: () => void;
}) {
  const { t } = useTranslation();
  // The version whose values the form shows. A newer one would overwrite changes nobody saw.
  const [{ transaction, etag }] = useState(loaded);
  const { id } = transaction;
  const update = useUpdateTransaction();
  const remove = useDeleteTransaction();
  const restore = useRestoreTransaction();
  const toast = useToast();
  const finish = useFinish();

  // Runs when this page is long gone, so it can't use the callbacks of `mutate`.
  const undo = () => {
    restore.mutateAsync(id).then(
      () => {
        toast({ message: t('transactions.restored') });
      },
      (failure: unknown) => {
        toast({ message: errorMessage(t, failure), action: undoAction });
      },
    );
  };
  const undoAction = { label: t('common.undo'), onClick: undo };

  const error = update.error ?? remove.error;
  const isPending = update.isPending || remove.isPending;
  const forgetErrors = () => {
    if (update.isError) update.reset();
    if (remove.isError) remove.reset();
  };

  return (
    <TransactionForm
      initialValues={toFormValues(transaction, settings.locale)}
      initialLocale={settings.locale}
      categories={categories}
      error={error}
      onChange={forgetErrors}
      onSubmit={(draft) => {
        forgetErrors();
        return update.mutateAsync({ id, etag, draft }).then(() => {
          finish(t('transactions.saved'));
        }, shownInTheForm);
      }}
    >
      <ErrorAlert error={error} />
      <div className="flex flex-wrap gap-2">
        {error instanceof ApiError && error.code === 'precondition-failed' ? (
          <Button type="button" onClick={onReload}>
            {t('common.reload')}
          </Button>
        ) : (
          <Button type="submit" disabled={isPending}>
            {t('common.save')}
          </Button>
        )}
        <CancelLink />
        <Button
          type="button"
          variant="destructive"
          className="ml-auto"
          disabled={isPending}
          onClick={() => {
            forgetErrors();
            remove.mutate(
              { id, etag },
              {
                onSuccess: () => {
                  finish(t('transactions.deleted'), undoAction);
                },
              },
            );
          }}
        >
          <Trash2 aria-hidden /> {t('common.delete')}
        </Button>
      </div>
    </TransactionForm>
  );
}

export function NewTransactionPage() {
  const { t } = useTranslation();
  const settings = useSettings();
  const categories = useCategories();
  return (
    <>
      <PageHeader title={t('pages.newTransaction')} />
      {settings.data && categories.data ? (
        <Card className="max-w-2xl">
          <CardContent>
            <CreateForm settings={settings.data.settings} categories={categories.data} />
          </CardContent>
        </Card>
      ) : (
        <QueryStatus query={settings.data ? categories : settings} />
      )}
    </>
  );
}

function EditTransaction({ id }: { id: string }) {
  const settings = useSettings();
  const categories = useCategories();
  const transaction = useTransaction(id);
  const [reloads, setReloads] = useState(0);
  if (!settings.data) return <QueryStatus query={settings} />;
  if (!categories.data) return <QueryStatus query={categories} />;
  // An error with data: reloading failed, for example because it was deleted elsewhere.
  if (!transaction.data || transaction.isError) return <QueryStatus query={transaction} />;
  return (
    <Card className="max-w-2xl">
      <CardContent>
        <EditForm
          key={reloads} // starts over without the user's changes
          loaded={transaction.data}
          settings={settings.data.settings}
          categories={categories.data}
          onReload={() =>
            void transaction.refetch().then(() => {
              setReloads(reloads + 1);
            })
          }
        />
      </CardContent>
    </Card>
  );
}

export function EditTransactionPage() {
  const { t } = useTranslation();
  const { id = '' } = useParams();
  return (
    <>
      <PageHeader title={t('pages.editTransaction')} />
      <EditTransaction key={id} id={id} />
    </>
  );
}
