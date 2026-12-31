import { randomUUID } from 'node:crypto';

import { request } from '@playwright/test';

import { env, IDP_ADMIN_URL } from '../config.ts';

export interface TestUser {
  username: string;
  password: string;
  displayName: string;
}

/** Shared by all tests: read their data, but don't change it. */
export const alice = (): TestUser => ({
  username: 'alice',
  password: env('DEV_USER_ALICE_PASSWORD'),
  displayName: 'Alice Dev',
});

/**
 * Creates a Keycloak user for one test, which may then change or delete the account without
 * touching alice's and bob's data. Call `remove` afterwards.
 */
export async function createThrowawayUser(): Promise<{
  user: TestUser;
  remove: () => Promise<void>;
}> {
  const admin = await request.newContext({ baseURL: IDP_ADMIN_URL });
  const token = await admin.post('/realms/master/protocol/openid-connect/token', {
    form: {
      grant_type: 'password',
      client_id: 'admin-cli',
      username: env('KEYCLOAK_ADMIN_USERNAME'),
      password: env('KEYCLOAK_ADMIN_PASSWORD'),
    },
  });
  if (!token.ok()) throw new Error(`Keycloak admin sign-in failed: ${token.status()}`);
  const { access_token: accessToken } = (await token.json()) as { access_token: string };
  const headers = { Authorization: `Bearer ${accessToken}` };

  const username = `e2e-${randomUUID()}`;
  const password = randomUUID();
  const created = await admin.post('/admin/realms/budget/users', {
    headers,
    data: {
      username,
      email: `${username}@example.test`,
      emailVerified: true,
      firstName: 'Throwaway',
      lastName: 'User',
      enabled: true,
      credentials: [{ type: 'password', value: password, temporary: false }],
    },
  });
  const location = created.headers().location;
  if (!created.ok() || !location) throw new Error(`Creating a user failed: ${created.status()}`);
  const id = location.split('/').at(-1) ?? '';

  return {
    user: { username, password, displayName: 'Throwaway User' },
    remove: async () => {
      await admin.delete(`/admin/realms/budget/users/${id}`, { headers });
      await admin.dispose();
    },
  };
}
