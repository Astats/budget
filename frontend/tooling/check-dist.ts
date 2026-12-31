import { readdirSync, readFileSync } from 'node:fs';
import path from 'node:path';

/*
 * Checks what `vite build` produced (TEST_PLAN §7.5): no test code, no source maps, and a service worker
 * that stores every file of the build and nothing else. Run it after the build: `pnpm bundle`.
 */
const DIST = path.resolve(import.meta.dirname, '../dist');

/** Strings that survive minifying, and exist only in test code or libraries for tests. */
const TEST_MARKERS = [
  'mockServiceWorker',
  'onUnhandledFrame',
  '[MSW]',
  'setupServer',
  'testing-library',
  'vitest',
  '__E2E',
  'idp.example.test',
];

const files = readdirSync(DIST, { recursive: true, withFileTypes: true })
  .filter((entry) => entry.isFile())
  .map((entry) =>
    path.relative(DIST, path.join(entry.parentPath, entry.name)).replaceAll('\\', '/'),
  );
const read = (file: string) => readFileSync(path.join(DIST, file), 'utf8');
const problems: string[] = [];

for (const file of files.filter((name) => /\.(?:js|css|html|webmanifest)$/.test(name))) {
  const text = read(file);
  for (const marker of TEST_MARKERS) {
    if (text.includes(marker)) problems.push(`${file} contains test code: "${marker}"`);
  }
  if (text.includes('sourceMappingURL')) problems.push(`${file} refers to a source map`);
}
for (const file of files) {
  if (!/\.(?:js|css|html|svg|png|woff2|webmanifest)$/.test(file)) {
    problems.push(`${file} is not a kind of file the app needs`);
  }
}

const worker = read('sw.js');
const precached = [...worker.matchAll(/url:"([^"]+)"/g)].map(([, url]) => url ?? '');
for (const file of files.filter((name) => name !== 'sw.js' && !precached.includes(name))) {
  problems.push(`${file} is missing in the service worker, so the app would not start offline`);
}
for (const url of precached.filter((name) => !files.includes(name))) {
  problems.push(`The service worker stores ${url}, which is not in the build`);
}
if (new Set(precached).size !== precached.length) {
  problems.push('The service worker stores a file twice');
}

if (problems.length > 0) {
  console.error(problems.map((problem) => `✖ ${problem}`).join('\n'));
  process.exit(1);
}
console.log(`✔ ${String(files.length)} files, no test code, all in the service worker`);
