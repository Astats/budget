import { afterEach, describe, expect, it, vi } from 'vitest';

import { defaultLocale, isLocale, readUiPrefs, writeUiPrefs } from './ui-prefs';

const KEY = 'budget.ui-prefs';

describe('isLocale', () => {
  it.each(['en-US', 'de', 'lv-LV'])('accepts %s', (value) => {
    expect(isLocale(value)).toBe(true);
  });

  it.each(['', 'not a locale!', 42, 'x'.repeat(36)])('rejects %s', (value) => {
    expect(isLocale(value)).toBe(false);
  });
});

describe('ui prefs', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('defaults to the system theme and the browser locale', () => {
    expect(readUiPrefs()).toEqual({ theme: 'system', locale: defaultLocale() });
  });

  it('falls back to en-US when the browser locale is invalid', () => {
    vi.spyOn(navigator, 'language', 'get').mockReturnValue('');
    expect(defaultLocale()).toBe('en-US');
  });

  it('round-trips theme and locale and merges partial updates', () => {
    writeUiPrefs({ theme: 'dark', locale: 'de-DE' });
    writeUiPrefs({ theme: 'light' });

    expect(readUiPrefs()).toEqual({ theme: 'light', locale: 'de-DE' });
  });

  it('stores only theme and locale', () => {
    writeUiPrefs({ theme: 'dark', locale: 'en-GB', extra: 'secret' } as never);

    expect(JSON.parse(localStorage.getItem(KEY) ?? '')).toEqual({ theme: 'dark', locale: 'en-GB' });
  });

  it.each(['{not json', 'null', JSON.stringify({ theme: 'neon', locale: 7 })])(
    'ignores corrupt stored value %s',
    (raw) => {
      localStorage.setItem(KEY, raw);
      expect(readUiPrefs()).toEqual({ theme: 'system', locale: defaultLocale() });
    },
  );

  it('survives unavailable storage', () => {
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new DOMException('quota', 'QuotaExceededError');
    });

    expect(() => {
      writeUiPrefs({ theme: 'dark' });
    }).not.toThrow();
  });
});
