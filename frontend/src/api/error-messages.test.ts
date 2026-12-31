import { describe, expect, it } from 'vitest';

import { i18n } from '@/i18n';

import { errorMessage, fieldErrorMessages } from './error-messages';
import { ApiError } from './errors';

const GENERIC = 'Something went wrong. Please try again.';

function apiError(code: string, errors: { field: string; code: string }[] = []) {
  return new ApiError(400, {
    type: 'about:blank',
    title: 'Secret title',
    status: 400,
    code,
    errors,
  });
}

describe('errorMessage', () => {
  it('translates a known code', () => {
    expect(errorMessage(i18n.t, apiError('rate-limited'))).toContain('Too many requests');
  });

  it.each([
    ['an unknown code', apiError('brand-new-code')],
    ['a response without a problem body', new ApiError(502)],
    ['a network failure', new TypeError('Failed to fetch')],
  ])('is general for %s', (_, error) => {
    expect(errorMessage(i18n.t, error)).toBe(GENERIC);
  });
});

describe('fieldErrorMessages', () => {
  it('maps each field to its first error, and unknown codes to a general text', () => {
    const error = apiError('validation-failed', [
      { field: 'locale', code: 'required' },
      { field: 'locale', code: 'invalid-format' },
      { field: 'theme', code: 'brand-new-code' },
    ]);

    expect(fieldErrorMessages(i18n.t, error)).toEqual({
      locale: 'This field is required.',
      theme: 'This value is not valid.',
    });
  });

  it('is empty for other errors', () => {
    expect(fieldErrorMessages(i18n.t, new Error('x'))).toEqual({});
  });
});
