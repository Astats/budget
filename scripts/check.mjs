// `pnpm check`: the always-green gate (BUILD_PLAN §0 rule 4). Runs every check, then prints a
// summary; exits non-zero if any failed. Usage: `pnpm check` or `pnpm check backend frontend`.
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
  // Only static checks: running these tests needs the Compose stack (`pnpm test:e2e`).
  ['e2e', 'lint', 'pnpm', ['--filter', 'e2e', 'lint'], ROOT],
  ['e2e', 'typecheck', 'pnpm', ['--filter', 'e2e', 'typecheck'], ROOT],
];

const groups = process.argv.slice(2);
const unknown = groups.filter((g) => !CHECKS.some(([group]) => group === g));
if (unknown.length > 0) {
  console.error(`Unknown check group(s): ${unknown.join(', ')}. Use: api, backend, frontend, e2e.`);
  process.exit(2);
}
const selected = groups.length > 0 ? CHECKS.filter(([group]) => groups.includes(group)) : CHECKS;

const results = [];
for (const [group, label, command, args, cwd] of selected) {
  console.log(`\n━━━ ${group}: ${label} ━━━`);
  const started = performance.now();
  const code = run(command, args, { cwd });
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
