import { afterEach, describe, expect, it, vi } from 'vitest';

import { applyTheme, isTheme } from './theme';

function mockMedia(matches: boolean) {
  const listeners = new Set<() => void>();
  const media = {
    matches,
    addEventListener: vi.fn((_: string, l: () => void) => listeners.add(l)),
    removeEventListener: vi.fn((_: string, l: () => void) => listeners.delete(l)),
  };
  vi.stubGlobal(
    'matchMedia',
    vi.fn(() => media),
  );
  return {
    media,
    listeners,
    setMatches(value: boolean) {
      media.matches = value;
      listeners.forEach((l) => {
        l();
      });
    },
  };
}

const html = () => document.documentElement;

describe('isTheme', () => {
  it.each(['light', 'dark', 'system'])('accepts %s', (value) => {
    expect(isTheme(value)).toBe(true);
  });

  it.each(['blue', '', null, 1])('rejects %s', (value) => {
    expect(isTheme(value)).toBe(false);
  });
});

describe('applyTheme', () => {
  afterEach(() => {
    applyTheme('light');
  });

  it('sets dark and light explicitly', () => {
    mockMedia(false);
    applyTheme('dark');
    expect(html().classList.contains('dark')).toBe(true);
    expect(html().dataset.theme).toBe('dark');

    applyTheme('light');
    expect(html().classList.contains('dark')).toBe(false);
    expect(html().dataset.theme).toBe('light');
  });

  it('follows the OS setting live in system mode, and stops when switched away', () => {
    const os = mockMedia(false);
    applyTheme('system');
    expect(html().classList.contains('dark')).toBe(false);

    os.setMatches(true);
    expect(html().classList.contains('dark')).toBe(true);

    applyTheme('light');
    expect(os.listeners.size).toBe(0);
    os.setMatches(true);
    expect(html().classList.contains('dark')).toBe(false);
  });
});
