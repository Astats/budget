import { useEffect, useRef, useState, type ReactNode, type SyntheticEvent } from 'react';
import { useTranslation } from 'react-i18next';

import type { CategoryDraft, CategoryIconKey } from '@/api/categories';
import { fieldErrorMessages } from '@/api/error-messages';
import { CATEGORY_ICONS } from '@/components/CategoryIcon';
import { Field } from '@/components/form/Field';
import { Input } from '@/components/ui/input';
import { cn } from '@/lib/utils';

const ICON_KEYS = Object.keys(CATEGORY_ICONS) as CategoryIconKey[];

export function CategoryForm({
  current,
  error,
  onChange,
  onSubmit,
  children,
}: {
  current: CategoryDraft;
  /** Why saving failed; errors of single fields are shown at the field. */
  error: unknown;
  onChange: () => void;
  onSubmit: (draft: CategoryDraft) => void;
  /** Messages and buttons. */
  children: ReactNode;
}) {
  const { t } = useTranslation();
  // Only what the user changed, so that everything else shows the latest known value.
  const [changes, setChanges] = useState<Partial<CategoryDraft>>({});
  const [nameMissing, setNameMissing] = useState(false);
  const nameInput = useRef<HTMLInputElement>(null);
  useEffect(() => {
    nameInput.current?.focus();
  }, []);

  const values: CategoryDraft = {
    name: changes.name ?? current.name,
    color: changes.color ?? current.color,
    icon: changes.icon ?? current.icon,
  };
  const fieldErrors = fieldErrorMessages(t, error);

  const change = (next: Partial<CategoryDraft>) => {
    onChange();
    setNameMissing(false);
    setChanges({ ...changes, ...next });
  };
  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    const name = values.name.trim();
    if (name) {
      onSubmit({ ...values, name });
    } else {
      setNameMissing(true);
      nameInput.current?.focus();
    }
  };

  return (
    <form className="grid gap-4" noValidate onSubmit={submit}>
      <div className="grid grid-cols-[1fr_auto] gap-4">
        <Field
          label={t('categories.name')}
          error={nameMissing ? t('errors.fields.required') : fieldErrors.name}
        >
          {(control) => (
            <Input
              {...control}
              ref={nameInput}
              required
              maxLength={50}
              autoComplete="off"
              value={values.name}
              onChange={(event) => {
                change({ name: event.target.value });
              }}
            />
          )}
        </Field>
        <Field label={t('categories.color')} error={fieldErrors.color}>
          {(control) => (
            <input
              {...control}
              type="color"
              className="h-8 w-14 cursor-pointer rounded-lg border border-input bg-transparent p-1"
              value={values.color}
              onChange={(event) => {
                change({ color: event.target.value });
              }}
            />
          )}
        </Field>
      </div>
      <fieldset>
        <legend className="mb-1.5 text-sm font-medium">{t('categories.icon')}</legend>
        <div className="flex flex-wrap gap-1">
          {ICON_KEYS.map((icon) => {
            const Icon = CATEGORY_ICONS[icon];
            return (
              <label
                key={icon}
                className={cn(
                  'relative flex size-9 items-center justify-center rounded-md border has-focus-visible:ring-3 has-focus-visible:ring-ring/50',
                  values.icon === icon
                    ? 'border-primary bg-primary text-primary-foreground'
                    : 'border-input',
                )}
              >
                {/* Transparent, but on top: it takes the clicks and keeps the keyboard behaviour. */}
                <input
                  type="radio"
                  name="icon"
                  className="absolute inset-0 cursor-pointer appearance-none opacity-0"
                  aria-label={t(`categories.icons.${icon}`)}
                  checked={values.icon === icon}
                  onChange={() => {
                    change({ icon });
                  }}
                />
                <Icon aria-hidden className="size-4" />
              </label>
            );
          })}
        </div>
      </fieldset>
      {children}
    </form>
  );
}
