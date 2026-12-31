import { http, HttpResponse, type RequestHandler } from 'msw';

import type { CategoryTotal, MonthlyTotal, PeriodTotals } from '@/api/reports';

const URL = '*/api/v1/reports';

/** The reports of a user, whatever their transactions are. The backend's own tests check the sums. */
export class FakeReports {
  totals: PeriodTotals[] = [];
  /** Expenses only. */
  byCategory: CategoryTotal[] = [];
  monthly: MonthlyTotal[] = [];
  /** Each request, e.g. `totals?dateFrom=2026-12-01&dateTo=2026-12-31`. */
  readonly requests: string[] = [];
  /** Runs before a request is answered, for example to delay it. */
  beforeAnswer: ((request: string) => Promise<unknown>) | undefined;
  readonly handlers: RequestHandler[];

  constructor() {
    const answer = (name: string, items: () => unknown[]) =>
      http.get(`${URL}/${name}`, async ({ request }) => {
        const asked = name + new globalThis.URL(request.url).search;
        this.requests.push(asked);
        await this.beforeAnswer?.(asked);
        return HttpResponse.json({ items: items() });
      });
    this.handlers = [
      answer('totals', () => this.totals),
      answer('by-category', () => this.byCategory),
      answer('monthly', () => this.monthly),
    ];
  }
}
