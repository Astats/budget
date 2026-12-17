import { setupServer } from 'msw/node';

import { handlers } from './handlers';

/** One MSW server for the whole test run (started in vitest.setup.ts). */
export const server = setupServer(...handlers);
