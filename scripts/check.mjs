// `pnpm check`: the always-green gate (BUILD_PLAN §0 rule 4). Runs every check, then prints a
// summary; exits non-zero if any failed. Usage: `pnpm check` or `pnpm check backend frontend`.
// Locally the output of each check goes to build/check/*.log and only the end of a failed one is
// printed (short output keeps an AI agent's context small). CI and `--verbose` print everything.
import { closeSync, fstatSync, mkdirSync, openSync, readSync } from 'node:fs';
import path from 'node:path';

import { GRADLEW, ROOT, run } from './run.mjs';

const backend = path.join(ROOT, 'backend');
const frontend = (script) => ['pnpm', ['--filter', 'frontend', script]];

/** [group, label, command, args, cwd] */
const CHECKS = [
  [
    'api',
    'redocly lint',
    'pnpm',
    ['exec', 'redocly', 'lint', 'api/openapi.yaml', '--config', 'api/redocly.yaml'],
    ROOT,
  ],
  ['api', 'codegen drift', 'node', ['scripts/codegen-drift.mjs'], ROOT],
  ['backend', 'gradlew check', GRADLEW, ['--console=plain', 'check'], backend],
  ['frontend', 'lint', ...frontend('lint'), ROOT],
  ['frontend', 'typecheck', ...frontend('typecheck'), ROOT],
  ['frontend', 'test', ...frontend('test'), ROOT],
  ['frontend', 'build', ...frontend('build'), ROOT],
  // Reads the result of the build: size budget and content (TEST_PLAN §7.5).
  ['frontend', 'bundle', ...frontend('bundle'), ROOT],
  // Only static checks: running these tests needs the Compose stack (`pnpm test:e2e`).
  ['e2e', 'lint', 'pnpm', ['--filter', 'e2e', 'lint'], ROOT],
  ['e2e', 'typecheck', 'pnpm', ['--filter', 'e2e', 'typecheck'], ROOT],
];

const LOG_DIR = path.join(ROOT, 'build', 'check');
const TAIL_LINES = 60;

const cliArgs = process.argv.slice(2);
const verbose = cliArgs.includes('--verbose') || Boolean(process.env.CI);
const groups = cliArgs.filter((arg) => arg !== '--verbose');
const unknown = groups.filter((g) => !CHECKS.some(([group]) => group === g));
if (unknown.length > 0) {
  console.error(`Unknown check group(s): ${unknown.join(', ')}. Use: api, backend, frontend, e2e.`);
  process.exit(2);
}
const selected = groups.length > 0 ? CHECKS.filter(([group]) => groups.includes(group)) : CHECKS;

/** Reads an open file from its start, whatever the current position of the descriptor is. */
function readAll(fd) {
  const buffer = Buffer.alloc(fstatSync(fd).size);
  const length = readSync(fd, buffer, 0, buffer.length, 0);
  return buffer.toString('utf8', 0, length);
}

/** Runs one check with its output in a log file; prints the end of the log if the check fails. */
function runQuietly(group, label, command, args, cwd) {
  const log = path.join(LOG_DIR, `${group}-${label.replaceAll(' ', '-')}.log`);
  // Read back through the same descriptor: opening the path again could find a different file.
  const output = openSync(log, 'w+');
  let code;
  let text = '';
  try {
    code = run(command, args, { cwd, output });
    if (code !== 0) text = readAll(output);
  } finally {
    closeSync(output);
  }
  if (code !== 0) {
    const lines = text.trimEnd().split(/\r?\n/);
    if (lines.length > TAIL_LINES) console.log(`… ${lines.length - TAIL_LINES} earlier lines in the log`);
    console.log(lines.slice(-TAIL_LINES).join('\n'));
    console.log(`Full log: ${path.relative(ROOT, log)}`);
  }
  return code;
}

if (!verbose) mkdirSync(LOG_DIR, { recursive: true });
const results = [];
for (const [group, label, command, args, cwd] of selected) {
  console.log(`\n━━━ ${group}: ${label} ━━━`);
  const started = performance.now();
  const code = verbose
    ? run(command, args, { cwd })
    : runQuietly(group, label, command, args, cwd);
  results.push({
    name: `${group}: ${label}`,
    ok: code === 0,
    seconds: (performance.now() - started) / 1000,
  });
}

console.log('\n━━━ summary ━━━');
for (const { name, ok, seconds } of results) {
  console.log(`${ok ? '✔' : '✖'} ${name.padEnd(28)} ${seconds.toFixed(1).padStart(6)} s`);
}
const failed = results.filter((r) => !r.ok);
process.exit(failed.length === 0 ? 0 : 1);
