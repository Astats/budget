import { Download } from 'lucide-react';
import { useEffect, useId, useRef, useState, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';

import { errorMessage } from '@/api/error-messages';
import { ApiError } from '@/api/errors';
import {
  useCommitImport,
  useDownloadImportErrors,
  type ImportError,
  type ImportJob,
  type ImportOptions,
  type ImportResult,
  type ImportRow,
} from '@/api/imports';
import { useToast } from '@/components/Toast';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { formatDate } from '@/lib/dates';
import { formatAmount } from '@/lib/money';

import { plan, SHOWN_NAMES, statusOf } from './import-plan';

/** What the server found in a file, and how to import it. */
export function ImportPreview({
  job,
  onDone,
  onCancel,
}: {
  job: ImportJob;
  onDone: (result: ImportResult) => void;
  onCancel: () => void;
}) {
  const { t } = useTranslation();
  const [options, setOptions] = useState<ImportOptions>({
    skipDuplicates: true,
    createMissingCategories: false,
  });
  const commit = useCommitImport(job.id);
  const title = useRef<HTMLHeadingElement>(null);
  const titleId = useId();
  useEffect(() => {
    title.current?.focus();
  }, []);

  const { rows, categories } = plan(job, options);
  const names = categories.slice(0, SHOWN_NAMES).join(', ');
  const hidden = categories.length - SHOWN_NAMES;
  const counts = {
    valid: job.summary.valid,
    duplicates: job.summary.duplicates,
    invalid: job.summary.invalid,
    newCategories: categories.length,
  };
  const error = commit.error;

  return (
    <section aria-labelledby={titleId} className="grid min-w-0 gap-4">
      <h3
        ref={title}
        id={titleId}
        tabIndex={-1}
        className="font-medium break-words outline-none [overflow-wrap:anywhere]"
      >
        {t('importExport.previewTitle', { name: job.fileName })}
      </h3>
      <p>{t(`importExport.formats.${job.format}`)}</p>
      <dl className="grid grid-cols-2 gap-2 sm:grid-cols-4">
        {Object.entries(counts).map(([key, value]) => (
          <div key={key} className="rounded-md border p-2">
            <dt className="text-muted-foreground">{t(`importExport.counts.${key}`)}</dt>
            <dd className="text-lg font-semibold tabular-nums">{value}</dd>
          </div>
        ))}
      </dl>

      {job.errors.length > 0 && <Errors job={job} />}
      {job.rows.length > 0 && <Rows rows={job.rows} options={options} />}

      <fieldset className="grid min-w-0 gap-2">
        <legend className="mb-1 font-medium">{t('importExport.options')}</legend>
        <Option
          label={t('importExport.skipDuplicates')}
          hint={t('importExport.skipDuplicatesHint')}
          checked={options.skipDuplicates}
          onChange={(skipDuplicates) => {
            setOptions({ ...options, skipDuplicates });
          }}
        />
        {categories.length > 0 && (
          <Option
            label={t('importExport.createCategories')}
            hint={t('importExport.createCategoriesHint', {
              names:
                hidden > 0 ? t('importExport.moreCategories', { names, count: hidden }) : names,
            })}
            checked={options.createMissingCategories}
            onChange={(createMissingCategories) => {
              setOptions({ ...options, createMissingCategories });
            }}
          />
        )}
      </fieldset>

      {error && (
        <Alert variant="destructive">
          <AlertDescription>
            {error instanceof ApiError && error.code === 'not-found'
              ? t('importExport.expired')
              : errorMessage(t, error)}
          </AlertDescription>
        </Alert>
      )}
      {rows === 0 && <p>{t('importExport.nothingToImport')}</p>}
      <div className="flex flex-wrap items-center gap-2">
        <Button
          type="button"
          // Not `disabled`: the button would lose the focus.
          aria-disabled={rows === 0 || commit.isPending}
          className="aria-disabled:opacity-50"
          onClick={() => {
            if (rows > 0 && !commit.isPending) commit.mutate(options, { onSuccess: onDone });
          }}
        >
          {t('importExport.commit', { count: rows })}
        </Button>
        <Button type="button" variant="outline" disabled={commit.isPending} onClick={onCancel}>
          {t('common.cancel')}
        </Button>
        <p role="status">{commit.isPending && t('importExport.importing')}</p>
      </div>
    </section>
  );
}

function Option({
  label,
  hint,
  checked,
  onChange,
}: {
  label: string;
  hint: string;
  checked: boolean;
  onChange: (checked: boolean) => void;
}) {
  const id = useId();
  return (
    <div className="flex min-w-0 items-start gap-2">
      <input
        id={id}
        type="checkbox"
        className="mt-0.5 size-4 shrink-0 accent-primary"
        checked={checked}
        aria-describedby={`${id}-hint`}
        onChange={(event) => {
          onChange(event.target.checked);
        }}
      />
      <div className="min-w-0">
        <label htmlFor={id}>{label}</label>
        <p id={`${id}-hint`} className="text-xs [overflow-wrap:anywhere] text-muted-foreground">
          {hint}
        </p>
      </div>
    </div>
  );
}

/** Scrolls by itself, so the keyboard must be able to reach it. */
function ScrollArea({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div
      role="region"
      aria-label={label}
      // eslint-disable-next-line jsx-a11y/no-noninteractive-tabindex -- needed to scroll with the keyboard
      tabIndex={0}
      className="max-h-80 overflow-auto rounded-md border outline-none focus-visible:ring-3 focus-visible:ring-ring/50"
    >
      {children}
    </div>
  );
}

function Errors({ job }: { job: ImportJob }) {
  const { t } = useTranslation();
  const toast = useToast();
  const download = useDownloadImportErrors({
    onError: (error) => {
      toast({ message: errorMessage(t, error) });
    },
  });
  const message = ({ column, code }: ImportError) =>
    t([`importExport.rowErrors.${column}.${code}`, `importExport.rowErrors.${code}`]);
  const title = t('importExport.errorsTitle', { count: job.summary.errors });
  return (
    <div className="grid min-w-0 justify-items-start gap-2">
      <h4 className="font-medium">{title}</h4>
      <p>{t('importExport.errorsText')}</p>
      <div className="w-full min-w-0">
        <ScrollArea label={title}>
          <ul className="grid gap-1 p-2">
            {job.errors.map((error) => (
              <li key={`${String(error.row)} ${error.column}`}>
                {t('importExport.errorLine', {
                  row: error.row,
                  column: t(`importExport.columns.${error.column}`),
                  message: message(error),
                })}
              </li>
            ))}
          </ul>
        </ScrollArea>
      </div>
      {job.summary.errors > job.errors.length && (
        <p>{t('importExport.errorsShown', { count: job.errors.length })}</p>
      )}
      <Button
        type="button"
        variant="outline"
        aria-disabled={download.isPending}
        className="aria-disabled:opacity-50"
        onClick={() => {
          if (!download.isPending) download.mutate(job.id);
        }}
      >
        <Download aria-hidden /> {t('importExport.downloadErrors')}
      </Button>
    </div>
  );
}

function Rows({ rows, options }: { rows: readonly ImportRow[]; options: ImportOptions }) {
  const { t, i18n } = useTranslation();
  const label = t('importExport.rowsShown', { count: rows.length });
  const head = 'h-10 px-2 font-medium whitespace-nowrap';
  return (
    <div className="grid min-w-0 gap-2">
      <h4 className="font-medium">{t('importExport.rowsTitle')}</h4>
      <ScrollArea label={label}>
        <table aria-label={label} className="w-full">
          <thead>
            <tr className="border-b text-left">
              <th scope="col" className={head}>
                {t('importExport.row')}
              </th>
              <th scope="col" className={head}>
                {t('importExport.status')}
              </th>
              <th scope="col" className={head}>
                {t('transactions.date')}
              </th>
              <th scope="col" className={head}>
                {t('transactions.category')}
              </th>
              <th scope="col" className={head}>
                {t('transactions.note')}
              </th>
              <th scope="col" className={head}>
                {t('transactions.kind')}
              </th>
              <th scope="col" className={`${head} text-right`}>
                {t('transactions.amount')}
              </th>
            </tr>
          </thead>
          <tbody>
            {rows.map((row) => (
              <tr key={row.row} className="border-b last:border-0">
                <td className="p-2 tabular-nums">{row.row}</td>
                <td className="p-2 whitespace-nowrap">
                  {t(`importExport.statuses.${statusOf(row, options)}`)}
                </td>
                <td className="p-2 whitespace-nowrap">{formatDate(row.date, i18n.language)}</td>
                <td className="p-2">{row.category}</td>
                <td className="max-w-60 truncate p-2">{row.note}</td>
                <td className="p-2">{t(`transactions.kinds.${row.kind}`)}</td>
                <td className="p-2 text-right whitespace-nowrap tabular-nums">
                  {formatAmount(
                    row.kind === 'expense' ? -row.amountMinor : row.amountMinor,
                    row.currency,
                    i18n.language,
                    { signDisplay: 'always' },
                  )}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </ScrollArea>
    </div>
  );
}
