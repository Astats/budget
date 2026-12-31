import type { TFunction } from 'i18next';

import { ApiError } from './errors';

/** Text for a failed call: the translation of its `code`, or a general message. */
export function errorMessage(t: TFunction, error: unknown): string {
  const generic = t('errors.generic');
  return error instanceof ApiError
    ? t(`errors.codes.${error.code}`, { defaultValue: generic })
    : generic;
}

/** Translated `errors[]` of a failed call by field name; the first error of a field wins. */
export function fieldErrorMessages(t: TFunction, error: unknown): Partial<Record<string, string>> {
  const messages = new Map<string, string>();
  if (error instanceof ApiError) {
    for (const { field, code } of error.fieldErrors) {
      if (!messages.has(field)) {
        messages.set(
          field,
          t(`errors.fields.${code}`, { defaultValue: t('errors.fields.invalid') }),
        );
      }
    }
  }
  return Object.fromEntries(messages);
}
