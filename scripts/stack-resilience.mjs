// Stops parts of the running local stack on purpose (TEST_PLAN §10 row 4.2, ADR 0024). Start it first:
// `pnpm stack:up`. It stops and starts the containers `app` and `postgres`; no data is changed.
//   1. SIGTERM under load: every request that was sent before is answered, and the app exits by itself.
//   2. PostgreSQL stops: the app is not ready but alive, and ready again when PostgreSQL returns.
// The requests come from stack-resilience-client.mjs in a container of the stack's network. This script tells it
// what happens next through its standard input, and it reports each finished part as a line of JSON.
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import readline from 'node:readline';
import { setTimeout as sleep } from 'node:timers/promises';
import { parseEnv } from 'node:util';

import { capture, ROOT, run } from './run.mjs';

const PROJECT = process.env.COMPOSE_PROJECT_NAME ?? 'budget'; // `name:` in compose.yaml
const COMPOSE = [
  'compose',
  '--env-file',
  path.join(ROOT, '.env'),
  '-f',
  path.join(ROOT, 'infra', 'docker', 'compose.yaml'),
];
const NODE_IMAGE =
  'node:24.24.0-alpine@sha256:deb5d6677935319519001805859a80efb24b45a7e9e291f574809f3b938eba6f';
/** Less than `stop_grace_period`, after which Docker kills the process. */
const LONGEST_STOP_SECONDS = 25;
/** Longer than the client needs to send everything, shorter than the 5 s that a query may take. */
const LOCK_SECONDS = 4;

const failures = [];
function check(name, ok, detail = '') {
  console.log(`${ok ? '✔' : '✖'} ${name}${ok || !detail ? '' : ` — ${detail}`}`);
  if (!ok) failures.push(name);
}

const compose = (...args) => capture('docker', [...COMPOSE, ...args]);
const container = (service) => compose('ps', '--all', '--quiet', service).trim();
const inspect = (id, format) => capture('docker', ['inspect', '--format', format, id]).trim();

const { DEV_USER_ALICE_PASSWORD } = parseEnv(readFileSync(path.join(ROOT, '.env'), 'utf8'));
const app = container('app');

const client = spawn(
  'docker',
  [
    ...['run', '--rm', '--interactive', '--network', `${PROJECT}_default`],
    ...['--read-only', '--cap-drop', 'ALL', '--user', '65532:65532'],
    ...['--env', 'ALICE_PASSWORD'], // the value from our environment, so it is in no command line
    ...['-v', `${PROJECT}_caddy_data:/caddy:ro`],
    // Node trusts Caddy's local CA, so the client checks the certificate like a browser does.
    ...['--env', 'NODE_EXTRA_CA_CERTS=/caddy/caddy/pki/authorities/local/root.crt'],
    ...['-v', `${path.join(ROOT, 'scripts', 'stack-resilience-client.mjs')}:/client.mjs:ro`],
    ...[NODE_IMAGE, 'node', '/client.mjs'],
  ],
  {
    stdio: ['pipe', 'pipe', 'inherit'],
    env: { ...process.env, ALICE_PASSWORD: DEV_USER_ALICE_PASSWORD },
  },
);
const reports = readline.createInterface({ input: client.stdout })[Symbol.asyncIterator]();
/** Starts the client's next part; resolves with its report. */
async function tell(command) {
  client.stdin.write(`${command}\n`);
  return report();
}
async function report() {
  // The client gives up after 60 s itself; this is for a client that is stuck.
  const late = sleep(90_000, { done: true }, { ref: false });
  const { value, done } = await Promise.race([reports.next(), late]);
  if (done) throw new Error('the client ended early or is stuck');
  return JSON.parse(value);
}

try {
  await report(); // signed in

  // 1. Requests that read transactions now wait until the lock is gone, which is after the SIGTERM.
  const lock = spawn(
    'docker',
    [
      ...[...COMPOSE, 'exec', '-T', 'postgres'],
      ...['psql', '-U', 'postgres', '-d', 'budget', '--quiet', '--tuples-only'],
    ],
    { stdio: ['pipe', 'pipe', 'inherit'] },
  );
  lock.stdin.end(
    `BEGIN; LOCK TABLE transactions IN ACCESS EXCLUSIVE MODE;\n\\echo locked\n` +
      `SELECT pg_sleep(${LOCK_SECONDS}); COMMIT;\n`,
  );
  await once(lock.stdout, 'data', { signal: AbortSignal.timeout(15_000) });
  const sent = await tell('load');
  check(
    `${sent.waiting} requests wait for the database when the app is told to stop`,
    sent.waiting === sent.slow && lock.exitCode === null,
    JSON.stringify(sent),
  );

  const stopping = tell('stopping'); // from now on, new requests may fail
  const before = Date.now();
  const stop = spawn('docker', ['stop', app], { stdio: ['ignore', 'ignore', 'inherit'] });
  const stopped = new Promise((resolve) => stop.on('close', resolve));
  const result = await stopping;
  await stopped;
  const seconds = (Date.now() - before) / 1000;

  check(
    `all ${result.sentBefore} requests sent before the SIGTERM were answered without an error`,
    result.failures.length === 0 && result.sentBefore > sent.slow,
    JSON.stringify(result.failures.slice(0, 5)),
  );
  check(
    'meanwhile: readiness OUT_OF_SERVICE (503), liveness UP (200)',
    result.probes.includes('503 OUT_OF_SERVICE / 200 UP'),
    result.probes.join(', '),
  );
  const exit = inspect(app, '{{.State.ExitCode}} {{.State.OOMKilled}}');
  check(
    `the app exited by itself after ${seconds.toFixed(1)} s`,
    exit === '143 false' && seconds < LONGEST_STOP_SECONDS, // 128 + 15 (SIGTERM); 137 means killed
    `exit code and OOM: ${exit}`,
  );

  // 2. A database that is gone. Both start at once; the app fails to start without a database.
  capture('docker', ['start', app]);
  check('ready again after the start', (await tell('await 200 UP / 200 UP')).ok);
  const process1 = inspect(app, '{{.State.Pid}}');
  compose('stop', 'postgres');
  check(
    'without PostgreSQL: readiness DOWN (503), liveness UP (200)',
    (await tell('await 503 DOWN / 200 UP')).ok,
  );
  compose('start', 'postgres');
  check('ready again when PostgreSQL is back', (await tell('await 200 UP / 200 UP')).ok);
  check('without a restart of the app', inspect(app, '{{.State.Pid}}') === process1);
  check('a signed-in request works', (await tell('request')).status === 200);
} catch (error) {
  check('the test ran to its end', false, String(error));
} finally {
  client.stdin.end();
  client.kill();
  // Leave the stack as it was, whatever happened.
  run('docker', [...COMPOSE, 'up', '--detach', '--no-build', '--no-recreate', '--wait', 'web']);
}

console.log(
  failures.length === 0
    ? '\n✔ Stack resilience test passed.'
    : `\n✖ ${failures.length} check(s) failed.`,
);
process.exit(failures.length === 0 ? 0 : 1);
