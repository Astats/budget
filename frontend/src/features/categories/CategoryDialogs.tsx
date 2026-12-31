import { useState, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';

import {
  useCategory,
  useCreateCategory,
  useDeleteCategory,
  useUpdateCategory,
  type Category,
  type CategoryDraft,
  type Kind,
} from '@/api/categories';
import { errorMessage } from '@/api/error-messages';
import { ApiError } from '@/api/errors';
import { Dialog } from '@/components/Dialog';
import { Field, NativeSelect } from '@/components/form/Field';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';

import { CategoryForm } from './CategoryForm';

interface DialogProps {
  /** Called with a message for the user when the change is stored. */
  onDone: (message: string) => void;
  onClose: () => void;
}

const NEW_CATEGORY: CategoryDraft = { name: '', color: '#0f766e', icon: 'tag' };

function hasCode(error: unknown, code: string): boolean {
  return error instanceof ApiError && error.code === code;
}

/** Error message, the dialog's main button and "Cancel". */
function Footer({
  error,
  onClose,
  children,
}: {
  error: unknown;
  onClose: () => void;
  children: ReactNode;
}) {
  const { t } = useTranslation();
  return (
    <>
      {Boolean(error) && (
        <Alert variant="destructive">
          <AlertDescription>{errorMessage(t, error)}</AlertDescription>
        </Alert>
      )}
      <div className="flex flex-wrap gap-2">
        {children}
        <Button type="button" variant="outline" onClick={onClose}>
          {t('common.cancel')}
        </Button>
      </div>
    </>
  );
}

export function CreateDialog({ kind, onDone, onClose }: DialogProps & { kind: Kind }) {
  const { t } = useTranslation();
  const create = useCreateCategory();
  return (
    <Dialog title={t(`categories.new.${kind}`)} onClose={onClose}>
      <CategoryForm
        current={NEW_CATEGORY}
        error={create.error}
        onChange={create.reset}
        onSubmit={(draft) => {
          create.mutate(
            { ...draft, kind },
            {
              onSuccess: () => {
                onDone(t('categories.created', { name: draft.name }));
              },
            },
          );
        }}
      >
        <Footer error={create.error} onClose={onClose}>
          <Button type="submit" disabled={create.isPending}>
            {t('categories.create')}
          </Button>
        </Footer>
      </CategoryForm>
    </Dialog>
  );
}

/** `category` comes from the list and is shown until the current version arrives. */
export function EditDialog({ category, onDone, onClose }: DialogProps & { category: Category }) {
  const { t } = useTranslation();
  const { data, error: loadError, isFetching, refetch } = useCategory(category.id);
  const update = useUpdateCategory();
  const [reloads, setReloads] = useState(0);

  const error = update.error ?? loadError;
  return (
    <Dialog title={t('categories.editTitle', { name: category.name })} onClose={onClose}>
      <CategoryForm
        key={reloads} // starts over without the user's changes
        current={data?.category ?? category}
        error={error}
        onChange={update.reset}
        onSubmit={(draft) => {
          if (!data) return;
          update.mutate(
            { id: category.id, etag: data.etag, draft },
            {
              onSuccess: () => {
                onDone(t('categories.updated', { name: draft.name }));
              },
            },
          );
        }}
      >
        <Footer error={error} onClose={onClose}>
          {hasCode(error, 'precondition-failed') ? (
            <Button
              type="button"
              disabled={isFetching}
              onClick={() =>
                void refetch().then(() => {
                  update.reset();
                  setReloads(reloads + 1);
                })
              }
            >
              {t('common.reload')}
            </Button>
          ) : (
            <Button type="submit" disabled={!data || update.isPending}>
              {t('common.save')}
            </Button>
          )}
        </Footer>
      </CategoryForm>
    </Dialog>
  );
}

/** Only the server knows whether transactions use the category. If so, it asks where to move them. */
export function DeleteDialog({
  category,
  others,
  onDone,
  onClose,
}: DialogProps & {
  category: Category;
  /** The other categories of this kind. */
  others: readonly Category[];
}) {
  const { t } = useTranslation();
  const { data, error: loadError, isFetching, refetch } = useCategory(category.id);
  const remove = useDeleteCategory();
  const [inUse, setInUse] = useState(false);
  const [chosen, setChosen] = useState('');

  const name = data?.category.name ?? category.name;
  // The chosen one may have been deleted elsewhere in the meantime.
  const target = others.find(({ id }) => id === chosen) ?? others[0];
  const error = hasCode(remove.error, 'category-in-use') ? null : (remove.error ?? loadError);

  const submit = (reassignTo?: Category) => {
    if (!data) return;
    remove.mutate(
      { id: category.id, etag: data.etag, ...(reassignTo ? { reassignTo: reassignTo.id } : {}) },
      {
        onSuccess: (count) => {
          onDone(
            reassignTo
              ? t('categories.deletedAndMoved', { name, target: reassignTo.name, count })
              : t('categories.deleted', { name }),
          );
        },
        onError: (failure) => {
          if (hasCode(failure, 'category-in-use')) setInUse(true);
        },
      },
    );
  };

  return (
    <Dialog title={t('categories.deleteTitle', { name })} onClose={onClose}>
      <div className="grid gap-4 text-sm">
        <p role="status">
          {!inUse
            ? t('categories.deleteText')
            : target
              ? t('categories.inUse')
              : t('categories.inUseNoTarget')}
        </p>
        {inUse && target && (
          <Field label={t('categories.reassignTo')}>
            {(control) => (
              <NativeSelect
                {...control}
                value={target.id}
                onChange={(event) => {
                  setChosen(event.target.value);
                }}
              >
                {others.map((other) => (
                  <option key={other.id} value={other.id}>
                    {other.name}
                  </option>
                ))}
              </NativeSelect>
            )}
          </Field>
        )}
        <Footer error={error} onClose={onClose}>
          {hasCode(error, 'precondition-failed') ? (
            <Button
              type="button"
              disabled={isFetching}
              onClick={() => void refetch().then(remove.reset)}
            >
              {t('common.reload')}
            </Button>
          ) : (
            (!inUse || target) && (
              <Button
                type="button"
                variant="destructive"
                disabled={!data || remove.isPending}
                onClick={() => {
                  submit(inUse ? target : undefined);
                }}
              >
                {inUse ? t('categories.reassignAndDelete') : t('common.delete')}
              </Button>
            )
          )}
        </Footer>
      </div>
    </Dialog>
  );
}
