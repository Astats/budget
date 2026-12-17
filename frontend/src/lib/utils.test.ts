import { describe, expect, it } from 'vitest';

import { cn } from './utils';

describe('cn', () => {
  it('joins classes, drops disabled ones and lets later Tailwind utilities win', () => {
    expect(cn('px-2', { hidden: false, 'font-bold': true }, 'px-4', 'text-sm')).toBe(
      'font-bold px-4 text-sm',
    );
  });
});
