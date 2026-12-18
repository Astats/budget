import createClient, { type Client, type Middleware } from 'openapi-fetch';

import { toApiError } from './errors';
import type { paths } from './schema';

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
 * starts sign-in on 401: the API never redirects to the IdP itself (BUILD_PLAN §6.2).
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

export function redirectToSignIn(): void {
  window.location.assign(SIGN_IN_PATH);
}

export interface ApiClientOptions {
  /** Absolute origin for tests; the app uses relative URLs (same origin). */
  baseUrl?: string;
  onUnauthorized?: () => void;
}

export type ApiClient = Client<paths>;

export function createApiClient(options: ApiClientOptions = {}): ApiClient {
  const client = createClient<paths>({ baseUrl: options.baseUrl ?? '' });
  client.use(csrfMiddleware, errorMiddleware(options.onUnauthorized ?? redirectToSignIn));
  return client;
}

/** The app-wide client. Query hooks (Phase 2) wrap it. */
export const api = createApiClient();
