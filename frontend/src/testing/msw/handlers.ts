import { http, HttpResponse, type RequestHandler } from 'msw';

import type { components } from '@/api/schema';

type Schemas = components['schemas'];

/** Typed fixtures: a contract change that breaks them fails the typecheck. */
export const fixtures = {
  info: { apiVersion: '1.0.0', buildVersion: '0.0.1-test' } satisfies Schemas['Info'],
  me: {
    id: '0197f000-0000-7000-8000-000000000001',
    displayName: 'Alice Dev',
    email: 'alice@example.test',
    sessionExpiresAt: '2099-01-01T00:00:00Z',
  } satisfies Schemas['Me'],
  settings: { baseCurrency: 'EUR', locale: 'en', theme: 'system' } satisfies Schemas['Settings'],
};

/** `GET /me` for a session that ends `ms` from now, by the server's clock. */
export function meEndingIn(ms: number, serverNow = Date.now()) {
  return HttpResponse.json(
    { ...fixtures.me, sessionExpiresAt: new Date(serverNow + ms).toISOString() },
    { headers: { Date: new Date(serverNow).toUTCString() } },
  );
}

export function settingsResponse(settings: Schemas['Settings'], version: number) {
  return HttpResponse.json(settings, { headers: { ETag: `"${String(version)}"` } });
}

export function problem(status: number, code: string, errors?: Schemas['FieldError'][]) {
  const body: Schemas['Problem'] = {
    type: `urn:budget:problem:${code}`,
    title: 'Problem',
    status,
    code,
    ...(errors ? { errors } : {}),
  };
  return HttpResponse.json(body, {
    status,
    headers: { 'Content-Type': 'application/problem+json' },
  });
}

/**
 * Default handlers shared by all tests: a signed-in user without any data, on whatever
 * page. Tests add their own with `server.use(...)`.
 */
export const handlers: RequestHandler[] = [
  http.get('*/api/v1/info', () => HttpResponse.json(fixtures.info)),
  http.get('*/api/v1/me', () => meEndingIn(30 * 60_000)),
  http.get('*/api/v1/settings', () => settingsResponse(fixtures.settings, 0)),
  http.get('*/api/v1/categories', () => HttpResponse.json({ items: [] })),
  http.get('*/api/v1/reports/:name', () => HttpResponse.json({ items: [] })),
  http.post('*/api/v1/transactions/search', () =>
    HttpResponse.json({ items: [], page: 0, size: 5, totalItems: 0 }),
  ),
];
