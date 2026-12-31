import { http, HttpResponse } from 'msw';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { fixtures } from '@/testing/msw/handlers';
import { server } from '@/testing/msw/server';

import { createApiClient, csrfMiddleware, readCookie, SIGN_IN_PATH, XSRF_HEADER } from './client';
import { ApiError } from './errors';

const BASE = 'http://localhost';

function problem(status: number, code: string) {
  return HttpResponse.json(
    { type: `urn:budget:problem:${code}`, title: 'Problem', status, code, requestId: 'r-1' },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  );
}

function runCsrf(method: string): Request {
  const request = new Request(`${BASE}/api/v1/anything`, { method });
  const result = csrfMiddleware.onRequest?.({ request } as never);
  return result instanceof Request ? result : request;
}

afterEach(() => {
  document.cookie = 'XSRF-TOKEN=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/';
});

describe('api client', () => {
  it('returns typed data from the contract', async () => {
    const { data } = await createApiClient({ baseUrl: BASE, onUnauthorized: vi.fn() }).GET(
      '/api/v1/info',
    );

    expect(data).toEqual(fixtures.info);
  });

  it('turns problem+json into an ApiError with the stable code', async () => {
    server.use(http.get(`${BASE}/api/v1/info`, () => problem(429, 'rate-limited')));

    const error: unknown = await createApiClient({ baseUrl: BASE, onUnauthorized: vi.fn() })
      .GET('/api/v1/info')
      .catch((e: unknown) => e);

    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({ status: 429, code: 'rate-limited', fieldErrors: [] });
  });

  it('uses http-<status> when the error is not problem+json', async () => {
    server.use(http.get(`${BASE}/api/v1/info`, () => new HttpResponse('oops', { status: 502 })));

    await expect(
      createApiClient({ baseUrl: BASE, onUnauthorized: vi.fn() }).GET('/api/v1/info'),
    ).rejects.toMatchObject({
      status: 502,
      code: 'http-502',
    });
  });

  it('reports a 401 and still rejects', async () => {
    server.use(http.get(`${BASE}/api/v1/info`, () => problem(401, 'unauthenticated')));
    const onUnauthorized = vi.fn();

    await expect(
      createApiClient({ baseUrl: BASE, onUnauthorized }).GET('/api/v1/info'),
    ).rejects.toMatchObject({ status: 401, code: 'unauthenticated' });
    expect(onUnauthorized).toHaveBeenCalledOnce();
  });

  it('signs in through the backend OIDC registration', () => {
    expect(SIGN_IN_PATH).toBe('/oauth2/authorization/keycloak');
  });
});

describe('csrf middleware', () => {
  it.each(['POST', 'PUT', 'PATCH', 'DELETE'])('adds the XSRF header to %s', (method) => {
    document.cookie = 'XSRF-TOKEN=tok%3D1; path=/';

    expect(runCsrf(method).headers.get(XSRF_HEADER)).toBe('tok=1');
  });

  it.each(['GET', 'HEAD', 'OPTIONS'])('leaves safe method %s alone', (method) => {
    document.cookie = 'XSRF-TOKEN=tok; path=/';

    expect(runCsrf(method).headers.has(XSRF_HEADER)).toBe(false);
  });

  it('sends no header when there is no cookie yet', () => {
    expect(runCsrf('POST').headers.has(XSRF_HEADER)).toBe(false);
  });
});

describe('readCookie', () => {
  it('finds a cookie among others and decodes it', () => {
    expect(readCookie('b', 'a=1; b=x%20y; c=3')).toBe('x y');
    expect(readCookie('d', 'a=1')).toBeUndefined();
  });
});
