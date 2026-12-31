import { Upload } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';

import { errorMessage } from '@/api/error-messages';
import {
  MAX_IMPORT_BYTES,
  useDiscardImport,
  useIsCommitting,
  useUploadImport,
  type ImportResult,
} from '@/api/imports';
import { Field } from '@/components/form/Field';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';

import { ImportPreview } from './ImportPreview';

/** Choose a file, look at what the server found in it, then import it or not. */
export function CsvImport() {
  const { t } = useTranslation();
  const upload = useUploadImport();
  const discard = useDiscardImport();
  // Choosing another file would hide the result of the running import.
  const isBusy = useIsCommitting() || upload.isPending;
  const [file, setFile] = useState<File>();
  const [result, setResult] = useState<ImportResult>();
  const input = useRef<HTMLInputElement>(null);

  const job = upload.data;
  const tooLarge = file !== undefined && file.size > MAX_IMPORT_BYTES;
  const error = tooLarge
    ? t('errors.codes.payload-too-large')
    : upload.error
      ? errorMessage(t, upload.error)
      : undefined;

  const forgetPreview = () => {
    if (job) discard.mutate(job.id);
    upload.reset();
  };
  /** So that the same file can be chosen again: browsers report only changes. */
  const clearInput = () => {
    if (input.current) input.current.value = '';
    setFile(undefined);
  };

  return (
    <Card className="min-w-0 md:col-span-2">
      <CardHeader>
        <CardTitle>
          <h2>{t('importExport.importTitle')}</h2>
        </CardTitle>
        <CardDescription>{t('importExport.importText')}</CardDescription>
      </CardHeader>
      <CardContent className="grid min-w-0 gap-4">
        <form
          className="grid justify-items-start gap-2"
          onSubmit={(event) => {
            event.preventDefault();
            if (!file || tooLarge || isBusy) return;
            forgetPreview();
            setResult(undefined);
            upload.mutate(file);
          }}
        >
          {/* Screen readers read an error when it appears: the focus stays on the button. */}
          <div aria-live="polite" className="w-full">
            <Field
              label={t('importExport.file')}
              hint={t('importExport.importColumns')}
              error={error}
            >
              {(control) => (
                <input
                  {...control}
                  ref={input}
                  type="file"
                  accept=".csv,text/csv"
                  disabled={isBusy}
                  className="w-full min-w-0 rounded-md text-sm outline-none file:mr-2 file:rounded-md file:border file:border-solid file:bg-transparent file:px-2 file:py-1 focus-visible:ring-3 focus-visible:ring-ring/50"
                  onChange={(event) => {
                    forgetPreview();
                    setResult(undefined);
                    setFile(event.target.files?.[0]);
                  }}
                />
              )}
            </Field>
          </div>
          <Button
            type="submit"
            // Not `disabled`: the button would lose the focus.
            aria-disabled={!file || tooLarge || isBusy}
            className="aria-disabled:opacity-50"
          >
            <Upload aria-hidden /> {t('importExport.preview')}
          </Button>
          <p role="status" className={upload.isPending ? undefined : 'sr-only'}>
            {upload.isPending && t('importExport.reading')}
          </p>
        </form>
        {job && (
          <ImportPreview
            key={job.id}
            job={job}
            onDone={(imported) => {
              upload.reset();
              clearInput();
              setResult(imported);
            }}
            onCancel={() => {
              forgetPreview();
              clearInput();
              input.current?.focus();
            }}
          />
        )}
        {result && <Summary result={result} />}
      </CardContent>
    </Card>
  );
}

/** Takes the focus from the button that is gone, so that screen readers read it. */
function Summary({ result }: { result: ImportResult }) {
  const { t } = useTranslation();
  const text = useRef<HTMLParagraphElement>(null);
  useEffect(() => {
    text.current?.focus();
  }, []);
  const { imported, ...others } = result;
  return (
    <p ref={text} tabIndex={-1} className="rounded-md border p-2 outline-none">
      {t('importExport.imported', { count: imported })}
      {(['skippedDuplicates', 'skippedWithoutCategory', 'createdCategories'] as const)
        .filter((key) => others[key] > 0)
        .map((key) => ` ${t(`importExport.${key}`, { count: others[key] })}`)}
    </p>
  );
}
