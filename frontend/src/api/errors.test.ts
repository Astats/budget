import { describe, expect, it } from 'vitest';

import { toApiError } from './errors';

const problemJson = { 'Content-Type': 'application/problem+json' };

describe('toApiError', () => {
  it('keeps field errors from a validation problem', async () => {
    const body = {
      type: 'urn:budget:problem:validation-failed',
      title: 'Invalid',
      status: 400,
      code: 'validation-failed',
      errors: [{ field: 'amountMinor', code: 'too-large' }],
    };

    const error = await toApiError(Response.json(body, { status: 400, headers: problemJson }));

    expect(error.code).toBe('validation-failed');
    expect(error.message).toBe('Invalid');
    expect(error.fieldErrors).toEqual([{ field: 'amountMinor', code: 'too-large' }]);
  });

  it.each([
    ['malformed JSON', '{not json'],
    ['a body without code', JSON.stringify({ title: 'x', status: 400 })],
    ['null', 'null'],
  ])('falls back to http-<status> for %s', async (_, body) => {
    const error = await toApiError(new Response(body, { status: 400, headers: problemJson }));

    expect(error).toMatchObject({ status: 400, code: 'http-400', problem: undefined });
  });
});
