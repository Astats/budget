import { ArrowDown, ArrowUp, Pencil, Plus, Trash2, Undo2, type LucideIcon } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';

import {
  useCategories,
  useDeletedCategories,
  useReorderCategories,
  useRestoreCategory,
  type Category,
  type Kind,
} from '@/api/categories';
import { errorMessage } from '@/api/error-messages';
import { CategoryIcon } from '@/components/CategoryIcon';
import { PageHeader } from '@/components/layout/PageHeader';
import { QueryStatus } from '@/components/QueryStatus';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Card, CardAction, CardContent, CardHeader, CardTitle } from '@/components/ui/card';

import { CreateDialog, DeleteDialog, EditDialog } from './CategoryDialogs';

const KINDS: readonly Kind[] = ['expense', 'income'];

type OpenDialog =
  | { type: 'create'; kind: Kind }
  | { type: 'edit'; category: Category }
  | { type: 'delete'; category: Category };

function RowButton({
  icon: Icon,
  label,
  disabled = false,
  onClick,
}: {
  icon: LucideIcon;
  label: string;
  disabled?: boolean;
  onClick: () => void;
}) {
  return (
    <Button
      type="button"
      size="icon-sm"
      variant="ghost"
      aria-label={label}
      // Not `disabled`: "move up" would lose the keyboard focus when the category reaches the top.
      aria-disabled={disabled}
      className="aria-disabled:cursor-default aria-disabled:opacity-50"
      onClick={() => {
        if (!disabled) onClick();
      }}
    >
      <Icon aria-hidden />
    </Button>
  );
}

function KindCard({
  kind,
  categories,
  onOpen,
  onMove,
}: {
  kind: Kind;
  categories: readonly Category[];
  onOpen: (dialog: OpenDialog) => void;
  onMove: (index: number, step: -1 | 1) => void;
}) {
  const { t } = useTranslation();
  const heading = t(`categories.heading.${kind}`);
  return (
    <Card>
      <CardHeader>
        <CardTitle>
          <h2>{heading}</h2>
        </CardTitle>
        <CardAction>
          <Button
            type="button"
            size="sm"
            variant="outline"
            onClick={() => {
              onOpen({ type: 'create', kind });
            }}
          >
            <Plus aria-hidden /> {t(`categories.new.${kind}`)}
          </Button>
        </CardAction>
      </CardHeader>
      <CardContent>
        {categories.length === 0 ? (
          <p className="text-muted-foreground">{t('categories.empty')}</p>
        ) : (
          <ul aria-label={heading} className="grid gap-1">
            {categories.map((category, index) => {
              const { id, name, icon, color } = category;
              return (
                <li key={id} className="flex items-center gap-1 rounded-md border p-2">
                  <CategoryIcon icon={icon} color={color} />
                  <span className="mx-1 min-w-0 flex-1 break-words">{name}</span>
                  <RowButton
                    icon={ArrowUp}
                    label={t('categories.moveUp', { name })}
                    disabled={index === 0}
                    onClick={() => {
                      onMove(index, -1);
                    }}
                  />
                  <RowButton
                    icon={ArrowDown}
                    label={t('categories.moveDown', { name })}
                    disabled={index === categories.length - 1}
                    onClick={() => {
                      onMove(index, 1);
                    }}
                  />
                  <RowButton
                    icon={Pencil}
                    label={t('categories.edit', { name })}
                    onClick={() => {
                      onOpen({ type: 'edit', category });
                    }}
                  />
                  <RowButton
                    icon={Trash2}
                    label={t('categories.delete', { name })}
                    onClick={() => {
                      onOpen({ type: 'delete', category });
                    }}
                  />
                </li>
              );
            })}
          </ul>
        )}
      </CardContent>
    </Card>
  );
}

/** Loaded only when opened: most visits don't need it. */
function DeletedCategories({ onRestored }: { onRestored: (message: string) => void }) {
  const { t } = useTranslation();
  const [open, setOpen] = useState(false);
  const deleted = useDeletedCategories(open);
  const restore = useRestoreCategory();
  return (
    <details
      className="mt-4 rounded-xl bg-card p-4 text-sm ring-1 ring-foreground/10"
      onToggle={(event) => {
        setOpen(event.currentTarget.open);
      }}
    >
      <summary className="cursor-pointer font-medium">{t('categories.deletedHeading')}</summary>
      <div className="mt-4 grid gap-4">
        {restore.isError && (
          <Alert variant="destructive">
            <AlertDescription>{errorMessage(t, restore.error)}</AlertDescription>
          </Alert>
        )}
        {!deleted.data ? (
          <QueryStatus query={deleted} />
        ) : deleted.data.length === 0 ? (
          <p className="text-muted-foreground">{t('categories.noneDeleted')}</p>
        ) : (
          <ul aria-label={t('categories.deletedHeading')} className="grid gap-1">
            {deleted.data.map((category) => (
              <li key={category.id} className="flex items-center gap-2 rounded-md border p-2">
                <CategoryIcon icon={category.icon} color={category.color} />
                <span className="min-w-0 flex-1 break-words">{category.name}</span>
                <span className="text-muted-foreground">
                  {t(`categories.kinds.${category.kind}`)}
                </span>
                <Button
                  type="button"
                  size="sm"
                  variant="outline"
                  aria-label={t('categories.restoreLabel', { name: category.name })}
                  disabled={restore.isPending}
                  onClick={() => {
                    restore.mutate(category, {
                      onSuccess: () => {
                        onRestored(t('categories.restored', { name: category.name }));
                      },
                    });
                  }}
                >
                  <Undo2 aria-hidden /> {t('categories.restore')}
                </Button>
              </li>
            ))}
          </ul>
        )}
      </div>
    </details>
  );
}

export function CategoriesPage() {
  const { t } = useTranslation();
  const categories = useCategories();
  const reorder = useReorderCategories();
  const [dialog, setDialog] = useState<OpenDialog | null>(null);
  const [notice, setNotice] = useState('');
  const noticeRef = useRef<HTMLParagraphElement>(null);

  // The button that had the focus may be gone, for example after deleting its category.
  useEffect(() => {
    if (notice && document.activeElement === document.body) noticeRef.current?.focus();
  }, [notice]);

  const ofKind = (kind: Kind) => (categories.data ?? []).filter((c) => c.kind === kind);
  const close = () => {
    setDialog(null);
  };
  const done = (message: string) => {
    setNotice(message);
    close();
  };
  const move = (kind: Kind, index: number, step: -1 | 1) => {
    const list = ofKind(kind);
    const [moved] = list.splice(index, 1);
    if (!moved) return;
    list.splice(index + step, 0, moved);
    reorder.mutate({ kind, categories: list });
    setNotice(
      t('categories.moved', {
        name: moved.name,
        position: index + step + 1,
        total: list.length,
      }),
    );
  };

  return (
    <>
      <PageHeader title={t('nav.categories')} />
      <p
        ref={noticeRef}
        role="status"
        tabIndex={-1}
        className="mb-2 min-h-5 text-sm text-muted-foreground outline-none"
      >
        {notice}
      </p>
      {reorder.isError && (
        <Alert variant="destructive" className="mb-4">
          <AlertDescription>{errorMessage(t, reorder.error)}</AlertDescription>
        </Alert>
      )}
      {categories.data ? (
        <>
          <div className="grid items-start gap-4 md:grid-cols-2">
            {KINDS.map((kind) => (
              <KindCard
                key={kind}
                kind={kind}
                categories={ofKind(kind)}
                onOpen={(next) => {
                  setNotice('');
                  setDialog(next);
                }}
                onMove={(index, step) => {
                  move(kind, index, step);
                }}
              />
            ))}
          </div>
          <DeletedCategories onRestored={setNotice} />
        </>
      ) : (
        <QueryStatus query={categories} />
      )}
      {dialog?.type === 'create' && (
        <CreateDialog kind={dialog.kind} onDone={done} onClose={close} />
      )}
      {dialog?.type === 'edit' && (
        <EditDialog category={dialog.category} onDone={done} onClose={close} />
      )}
      {dialog?.type === 'delete' && (
        <DeleteDialog
          category={dialog.category}
          others={ofKind(dialog.category.kind).filter(({ id }) => id !== dialog.category.id)}
          onDone={done}
          onClose={close}
        />
      )}
    </>
  );
}
