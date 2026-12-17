import { http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';

import { allowConsole, consoleCalls } from '../console';
import { server } from './server';

describe('MSW test network', () => {
  it('serves handled requests', async () => {
    server.use(http.get('http://localhost/api/v1/ping', () => HttpResponse.json({ ok: true })));

    const response = await fetch('http://localhost/api/v1/ping');

    expect(await response.json()).toEqual({ ok: true });
  });

  it('fails an unhandled request instead of reaching the network', async () => {
    allowConsole();

    await expect(fetch('http://localhost/api/v1/unhandled')).rejects.toThrow();
    expect(consoleCalls().flat().join(' ')).toContain('/api/v1/unhandled');
  });
});
