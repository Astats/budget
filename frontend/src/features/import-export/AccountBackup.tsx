import type { TFunction } from 'i18next';
import { Download, Upload } from 'lucide-react';
import { useEffect, useRef, useState, type ComponentProps } from 'react';
import { useTranslation } from 'react-i18next';

import {
  MAX_BACKUP_BYTES,
  useExportAccount,
  useIsRestoring,
  useRestoreAccount,
  type RestoreMode,
  type RestoreResult,
} from '@/api/backup';
import { errorMessage } from '@/api/error-messages';
import { ApiError } from '@/api/errors';
import { Field } from '@/components/form/Field';
import { useToast } from '@/components/Toast';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Input } from '@/components/ui/input';

const MODES: readonly RestoreMode[] = ['merge', 'replace'];

/** What the user types before their data is replaced. */
const REPLACE_CONFIRMATION = 'REPLACE';

/** The whole account as a file, and back. */
export function AccountBackup() {
  const { t } = useTranslation();
  return (
    <Card className="min-w-0 md:col-span-2">
      <CardHeader>
        <CardTitle>
          <h2>{t('backup.title')}</h2>
        </CardTitle>
        <CardDescription>{t('backup.text')}</CardDescription>
      </CardHeader>
      <CardContent className="grid min-w-0 gap-6">
        <BackupButton label={t('backup.download')} className="justify-self-start" />
        <RestoreForm />
      </CardContent>
    </Card>
  );
}

function BackupButton({
  label,
  ...props
}: { label: string } & Pick<ComponentProps<typeof Button>, 'variant' | 'className'>) {
  const { t } = useTranslation();
  const toast = useToast();
  const { exportAccount, isExporting } = useExportAccount({
    onSuccess: () => {
      toast({ message: t('backup.downloaded') });
    },
    onError: (error) => {
      toast({ message: errorMessage(t, error) });
    },
  });
  return (
    <div className={props.className}>
      <Button
        type="button"
        variant={props.variant}
        // Not `disabled`: the button would lose the focus.
        aria-disabled={isExporting}
        className="aria-disabled:opacity-50"
        onClick={() => {
          if (!isExporting) exportAccount();
        }}
      >
        <Download aria-hidden /> {label}
      </Button>
    </div>
  );
}

function restoreError(t: TFunction, error: Error): string {
  if (error instanceof ApiError) {
    if (error.code === 'payload-too-large') return t('backup.tooLarge');
    if (error.code === 'malformed-json') return t('backup.notABackup');
    const [wrong] = error.fieldErrors;
    if (wrong) return t('backup.wrongValue', { field: wrong.field });
  }
  return errorMessage(t, error);
}

function RestoreForm() {
  const { t } = useTranslation();
  const restore = useRestoreAccount();
  const isRestoring = useIsRestoring();
  const [file, setFile] = useState<File>();
  const [mode, setMode] = useState<RestoreMode>('merge');
  const [typed, setTyped] = useState('');
  const [result, setResult] = useState<RestoreResult>();
  const input = useRef<HTMLInputElement>(null);

  const tooLarge = file !== undefined && file.size > MAX_BACKUP_BYTES;
  const confirmed = mode === 'merge' || typed === REPLACE_CONFIRMATION;
  const isReady = file !== undefined && !tooLarge && confirmed && !isRestoring;
  const error = tooLarge
    ? t('backup.tooLarge')
    : restore.error
      ? restoreError(t, restore.error)
      : undefined;

  const forgetResult = () => {
    restore.reset();
    setResult(undefined);
  };

  return (
    <form
      aria-labelledby="restore-title"
      className="grid min-w-0 justify-items-start gap-4 border-t pt-4"
      onSubmit={(event) => {
        event.preventDefault();
        if (!isReady) return;
        setResult(undefined);
        restore.mutate(
          { file, mode },
          {
            onSuccess: (restored) => {
              // So that the same file can be chosen again: browsers report only changes.
              if (input.current) input.current.value = '';
              setFile(undefined);
              setMode('merge');
              setTyped('');
              setResult(restored);
            },
          },
        );
      }}
    >
      <div className="grid gap-1">
        <h3 id="restore-title" className="font-medium">
          {t('backup.restoreTitle')}
        </h3>
        <p className="text-sm text-muted-foreground">{t('backup.restoreText')}</p>
      </div>
      {/* Screen readers read an error when it appears: the focus stays on the button. */}
      <div aria-live="polite" className="w-full">
        <Field label={t('backup.file')} error={error}>
          {(control) => (
            <input
              {...control}
              ref={input}
              type="file"
              accept=".json,application/json"
              disabled={isRestoring}
              className="w-full min-w-0 rounded-md text-sm outline-none file:mr-2 file:rounded-md file:border file:border-solid file:bg-transparent file:px-2 file:py-1 focus-visible:ring-3 focus-visible:ring-ring/50"
              onChange={(event) => {
                forgetResult();
                setFile(event.target.files?.[0]);
              }}
            />
          )}
        </Field>
      </div>
      <fieldset className="grid min-w-0 gap-2">
        <legend className="mb-2 text-sm font-medium">{t('backup.mode')}</legend>
        {MODES.map((option) => (
          <div key={option} className="flex gap-2 text-sm">
            <input
              id={`restore-${option}`}
              type="radio"
              name="restore-mode"
              className="mt-0.5 size-4 shrink-0 accent-primary"
              checked={mode === option}
              disabled={isRestoring}
              aria-describedby={`restore-${option}-hint`}
              onChange={() => {
                forgetResult();
                setMode(option);
                setTyped('');
              }}
            />
            <div className="min-w-0">
              <label htmlFor={`restore-${option}`}>{t(`backup.modes.${option}`)}</label>
              <p id={`restore-${option}-hint`} className="text-xs text-muted-foreground">
                {t(`backup.modeHints.${option}`)}
              </p>
            </div>
          </div>
        ))}
      </fieldset>
      {mode === 'replace' && (
        <div className="grid w-full gap-4 rounded-md border border-destructive p-3">
          <p className="text-sm">{t('backup.replaceWarning')}</p>
          <BackupButton label={t('backup.downloadFirst')} variant="outline" />
          <Field label={t('backup.confirm', { word: REPLACE_CONFIRMATION })}>
            {(control) => (
              <Input
                {...control}
                autoComplete="off"
                autoCapitalize="characters"
                value={typed}
                disabled={isRestoring}
                onChange={(event) => {
                  setTyped(event.target.value);
                }}
              />
            )}
          </Field>
        </div>
      )}
      <Button
        type="submit"
        variant={mode === 'replace' ? 'destructive' : 'default'}
        // Not `disabled`: the button would lose the focus.
        aria-disabled={!isReady}
        className="aria-disabled:opacity-50"
      >
        <Upload aria-hidden /> {t(`backup.submit.${mode}`)}
      </Button>
      <p role="status" className={isRestoring ? 'text-sm' : 'sr-only'}>
        {isRestoring && t('backup.restoring')}
      </p>
      {result && <Summary result={result} />}
    </form>
  );
}

/** Takes the focus, so that screen readers read it. */
function Summary({ result }: { result: RestoreResult }) {
  const { t } = useTranslation();
  const text = useRef<HTMLParagraphElement>(null);
  useEffect(() => {
    text.current?.focus();
  }, []);
  return (
    <p ref={text} tabIndex={-1} className="w-full rounded-md border p-2 text-sm outline-none">
      {t('backup.restored', { ...result })}
    </p>
  );
}
