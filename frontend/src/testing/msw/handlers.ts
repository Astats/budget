import { http, HttpResponse, type RequestHandler } from 'msw';

import type { components } from '@/api/schema';

type Schemas = components['schemas'];

/** Typed fixtures: a contract change that breaks them fails the typecheck. */
export const fixtures = {
  info: { apiVersion: '1.0.0', buildVersion: '0.0.1-test' } satisfies Schemas['Info'],
};

/** Default handlers shared by all tests; tests add their own with `server.use(...)`. */
export const handlers: RequestHandler[] = [
  http.get('*/api/v1/info', () => HttpResponse.json(fixtures.info)),
];
