import { z } from 'zod';

/*
 * Zod compiles its parsers with `new Function` if it may. Only trying that violates our CSP (no
 * 'unsafe-eval', BUILD_PLAN §6.3), so it is switched off before any schema exists: import `z` from
 * here, never from 'zod' (lint-enforced).
 */
z.config({ jitless: true });

export { z };
