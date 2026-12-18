// Codegen drift check (BUILD_PLAN Step 0.4). Regenerates everything that is generated from
// api/openapi.yaml and fails if that changes the working tree: a generated file that is committed
// but stale, or a new generated file that is not git-ignored.
//
// Generated code itself is never committed (backend: build/generated, frontend: src/api/schema.d.ts);
// the compilers then prove that the implementation matches the regenerated code.
import path from 'node:path';

import { capture, GRADLEW, ROOT, run } from './run.mjs';

const status = () => capture('git', ['status', '--porcelain', '--untracked-files=all']);

const before = status();

const steps = [
  ['backend', GRADLEW, ['--console=plain', '-q', 'openApiGenerate'], path.join(ROOT, 'backend')],
  ['frontend', 'pnpm', ['--filter', 'frontend', 'codegen'], ROOT],
];
for (const [name, command, args, cwd] of steps) {
  console.log(`\n▶ codegen (${name})`);
  if (run(command, args, { cwd }) !== 0) {
    console.error(`✖ codegen (${name}) failed`);
    process.exit(1);
  }
}

const after = status();
if (after !== before) {
  const changed = after
    .split('\n')
    .filter((line) => line && !before.split('\n').includes(line));
  console.error('\n✖ Codegen drift: regenerating from api/openapi.yaml changed these files:');
  for (const line of changed) console.error(`  ${line}`);
  console.error('Commit the regenerated files, or git-ignore them if they are build output.');
  process.exit(1);
}
console.log('\n✔ No codegen drift.');
