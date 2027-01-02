// Smoke test of the running local stack (TEST_PLAN §10 row 0.5). Start it first: `pnpm stack:up`.
// Host side: every service healthy, migrate finished, containers non-root, the image size budget,
// and the issuer URL from inside the app container. HTTP side (headers, API, CSRF, SPA fallback,
// issuer in-network) runs in a container: see stack-smoke-http.mjs. Exits non-zero if any check failed.
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import path from 'node:path';
import { pipeline } from 'node:stream/promises';
import zlib from 'node:zlib';

import { capture, ROOT, run } from './run.mjs';

const PROJECT = process.env.COMPOSE_PROJECT_NAME ?? 'budget'; // `name:` in compose.yaml
const ISSUER = 'http://keycloak.localhost:8180/realms/budget';
const COMPOSE = [
  'compose',
  '--env-file',
  path.join(ROOT, '.env'),
  '-f',
  path.join(ROOT, 'infra', 'docker', 'compose.yaml'),
];

const failures = [];
function check(name, ok, detail = '') {
  console.log(`${ok ? '✔' : '✖'} ${name}${ok || !detail ? '' : ` — ${detail}`}`);
  if (!ok) failures.push(name);
}

// 1. Containers: healthy, migrate finished, nobody runs as root.
const containers = capture('docker', [...COMPOSE, 'ps', '--all', '--format', 'json'])
  .split('\n')
  .filter(Boolean)
  .map((line) => JSON.parse(line));
const byService = Object.fromEntries(containers.map((c) => [c.Service, c]));
for (const service of ['postgres', 'keycloak', 'app', 'web']) {
  check(
    `${service} is healthy`,
    byService[service]?.Health === 'healthy',
    byService[service]?.Status ?? 'not running',
  );
}
check(
  'migrate completed',
  /Exited \(0\)/.test(byService.migrate?.Status ?? ''),
  byService.migrate?.Status,
);
const logged = capture('docker', ['logs', '--tail', '20', byService.app.Name]).trim().split('\n');
check(
  'app logs JSON (ECS)',
  logged.every((line) => line.startsWith('{"@timestamp"')),
  logged.find((line) => !line.startsWith('{"@timestamp"')),
);
for (const service of ['app', 'web', 'keycloak']) {
  const user = capture('docker', [
    'inspect',
    '--format',
    '{{.Config.User}}',
    byService[service].Name,
  ]).trim();
  check(
    `${service} runs as non-root`,
    user !== '' && !/^(0|root)(:|$)/.test(user),
    `user "${user}"`,
  );
}

// Image size budget (ADR 0005): 250 MB compressed, i.e. what a registry stores and a node pulls.
// Measured as the gzip size of `docker save`. Docker Desktop's image store already keeps layers
// gzip-compressed, as registries do, so this is close to the size a node pulls.
const SIZE_BUDGET_MB = 250;
async function compressedSizeMb(image) {
  const save = spawn('docker', ['save', image], { stdio: ['ignore', 'pipe', 'inherit'] });
  let compressed = 0;
  const gzip = zlib.createGzip();
  gzip.on('data', (chunk) => (compressed += chunk.length));
  await pipeline(save.stdout, gzip);
  return compressed / 1024 / 1024;
}
for (const image of ['budget-app:local', 'budget-web:local']) {
  const mb = await compressedSizeMb(image);
  check(
    `${image} is under ${SIZE_BUDGET_MB} MB compressed (${mb.toFixed(0)} MB)`,
    mb < SIZE_BUDGET_MB,
  );
}

// Content of the images (TEST_PLAN §7.5): what runs, and nothing that was only needed to build it.
const UNWANTED = [
  /(^|\/)\.env/,
  /(^|\/)(\.git|\.gradle|node_modules|test-data)\//,
  /\.(java|kts|tsx?)$/,
  /(^|\/)(package\.json|pnpm-lock\.yaml|openapi\.yaml)$/,
];
/** Also fine in a base image, but not in our own folders. */
const UNWANTED_IN_OURS = [/(^|\/)(src|test|tests)\//, /\.map$/];
async function filesIn(image) {
  const container = capture('docker', ['create', image]).trim();
  try {
    const save = spawn('docker', ['export', container], { stdio: ['ignore', 'pipe', 'inherit'] });
    // Without the flag, tar stops at the end mark of the archive. If the stream ends a moment later, that is an error.
    const list = spawn('tar', ['--ignore-zeros', '-tf', '-'], { stdio: ['pipe', 'pipe', 'inherit'] });
    let names = '';
    list.stdout.on('data', (chunk) => (names += chunk));
    const [[saved], [listed]] = await Promise.all([
      once(save, 'close'),
      once(list, 'close'),
      pipeline(save.stdout, list.stdin),
    ]);
    // Otherwise half a list would look like a clean image.
    if (saved !== 0 || listed !== 0) throw new Error(`Can't list the files of ${image}`);
    return names.split(/\r?\n/).filter(Boolean);
  } finally {
    capture('docker', ['rm', container]);
  }
}
for (const [image, ours, expected] of [
  ['budget-app:local', /^(app|healthcheck)\//, 'app/app.jar'],
  ['budget-web:local', /^(srv|etc\/caddy)\//, 'srv/index.html'],
]) {
  const files = await filesIn(image);
  const unwanted = files.filter(
    (name) =>
      UNWANTED.some((pattern) => pattern.test(name)) ||
      (ours.test(name) && UNWANTED_IN_OURS.some((pattern) => pattern.test(name))),
  );
  check(
    `${image} contains only what it runs (${files.length} files)`,
    files.includes(expected) && unwanted.length === 0,
    unwanted.slice(0, 5).join(', ') || `${expected} is missing`,
  );
}

// 2. HTTP checks through Caddy, from inside the Compose network (see stack-smoke-http.mjs).
const NODE_IMAGE =
  'node:24.24.0-alpine@sha256:deb5d6677935319519001805859a80efb24b45a7e9e291f574809f3b938eba6f';
const httpChecks = run('docker', [
  'run',
  '--rm',
  '--network',
  `${PROJECT}_default`,
  '--read-only',
  '--cap-drop',
  'ALL',
  '--user',
  '65532:65532',
  '-v',
  `${PROJECT}_caddy_data:/caddy:ro`,
  '-v',
  `${path.join(ROOT, 'scripts', 'stack-smoke-http.mjs')}:/smoke.mjs:ro`,
  NODE_IMAGE,
  'node',
  '/smoke.mjs',
]);
if (httpChecks !== 0) failures.push('HTTP checks');

// 3. Issuer: the browser-facing URL also works for the backend (Java resolver in the app container).
try {
  capture('docker', [
    ...COMPOSE,
    'exec',
    '-T',
    'app',
    'java',
    '-cp',
    '/healthcheck',
    'HealthCheck',
    `${ISSUER}/.well-known/openid-configuration`,
  ]);
  check('app container reaches the same issuer URL', true);
} catch (error) {
  check('app container reaches the same issuer URL', false, String(error).split('\n')[0]);
}

console.log(
  failures.length === 0
    ? '\n✔ Stack smoke test passed.'
    : `\n✖ ${failures.length} check(s) failed.`,
);
process.exit(failures.length === 0 ? 0 : 1);
