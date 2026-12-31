import { existsSync } from 'node:fs';
import path from 'node:path';

// Passwords of the dev-only users and the Keycloak admin: the file Compose itself reads.
const envFile = path.resolve(import.meta.dirname, '..', '.env');
if (existsSync(envFile)) process.loadEnvFile(envFile);

export function env(name: string): string {
  const value = process.env[name];
  if (!value) throw new Error(`${name} is not set. Start the stack first: pnpm stack:up`);
  return value;
}

/** The app as the browser sees it. */
export const BASE_URL = process.env.E2E_BASE_URL ?? 'https://localhost:8443';
export const IDP_ORIGIN = 'http://keycloak.localhost:8180';
/** The same Keycloak for Node, which can't resolve *.localhost names on every system. */
export const IDP_ADMIN_URL = 'http://127.0.0.1:8180';
/** Whose container logs the tests read. */
export const COMPOSE_PROJECT = process.env.E2E_COMPOSE_PROJECT ?? 'budget';
