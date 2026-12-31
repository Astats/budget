import { http, HttpResponse, type RequestHandler } from 'msw';

import type { Category, CategoryDraft, Kind } from '@/api/categories';

import { problem } from './handlers';

const URL = '*/api/v1/categories';

interface Stored extends Category {
  version: number;
  transactions: number;
}

/** A categories API in memory. Only what the UI depends on; the backend has its own tests. */
export class FakeCategories {
  /** Unsafe requests, e.g. `PATCH Food {"name":"Groceries"}`. */
  readonly requests: string[] = [];
  /** In the user's order. */
  readonly items: Stored[] = [];
  readonly handlers: RequestHandler[];

  constructor(
    names: Record<Kind, string[]> = { expense: ['Housing', 'Food', 'Other'], income: [] },
  ) {
    this.#addAll('expense', names.expense);
    this.#addAll('income', names.income);
    this.handlers = this.#createHandlers();
  }

  get(name: string): Stored {
    const found = this.items.find((item) => item.name === name);
    if (!found) throw new Error(`No category ${name}`);
    return found;
  }

  /** As if another tab had changed it. */
  changeElsewhere(name: string, changes: Partial<Stored>): void {
    const item = this.get(name);
    Object.assign(item, changes, { version: item.version + 1 });
  }

  #addAll(kind: Kind, names: string[]): void {
    for (const name of names) this.#add(kind, { name, color: '#ea580c', icon: 'tag' });
  }

  #add(kind: Kind, draft: CategoryDraft): Stored {
    const number = String(this.items.length + 1).padStart(12, '0');
    const added: Stored = {
      ...draft,
      id: `0197f000-0000-7000-8000-${number}`,
      kind,
      sortOrder: this.items.length,
      version: 0,
      transactions: 0,
    };
    this.items.push(added);
    return added;
  }

  #respond({ version, transactions: _, ...category }: Stored, status = 200) {
    return HttpResponse.json(category, { status, headers: { ETag: `"${String(version)}"` } });
  }

  #log(request: Request, id: unknown, body?: unknown): void {
    const name = this.items.find((item) => item.id === id)?.name ?? '';
    const last = new globalThis.URL(request.url).pathname.split('/').at(-1);
    const action = last === id || last === 'categories' ? '' : last;
    const parts = [request.method, action, name, body === undefined ? '' : JSON.stringify(body)];
    this.requests.push(parts.filter(Boolean).join(' '));
  }

  #isNameTaken(kind: Kind, name: string, exceptId?: string): boolean {
    return this.items.some(
      (item) =>
        !item.deletedAt &&
        item.kind === kind &&
        item.id !== exceptId &&
        item.name.toLowerCase() === name.toLowerCase(),
    );
  }

  #createHandlers(): RequestHandler[] {
    const find = (id: unknown) => this.items.find((item) => item.id === id && !item.deletedAt);
    const checkVersion = (request: Request, item: Stored | undefined) => {
      if (!item) return problem(404, 'not-found');
      return request.headers.get('If-Match') === `"${String(item.version)}"`
        ? undefined
        : problem(412, 'precondition-failed');
    };
    return [
      http.get(URL, ({ request }) => {
        const all = new globalThis.URL(request.url).searchParams.get('includeDeleted') === 'true';
        return HttpResponse.json({
          items: this.items
            .filter((item) => all || !item.deletedAt)
            .map(({ version: _v, transactions: _t, ...category }) => category),
        });
      }),
      http.post(URL, async ({ request }) => {
        const { kind, ...draft } = (await request.json()) as CategoryDraft & { kind: Kind };
        this.#log(request, undefined, { kind, ...draft });
        if (this.#isNameTaken(kind, draft.name)) return problem(409, 'category-name-taken');
        return this.#respond(this.#add(kind, draft), 201);
      }),
      http.put(`${URL}/order`, async ({ request }) => {
        const { kind, ids } = (await request.json()) as { kind: Kind; ids: string[] };
        const active = this.items.filter((item) => item.kind === kind && !item.deletedAt);
        const names = ids.map((id) => find(id)?.name ?? '?');
        this.#log(request, undefined, names);
        if (ids.length !== active.length || names.includes('?')) {
          return problem(422, 'category-order-mismatch');
        }
        this.items.sort((a, b) => ids.indexOf(a.id) - ids.indexOf(b.id));
        return new HttpResponse(null, { status: 204 });
      }),
      http.get(`${URL}/:id`, ({ params }) => {
        const item = find(params.id);
        return item ? this.#respond(item) : problem(404, 'not-found');
      }),
      http.patch(`${URL}/:id`, async ({ request, params }) => {
        if (request.headers.get('Content-Type') !== 'application/merge-patch+json') {
          return problem(415, 'unsupported-media-type');
        }
        const draft = (await request.json()) as CategoryDraft;
        this.#log(request, params.id, draft);
        const item = find(params.id);
        const failure = checkVersion(request, item);
        if (failure || !item) return failure;
        if (this.#isNameTaken(item.kind, draft.name, item.id)) {
          return problem(409, 'category-name-taken');
        }
        Object.assign(item, draft, { version: item.version + 1 });
        return this.#respond(item);
      }),
      http.delete(`${URL}/:id`, ({ request, params }) => {
        this.#log(request, params.id);
        const item = find(params.id);
        const failure = checkVersion(request, item);
        if (failure || !item) return failure;
        if (item.transactions > 0) return problem(409, 'category-in-use');
        item.deletedAt = new Date().toISOString();
        return new HttpResponse(null, { status: 204 });
      }),
      http.post(`${URL}/:id/reassign`, async ({ request, params }) => {
        const { targetId } = (await request.json()) as { targetId: string };
        const [source, target] = [find(params.id), find(targetId)];
        this.#log(request, params.id, target?.name);
        if (!source || !target) return problem(404, 'not-found');
        const movedTransactions = source.transactions;
        target.transactions += movedTransactions;
        source.transactions = 0;
        return HttpResponse.json({ movedTransactions });
      }),
      http.post(`${URL}/:id/restore`, ({ request, params }) => {
        this.#log(request, params.id);
        const item = this.items.find(({ id }) => id === params.id);
        if (!item) return problem(404, 'not-found');
        if (this.#isNameTaken(item.kind, item.name, item.id)) {
          return problem(409, 'category-name-taken');
        }
        delete item.deletedAt;
        return this.#respond(item);
      }),
    ];
  }
}
