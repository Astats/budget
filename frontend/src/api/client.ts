import createClient, { type Client, type Middleware } from 'openapi-fetch';

import { toApiError } from './errors';
import type { paths } from './schema';
import { session } from './session';

/*
 * The only HTTP client of the app (lint-enforced: no fetch outside src/api). Everything goes to
 * the same origin (AD14), so the session cookie is sent automatically and there is no CORS.
 */

/** Spring Security's SPA CSRF support: cookie → header (BUILD_PLAN §6.2). */
export const XSRF_COOKIE = 'XSRF-TOKEN';
export const XSRF_HEADER = 'X-XSRF-TOKEN';
const SAFE_METHODS = new Set(['GET', 'HEAD', 'OPTIONS', 'TRACE']);

/** OIDC client registration in Spring (`keycloak` locally, `cognito` on AWS). */
const REGISTRATION_ID = import.meta.env.VITE_OIDC_REGISTRATION_ID ?? 'keycloak';
/** Opened with a full page load: the backend redirects to the identity provider. */
export const SIGN_IN_PATH = `/oauth2/authorization/${encodeURIComponent(REGISTRATION_ID)}`;

export function readCookie(name: string, cookies: string = document.cookie): string | undefined {
  for (const part of cookies.split(';')) {
    const [key, ...rest] = part.trim().split('=');
    if (key === name) return decodeURIComponent(rest.join('='));
  }
  return undefined;
}

/** Adds the CSRF header to unsafe requests when the XSRF-TOKEN cookie is present. */
export const csrfMiddleware: Middleware = {
  onRequest({ request }) {
    if (SAFE_METHODS.has(request.method.toUpperCase())) return undefined;
    const token = readCookie(XSRF_COOKIE);
    if (token) request.headers.set(XSRF_HEADER, token);
    return request;
  },
};

/**
 * Turns every non-2xx response into a thrown ApiError (so TanStack Query sees a failure), and
 * reports a 401: the API never redirects to the IdP itself (BUILD_PLAN §6.2).
 */
export function errorMiddleware(onUnauthorized: () => void): Middleware {
  return {
    async onResponse({ response }) {
      if (response.ok) return undefined;
      if (response.status === 401) onUnauthorized();
      throw await toApiError(response);
    },
  };
}

export interface ApiClientOptions {
  /** Defaults to the page's own origin (AD14). Absolute, because Node's `Request` needs it in tests. */
  baseUrl?: string;
  onUnauthorized: () => void;
}

export type ApiClient = Client<paths>;

export function createApiClient({
  baseUrl = window.location.origin,
  onUnauthorized,
}: ApiClientOptions): ApiClient {
  const client = createClient<paths>({
    baseUrl,
    // Looked up at each call: `api` below is created on import, before MSW replaces fetch in tests.
    fetch: (request) => globalThis.fetch(request),
  });
  client.use(csrfMiddleware, errorMiddleware(onUnauthorized));
  return client;
}

/** The app-wide client. The query hooks in this folder wrap it. */
export const api = createApiClient({
  onUnauthorized: () => {
    session.unauthorized();
  },
});
