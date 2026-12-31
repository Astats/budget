import { http, HttpResponse, type RequestHandler } from 'msw';

import type { ImportJob, ImportOptions, ImportResult, ImportRow } from '@/api/imports';

import { problem } from './handlers';

const URL = '*/api/v1/imports';

export const IMPORT_ID = '0197f000-0000-7000-a000-000000000001';

export function importRow(row: number, changes: Partial<ImportRow> = {}): ImportRow {
  return {
    row,
    kind: 'expense',
    amountMinor: 1250,
    currency: 'EUR',
    category: 'Food',
    date: '2026-03-01',
    note: `note ${String(row)}`,
    duplicate: false,
    newCategory: false,
    ...changes,
  };
}

/** Answers every upload with `job`. How files are read is tested in the backend. */
export class FakeImports {
  job: ImportJob;
  result: ImportResult = {
    imported: 2,
    skippedDuplicates: 0,
    skippedWithoutCategory: 0,
    createdCategories: 0,
  };
  /** Name and content of the files (see `enableUploads`). */
  readonly uploads: string[] = [];
  readonly commits: { options: ImportOptions; key: string | null }[] = [];
  readonly deleted: unknown[] = [];
  /** What the next request gets instead of being handled. */
  nextFailure: Response | undefined;
  readonly handlers: RequestHandler[];

  constructor(changes: Partial<ImportJob> = {}) {
    this.job = {
      id: IMPORT_ID,
      status: 'previewed',
      format: 'budget-cloud',
      fileName: 'march.csv',
      expiresAt: '2099-01-01T00:00:00Z',
      summary: {
        valid: 2,
        duplicates: 0,
        invalid: 0,
        errors: 0,
        validWithoutCategory: 0,
        duplicatesWithoutCategory: 0,
      },
      newCategories: [],
      rows: [importRow(2), importRow(3)],
      errors: [],
      ...changes,
    };
    this.handlers = this.#createHandlers();
  }

  #takeFailure(): Response | undefined {
    const failure = this.nextFailure;
    this.nextFailure = undefined;
    return failure;
  }

  #createHandlers(): RequestHandler[] {
    return [
      http.post(URL, async ({ request }) => {
        // Not request.formData(): it would create a file of jsdom, which Node refuses.
        const part = /name="file"; filename="(.+)"[^]*?\r\n\r\n(.*)\r\n/.exec(await request.text());
        this.uploads.push(`${part?.[1] ?? '?'}: ${part?.[2] ?? '?'}`);
        return this.#takeFailure() ?? HttpResponse.json(this.job, { status: 201 });
      }),
      http.delete(`${URL}/:id`, ({ params }) => {
        this.deleted.push(params.id);
        return new HttpResponse(null, { status: 204 });
      }),
      http.post(`${URL}/:id/commit`, async ({ request, params }) => {
        this.commits.push({
          options: (await request.json()) as ImportOptions,
          key: request.headers.get('Idempotency-Key'),
        });
        if (params.id !== this.job.id) return problem(404, 'not-found');
        return this.#takeFailure() ?? HttpResponse.json(this.result);
      }),
      http.get(
        `${URL}/:id/errors.csv`,
        () =>
          this.#takeFailure() ??
          new HttpResponse('\uFEFFrow,column,error\r\n', {
            headers: {
              'Content-Type': 'text/csv;charset=UTF-8',
              'Content-Disposition': 'attachment; filename="budget-import-errors-2026-12-31.csv"',
            },
          }),
      ),
    ];
  }
}
