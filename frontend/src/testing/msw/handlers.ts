import type { RequestHandler } from 'msw';

/**
 * Default handlers shared by all tests. Step 0.4 adds handlers typed from the OpenAPI schema;
 * tests add their own with `server.use(...)`.
 */
export const handlers: RequestHandler[] = [];
