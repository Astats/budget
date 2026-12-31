import { readFileSync } from 'node:fs';

/*
 * What the browser downloads before it can show the first page: the scripts index.html names, which
 * are the entry and everything it imports statically. The names contain hashes, so read them there.
 */
const html = readFileSync(new URL('dist/index.html', import.meta.url), 'utf8');
const initial = [...html.matchAll(/(?:src|href)="\/(assets\/[^"]+\.js)"/g)].map(
  ([, file]) => `dist/${file ?? ''}`,
);
if (initial.length === 0) throw new Error('No scripts found in dist/index.html');

export default [{ name: 'Initial JS (gzip)', path: initial, limit: '250 KB', gzip: true }];
