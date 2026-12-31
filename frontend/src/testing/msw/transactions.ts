import { http, HttpResponse, type RequestHandler } from 'msw';

import type { Transaction, TransactionDraft, TransactionQuery } from '@/api/transactions';

import { problem } from './handlers';

const URL = '*/api/v1/transactions';

interface Stored extends Transaction {
  version: number;
  deleted: boolean;
}

/** A transactions API in memory. Only what the UI depends on; the backend has its own tests. */
export class FakeTransactions {
  /** Unsafe requests, e.g. `DELETE Lunch`, by note. */
  readonly requests: string[] = [];
  /** `Idempotency-Key` of each creation. */
  readonly keys: (string | null)[] = [];
  /** Every search, also those for the page after the one shown. */
  readonly queries: TransactionQuery[] = [];
  /** The filter of every export. */
  readonly exports: TransactionQuery['filter'][] = [];
  /** Runs before a search is answered, for example to delay it. */
  beforeSearch: ((query: TransactionQuery) => Promise<unknown>) | undefined;
  /** The latest first. */
  readonly items: Stored[] = [];
  readonly handlers: RequestHandler[];
  /** Set to lose the answers: the change happens, but the browser never learns of it. */
  loseAnswers = false;
  /** What the next unsafe request gets instead of being handled. */
  nextFailure: Response | undefined;

  readonly #answers = new Map<string, { body: string; stored: Stored }>();

  constructor() {
    this.handlers = this.#createHandlers();
  }

  add(draft: Partial<TransactionDraft> & Pick<Transaction, 'categoryId'>): Stored {
    const number = String(this.items.length + 1).padStart(12, '0');
    const added: Stored = {
      id: `0197f000-0000-7000-9000-${number}`,
      kind: 'expense',
      amountMinor: 1250,
      currency: 'EUR',
      date: '2026-12-30',
      note: '',
      ...draft,
      version: 0,
      deleted: false,
    };
    this.items.unshift(added);
    return added;
  }

  /** As if another tab had changed it. */
  changeElsewhere(item: Stored, changes: Partial<Stored>): void {
    Object.assign(item, changes, { version: item.version + 1 });
  }

  #respond({ version, deleted: _, ...transaction }: Stored, status = 200) {
    if (this.loseAnswers) return HttpResponse.error();
    return HttpResponse.json(transaction, { status, headers: { ETag: `"${String(version)}"` } });
  }

  #takeFailure(): Response | undefined {
    const failure = this.nextFailure;
    this.nextFailure = undefined;
    return failure;
  }

  /** Sorts by date and amount only, which is enough to tell whether the UI asks for it. */
  #search({ filter, sort, page, size }: TransactionQuery) {
    const { kind, categoryIds, dateFrom, dateTo, text } = filter;
    const found = this.items.filter(
      (item) =>
        !item.deleted &&
        (!kind || item.kind === kind) &&
        (!categoryIds?.length || categoryIds.includes(item.categoryId)) &&
        (!dateFrom || item.date >= dateFrom) &&
        (!dateTo || item.date <= dateTo) &&
        (!text || item.note.toLowerCase().includes(text.toLowerCase())),
    );
    const sign = sort.endsWith(',desc') ? -1 : 1;
    if (sort.startsWith('amount')) {
      found.sort((a, b) => sign * (a.amountMinor - b.amountMinor));
    } else if (sort.startsWith('date')) {
      found.sort((a, b) => sign * a.date.localeCompare(b.date));
    }
    return HttpResponse.json({
      items: found
        .slice(page * size, (page + 1) * size)
        .map(({ version: _v, deleted: _d, ...item }) => item),
      page,
      size,
      totalItems: found.length,
    });
  }

  #createHandlers(): RequestHandler[] {
    const find = (id: unknown) => this.items.find((item) => item.id === id && !item.deleted);
    const change = (request: Request, id: unknown, apply: (item: Stored) => Response) => {
      const failure = this.#takeFailure();
      if (failure) return failure;
      const item = find(id);
      if (!item) return problem(404, 'not-found');
      if (request.headers.get('If-Match') !== `"${String(item.version)}"`) {
        return problem(412, 'precondition-failed');
      }
      item.version++;
      return apply(item);
    };
    return [
      http.post(`${URL}/search`, async ({ request }) => {
        const query = (await request.json()) as TransactionQuery;
        this.queries.push(query);
        await this.beforeSearch?.(query);
        return this.#search(query);
      }),
      http.post('*/api/v1/exports/transactions.csv', async ({ request }) => {
        this.exports.push((await request.json()) as TransactionQuery['filter']);
        const failure = this.#takeFailure();
        if (failure) return failure;
        return new HttpResponse('\uFEFFdate,note\r\n', {
          headers: {
            'Content-Type': 'text/csv;charset=UTF-8',
            'Content-Disposition': 'attachment; filename="budget-transactions-2026-12-31.csv"',
          },
        });
      }),
      http.post(URL, async ({ request }) => {
        const draft = (await request.json()) as TransactionDraft;
        const key = request.headers.get('Idempotency-Key');
        this.keys.push(key);
        this.requests.push(`POST ${JSON.stringify(draft)}`);
        const failure = this.#takeFailure();
        if (failure) return failure;
        const body = JSON.stringify(draft);
        const earlier = this.#answers.get(key ?? '');
        if (earlier && earlier.body !== body) return problem(422, 'idempotency-key-reused');
        const stored = earlier?.stored ?? this.add(draft);
        if (key) this.#answers.set(key, { body, stored });
        return this.#respond(stored, 201);
      }),
      http.get(`${URL}/:id`, ({ params }) => {
        const item = find(params.id);
        return item ? this.#respond(item) : problem(404, 'not-found');
      }),
      http.patch(`${URL}/:id`, async ({ request, params }) => {
        if (request.headers.get('Content-Type') !== 'application/merge-patch+json') {
          return problem(415, 'unsupported-media-type');
        }
        const draft = (await request.json()) as TransactionDraft;
        this.requests.push(`PATCH ${JSON.stringify(draft)}`);
        return change(request, params.id, (item) => this.#respond(Object.assign(item, draft)));
      }),
      http.delete(`${URL}/:id`, ({ request, params }) => {
        this.requests.push(`DELETE ${find(params.id)?.note ?? ''}`);
        return change(request, params.id, (item) => {
          item.deleted = true;
          return new HttpResponse(null, { status: 204 });
        });
      }),
      http.post(`${URL}/:id/restore`, ({ params }) => {
        const item = this.items.find(({ id }) => id === params.id);
        this.requests.push(`POST restore ${item?.note ?? ''}`);
        const failure = this.#takeFailure();
        if (failure) return failure;
        if (!item) return problem(404, 'not-found');
        item.deleted = false;
        return this.#respond(item);
      }),
    ];
  }
}
